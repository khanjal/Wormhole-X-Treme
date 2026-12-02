package com.wormhole_xtreme.wormhole.command.handlers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.wormhole_xtreme.wormhole.command.CommandHandlerUtils;
import com.wormhole_xtreme.wormhole.command.CommandUtilities;
import com.wormhole_xtreme.wormhole.command.Complete;
import com.wormhole_xtreme.wormhole.command.Coordinates;
import com.wormhole_xtreme.wormhole.command.Dial;
import com.wormhole_xtreme.wormhole.integration.RegionFlags;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint;
import com.wormhole_xtreme.wormhole.logic.DhdRange;
import com.wormhole_xtreme.wormhole.logic.GateGrid;
import com.wormhole_xtreme.wormhole.model.BuildChoice;
import com.wormhole_xtreme.wormhole.model.DhdShape;
import com.wormhole_xtreme.wormhole.model.GateSpacing;
import com.wormhole_xtreme.wormhole.model.MaterialGroup;
import com.wormhole_xtreme.wormhole.model.MaterialGroupRegistry;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.model.preview.GatePreviews;
import com.wormhole_xtreme.wormhole.permissions.ShapePermissions;
import com.wormhole_xtreme.wormhole.permissions.WXPermissions;
import com.wormhole_xtreme.wormhole.permissions.WXPermissions.PermissionType;
import com.wormhole_xtreme.wormhole.utils.ChatText;
import com.wormhole_xtreme.wormhole.utils.Messages;

/**
 * Building and dialling gates by name and coordinates, with nobody standing there.
 *
 * <p>For the console, command blocks and scripts: a server set up by script, or a test with no
 * player on it. Both need {@code wormhole.config}, which the console always has.
 */
public final class GateConsoleCommands
{
    /** How many words {@code build <shape> <name> <world> <x> <y> <z> <facing>} takes. */
    public static final int BUILD_WORDS = 7;

    /** The player form takes at most a shape and a group, so four words or more mean coordinates. */
    public static final int SHORTEST_COORDINATE_ATTEMPT = 4;

    static final String BUILD_USAGE =
        "/wormhole gate build <shape> <name> <world> <x> <y> <z> <facing> [net=NET] [idc=IDC]";

    static final String DIAL_USAGE = "/wormhole gate dial <from> <to> [idc]";

    private GateConsoleCommands()
    {
    }

    /**
     * Whether {@code gate build} was given coordinates rather than a shape and group.
     *
     * @param rest
     *            the words after {@code build}
     * @return true for the coordinate form
     */
    public static boolean isCoordinateBuild(final String[] rest)
    {
        return (rest.length >= BUILD_WORDS) && Coordinates.isCoordinate(rest[3]) && Coordinates.isCoordinate(rest[4])
            && Coordinates.isCoordinate(rest[5]);
    }

    /**
     * {@code gate build <shape> <name> <world> <x> <y> <z> <facing> [net=NET] [idc=IDC]}: builds the shape
     * with its DHD button hung on the block at x y z, facing that way, and completes it under that name.
     * x y z may be {@code ~}, counted from the command block or player that ran it.
     * The gate has no owner. Refused before anything is placed if any part of the line is wrong.
     *
     * @param sender
     *            who asked
     * @param rest
     *            the words after {@code build}
     */
    public static void build(final CommandSender sender, final String[] rest)
    {
        if (CommandHandlerUtils.lacksConfigPermission(sender))
        {
            return;
        }
        final String refused = whyNotBuildable(sender, rest);
        if (refused != null)
        {
            sender.sendMessage(ChatText.error(refused));
            if (!isCoordinateBuild(rest))
            {
                sender.sendMessage(ChatText.info(ChatText.usage(sender, BUILD_USAGE)));
            }
            return;
        }
        // A player needs build rights on the network as well, as completing a gate asks; the console
        // and command blocks are not held to per-network rights.
        if ((CommandHandlerUtils.issuer(sender) instanceof Player player)
            && !WXPermissions.checkWXPermissions(player, optionsOf(rest)[1], PermissionType.BUILD))
        {
            sender.sendMessage(ChatText.noPermission(sender));
            return;
        }
        if (builtAsARing(sender, rest))
        {
            return;
        }
        final Stargate3DShape shape = (Stargate3DShape) StargateShapeRegistry.getStargateShape(rest[0]);
        final World world = Bukkit.getWorld(rest[2]);
        final BlockFace facing = BlockFace.valueOf(rest[6].toUpperCase(Locale.ROOT));
        final int[] at = Coordinates.resolve(sender, rest[3], rest[4], rest[5]);
        final GateGrid grid = GateGrid.fromActivationHolder(shape, at[0], at[1], at[2], facing);
        if (grid == null)
        {
            sender.sendMessage(ChatText.error(Messages.get(sender, "gate.build.no-dhd", ChatText.name(rest[0]))));
            return;
        }
        if (GateBlueprint.of(shape, grid).stream().anyMatch(cell -> cell.part() == GateBlueprint.Part.DIAL_SIGN))
        {
            sender.sendMessage(ChatText.error(Messages.get(sender, "gate.build.sign-dial", ChatText.name(rest[0]))));
            return;
        }
        MaterialGroup group = MaterialGroupRegistry.getDefaultGroup();
        if ((group != null) && !shape.acceptsMaterialGroup(group.getName()))
        {
            group = null;
        }
        final String[] options = optionsOf(rest);
        final String outOfHeight = outsideHeight(sender, world, cellsOf(shape, grid));
        if (outOfHeight != null)
        {
            sender.sendMessage(notBuilt(sender, outOfHeight));
            return;
        }
        final String refusedHere = refusedHere(sender, world, cellsOf(shape, grid), GateBlueprint.openingOf(shape, grid));
        if (refusedHere != null)
        {
            sender.sendMessage(refusedHere);
            return;
        }
        loadChunksUnder(world, cellsOf(shape, grid));
        final GatePreviews.Placed placed = GatePreviews.placeAt(world, shape, group, grid);
        if (placed.outcome() != GatePreviews.Outcome.PLACED)
        {
            sender.sendMessage(notBuilt(sender, why(sender, placed)));
            return;
        }
        // A preview anyone had standing there is now built; take it down, as a DHD press does.
        GatePreviews.builtAt(world, placed.button().getX(), placed.button().getY(), placed.button().getZ());
        StargateManager.completeStargate(placed.gate(), null, rest[1], options[0], options[1]);
        // Where to drop something through it and where it comes out, for whoever is scripting this.
        sender.sendMessage(ChatText.info(Messages.get(sender, "gate.build.built", ChatText.name(rest[1]),
            ChatText.value(at[0] + " " + at[1] + " " + at[2]), ChatText.name(world.getName()),
            ChatText.value(openingCentre(sender, placed.gate())),
            ChatText.value(where(sender, placed.gate().getGatePlayerTeleportLocation())))));
    }

    /** The middle of a gate's opening, block centres averaged, as "x y z" to one decimal; the server's language when there is none. */
    static String openingCentre(final Stargate gate)
    {
        return openingCentre(null, gate);
    }

    /** The middle of a gate's opening, in the recipient's language when there is none. */
    static String openingCentre(final CommandSender sender, final Stargate gate)
    {
        final List<Location> blocks = gate.getGatePortalBlocks();
        if (blocks.isEmpty())
        {
            return Messages.get(sender, "gate.build.no-opening");
        }
        double x = 0;
        double y = 0;
        double z = 0;
        for (final Location block : blocks)
        {
            x += block.getBlockX() + 0.5;
            y += block.getBlockY() + 0.5;
            z += block.getBlockZ() + 0.5;
        }
        return String.format(Locale.ROOT, "%.1f %.1f %.1f", x / blocks.size(), y / blocks.size(), z / blocks.size());
    }

    /** A location as "x y z" to one decimal, or "nowhere" in the server's language. */
    static String where(final Location at)
    {
        return where(null, at);
    }

    /** A location as "x y z" to one decimal, or "nowhere" in the recipient's language. */
    static String where(final CommandSender sender, final Location at)
    {
        return (at == null) ? Messages.get(sender, "gate.build.no-arrival")
            : String.format(Locale.ROOT, "%.1f %.1f %.1f", at.getX(), at.getY(), at.getZ());
    }

    /**
     * {@code gate dial <from> <to> [idc]}: opens a wormhole from one named gate to another, under the
     * rules {@code /dial} keeps.
     *
     * @param sender
     *            who asked
     * @param rest
     *            the words after {@code dial}
     */
    public static void dial(final CommandSender sender, final String[] rest)
    {
        if (CommandHandlerUtils.lacksConfigPermission(sender))
        {
            return;
        }
        if ((rest.length < 2) || (rest.length > 3))
        {
            sender.sendMessage(ChatText.info(ChatText.usage(sender, DIAL_USAGE)));
            return;
        }
        final Stargate start = StargateManager.getStargate(rest[0]);
        if (start == null)
        {
            sender.sendMessage(CommandUtilities.noGateCalled(sender, rest[0]));
            return;
        }
        // A refused dial puts the start gate out, which would cut off a connection it already has.
        if (start.isGateActive() || (start.getGateTarget() != null))
        {
            sender.sendMessage(ChatText.error(Messages.get(sender, "gate.dial.already-open", ChatText.name(start.getGateName()))));
            return;
        }
        // Its DHD pressed by a player who has not dialled yet: their /dial would find it taken and shut it.
        if (start.isGateLightsActive())
        {
            sender.sendMessage(ChatText.error(Messages.get(sender, "gate.dial.being-dialled", ChatText.name(start.getGateName()))));
            return;
        }
        // A player needs the right to dial from that gate, as /dial asks.
        if ((CommandHandlerUtils.issuer(sender) instanceof Player player)
            && !WXPermissions.checkWXPermissions(player, start, PermissionType.DIALER))
        {
            sender.sendMessage(ChatText.noPermission(sender));
            return;
        }
        if ((CommandHandlerUtils.issuer(sender) instanceof Player player) && RegionFlags.refusesUse(player, start))
        {
            return;
        }
        Dial.dialFrom(sender, start, Arrays.copyOfRange(rest, 1, rest.length));
    }

    /**
     * Loads the chunks the gate will stand in. Named by coordinates, often with nobody near, they are
     * usually not loaded, and a preview's placing refuses an unloaded chunk.
     */
    private static void loadChunksUnder(final World world, final List<GateBlueprint.Cell> cells)
    {
        final Set<Long> done = new HashSet<>();
        for (final GateBlueprint.Cell cell : cells)
        {
            loadOnce(world, done, cell.x() >> 4, cell.z() >> 4);
        }
    }

    /**
     * Loads the chunks round a ring too: placing one finds its gate by searching from its DHD, and refuses unless every chunk
     * within the search's reach of the blocks is loaded, which nobody standing near would have seen to for a console.
     *
     * <p>Bounded: the ring's own span plus the DHD's reach and the margin on every side, which is about 20 to 25
     * chunks for one console line, each loaded (and generated if need be) on the main thread. Through
     * {@code World.getChunkAt}, which leaves no ticket behind: nothing here is held, and the server lets the chunks
     * go once nothing needs them. What keeps an open gate's chunks is {@code GateChunkHolds}, from the dial.
     */
    private static void loadChunksAround(final World world, final List<GateBlueprint.Cell> cells)
    {
        final int reach = DhdRange.MAX + SEARCH_MARGIN;
        final int minX = cells.stream().mapToInt(GateBlueprint.Cell::x).min().orElse(0) - reach;
        final int maxX = cells.stream().mapToInt(GateBlueprint.Cell::x).max().orElse(0) + reach;
        final int minZ = cells.stream().mapToInt(GateBlueprint.Cell::z).min().orElse(0) - reach;
        final int maxZ = cells.stream().mapToInt(GateBlueprint.Cell::z).max().orElse(0) + reach;
        final Set<Long> done = new HashSet<>();
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++)
        {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++)
            {
                loadOnce(world, done, cx, cz);
            }
        }
    }

    /** What placing a ring asks loaded beyond the DHD's range (the same eight blocks {@code PreviewPlacer} adds). */
    private static final int SEARCH_MARGIN = 8;

    private static void loadOnce(final World world, final Set<Long> done, final int cx, final int cz)
    {
        if (done.add((((long) cx) << 32) ^ (cz & 0xffffffffL)))
        {
            world.getChunkAt(cx, cz);
        }
    }

    /**
     * What a player is told for a gate they may not stand here, or null. They are held to the regions it
     * would stand in, as building it by hand would be, and to its spacing from other gates; the console and
     * command blocks are not.
     */
    private static String refusedHere(final CommandSender sender, final World world, final List<GateBlueprint.Cell> cells,
        final List<GateBlueprint.Cell> opening)
    {
        if (!(CommandHandlerUtils.issuer(sender) instanceof Player player))
        {
            return null;
        }
        if (!RegionFlags.mayBuild(player, locationsOf(world, cells)))
        {
            return RegionFlags.buildRefused(sender);
        }
        final String tooClose = GateSpacing.refusal(player, world, locationsOf(world, opening));
        return (tooClose == null) ? null : notBuilt(sender, tooClose);
    }

    /** The refusal for a gate that was not built, and why, in the recipient's language. */
    private static String notBuilt(final CommandSender sender, final String why)
    {
        return ChatText.error(Messages.get(sender, "gate.build.not-built", why));
    }

    /** Where each of these cells stands in the world. */
    private static List<Location> locationsOf(final World world, final List<GateBlueprint.Cell> cells)
    {
        return cells.stream().map(cell -> new Location(world, cell.x(), cell.y(), cell.z())).toList();
    }

    /** Every block the gate will take: its frame, DHD and opening. */
    private static List<GateBlueprint.Cell> cellsOf(final Stargate3DShape shape, final GateGrid grid)
    {
        final List<GateBlueprint.Cell> cells = new ArrayList<>(GateBlueprint.of(shape, grid));
        cells.addAll(GateBlueprint.openingOf(shape, grid));
        return cells;
    }

    /**
     * Why part of the gate would fall outside the world's build height, or null if none does. A block
     * set there is silently dropped, which left a part-built frame reported as a gate not found. In the
     * server's language.
     */
    static String outsideHeight(final World world, final List<GateBlueprint.Cell> cells)
    {
        return outsideHeight(null, world, cells);
    }

    /** Why part of the gate would fall outside the build height, in the recipient's language, or null. */
    static String outsideHeight(final CommandSender sender, final World world, final List<GateBlueprint.Cell> cells)
    {
        for (final GateBlueprint.Cell cell : cells)
        {
            if (cell.y() < world.getMinHeight())
            {
                return Messages.get(sender, "gate.build.below-floor", ChatText.value(String.valueOf(world.getMinHeight())));
            }
            if (cell.y() >= world.getMaxHeight())
            {
                return Messages.get(sender, "gate.build.above-height", ChatText.value(String.valueOf(world.getMaxHeight())));
            }
        }
        return null;
    }

    /** What is wrong with the line, before the world is looked at for room, as an error body; null if nothing. */
    static String whyNotBuildable(final CommandSender sender, final String[] rest)
    {
        if (!isCoordinateBuild(rest))
        {
            return Messages.get(sender, "gate.build.not-coordinates");
        }
        final String badShape = whyNotThisShape(sender, rest);
        if (badShape != null)
        {
            return badShape;
        }
        final String badName = Complete.whyNotAName(sender, rest[1]);
        if (badName != null)
        {
            return badName;
        }
        if (StargateManager.getStargate(rest[1]) != null)
        {
            return Messages.get(sender, "gate.build.name-taken", ChatText.name(rest[1]));
        }
        final World world = Bukkit.getWorld(rest[2]);
        if (world == null)
        {
            return Messages.get(sender, "gate.build.no-world", ChatText.name(rest[2]));
        }
        final String unreadable = Coordinates.whyNotReadable(sender, world, rest[3], rest[4], rest[5]);
        if (unreadable != null)
        {
            return unreadable;
        }
        final String face = rest[6].toUpperCase(Locale.ROOT);
        if (!("NORTH".equals(face) || "SOUTH".equals(face) || "EAST".equals(face) || "WEST".equals(face)))
        {
            return Messages.get(sender, "gate.build.facing", ChatText.command("north"), ChatText.command("south"),
                ChatText.command("east"), ChatText.command("west"), ChatText.command(rest[6]));
        }
        for (int i = BUILD_WORDS; i < rest.length; i++)
        {
            if (!(rest[i].startsWith("net=") || rest[i].startsWith("idc=") || (ringsLoaded() && BuildChoice.isOption(rest[i]))))
            {
                return Messages.get(sender, "gate.build.unknown-option", ChatText.command(rest[i]), ChatText.command("net="),
                    ChatText.command("idc="));
            }
        }
        return null;
    }

    /** Builds the line as a ring and a DHD type if that is what it names; false if it is a version 2 shape's line. */
    private static boolean builtAsARing(final CommandSender sender, final String[] rest)
    {
        if (!ringsLoaded())
        {
            return false;
        }
        final BuildChoice.Choice choice = choiceOf(rest);
        if (choice.isRing())
        {
            buildRing(sender, rest, choice);
        }
        return choice.isRing();
    }

    /** Whether any version 3 ring is loaded; if none is, a build is as it was in 1.x. */
    private static boolean ringsLoaded()
    {
        return !V3ShapeRegistry.getRings().isEmpty();
    }

    /** The shape named, and the {@code dhd=} and {@code dhd-distance=} after the facing, as a build choice. */
    private static BuildChoice.Choice choiceOf(final String[] rest)
    {
        String dhdType = null;
        int distance = 0;
        for (int i = BUILD_WORDS; i < rest.length; i++)
        {
            final String lower = rest[i].toLowerCase(Locale.ROOT);
            if (lower.startsWith(BuildChoice.DHD_OPTION))
            {
                dhdType = rest[i].substring(BuildChoice.DHD_OPTION.length());
            }
            else if (lower.startsWith(BuildChoice.DISTANCE_OPTION))
            {
                distance = Math.max(0, distanceOf(rest[i].substring(BuildChoice.DISTANCE_OPTION.length())));
            }
        }
        return BuildChoice.resolve(rest[0], dhdType, distance);
    }

    /** The blocks a {@code dhd-distance=} names, or -1 if it is not a whole number of at least 1. */
    private static int distanceOf(final String text)
    {
        try
        {
            final int blocks = Integer.parseInt(text.trim());
            return blocks < 1 ? -1 : blocks;
        }
        catch (final NumberFormatException notANumber)
        {
            return -1;
        }
    }

    /** What is wrong with the shape named, or null: it must exist, be on, be 3D and, for a console, hang no sign. */
    private static String whyNotThisShape(final CommandSender sender, final String[] rest)
    {
        if (ringsLoaded())
        {
            final BuildChoice.Choice choice = choiceOf(rest);
            if (choice.unknown() || choice.refusal() != null || choice.isRing() || hasBadDistance(rest))
            {
                return whyNotThisRingOrName(sender, rest, choice);
            }
        }
        if (!StargateShapeRegistry.isStargateShape(rest[0]))
        {
            return Messages.get(sender, "gate.build.no-shape", ChatText.name(rest[0]));
        }
        if (!StargateShapeRegistry.isEnabled(rest[0]))
        {
            return Messages.get(sender, "gate.build.shape-off", ChatText.name(rest[0]));
        }
        if (!(StargateShapeRegistry.getStargateShape(rest[0]) instanceof Stargate3DShape))
        {
            return Messages.get(sender, "gate.build.shape-flat", ChatText.name(rest[0]));
        }
        return null;
    }

    /** Whether a {@code dhd-distance=} after the facing is no whole number of at least 1. */
    private static boolean hasBadDistance(final String[] rest)
    {
        for (int i = BUILD_WORDS; i < rest.length; i++)
        {
            if (rest[i].toLowerCase(Locale.ROOT).startsWith(BuildChoice.DISTANCE_OPTION)
                && distanceOf(rest[i].substring(BuildChoice.DISTANCE_OPTION.length())) < 1)
            {
                return true;
            }
        }
        return false;
    }

    /** What is wrong with a line once rings are loaded and it names a ring, an old name, or nothing known; or null. */
    private static String whyNotThisRingOrName(final CommandSender sender, final String[] rest, final BuildChoice.Choice choice)
    {
        if (choice.unknown())
        {
            return Messages.get(sender, "gate.build.no-shape", ChatText.name(rest[0]));
        }
        if (choice.refusal() != null)
        {
            return Messages.get(sender, "gate.build.not-buildable", choice.refusal());
        }
        if (hasBadDistance(rest))
        {
            return Messages.get(sender, "gate.build.bad-distance", ChatText.name(badDistanceOf(rest)));
        }
        if (!StargateShapeRegistry.isEnabled(choice.ring().getShapeName(), choice.dhd().getName()))
        {
            return Messages.get(sender, "gate.build.shape-off", ChatText.name(rest[0]));
        }
        // A sign is not placed here, as for a version 2 shape that dials by sign.
        return choice.dhd().hasSign() ? Messages.get(sender, "gate.build.sign-dial", ChatText.name(rest[0])) : null;
    }

    /** The text after the first bad {@code dhd-distance=}. */
    private static String badDistanceOf(final String[] rest)
    {
        for (int i = BUILD_WORDS; i < rest.length; i++)
        {
            final String typed = rest[i].substring(Math.min(rest[i].length(), BuildChoice.DISTANCE_OPTION.length()));
            if (rest[i].toLowerCase(Locale.ROOT).startsWith(BuildChoice.DISTANCE_OPTION) && distanceOf(typed) < 1)
            {
                return typed;
            }
        }
        return "";
    }

    /**
     * {@code gate build} with a ring and a DHD type: the DHD's button hangs on the block at x y z, facing that way,
     * and the ring stands behind it ({@code dhd-distance=} blocks, or where the ring says its DHD goes).
     */
    private static void buildRing(final CommandSender sender, final String[] rest, final BuildChoice.Choice choice)
    {
        final RingShape ring = choice.ring();
        final DhdShape dhd = choice.dhd();
        if ((CommandHandlerUtils.issuer(sender) instanceof Player player) && !ShapePermissions.mayBuildDhd(player, dhd.getName()))
        {
            sender.sendMessage(ChatText.noPermission(sender));
            return;
        }
        final World world = Bukkit.getWorld(rest[2]);
        final BlockFace facing = BlockFace.valueOf(rest[6].toUpperCase(Locale.ROOT));
        final int[] at = Coordinates.resolve(sender, rest[3], rest[4], rest[5]);
        final int distance = choice.distance() > 0 ? choice.distance() : GateBlueprint.DEFAULT_DHD_DISTANCE;
        final java.util.Optional<GateBlueprint.RingStand> stand =
            GateBlueprint.ringStandAt(ring, dhd, at[0], at[1], at[2], facing, distance);
        if (stand.isEmpty())
        {
            sender.sendMessage(ChatText.error(Messages.get(sender, "gate.preview.no-room-for-dhd",
                ChatText.name(ring.getShapeName()), ChatText.name(dhd.getName()))));
            return;
        }
        MaterialGroup group = MaterialGroupRegistry.getDefaultGroup();
        if ((group != null) && !ring.acceptsMaterialGroup(group.getName()))
        {
            group = null;
        }
        final List<GateBlueprint.Cell> opening = GateBlueprint.openingOf(ring, stand.get().ring());
        final List<GateBlueprint.Cell> everything =
            new ArrayList<>(GateBlueprint.of(ring, stand.get().ring(), dhd, stand.get().dhd()));
        everything.addAll(opening);
        final String[] options = optionsOf(rest);
        final String outOfHeight = outsideHeight(sender, world, everything);
        if (outOfHeight != null)
        {
            sender.sendMessage(notBuilt(sender, outOfHeight));
            return;
        }
        final String refusedHere = refusedHere(sender, world, everything, opening);
        if (refusedHere != null)
        {
            sender.sendMessage(refusedHere);
            return;
        }
        loadChunksAround(world, everything);
        final GatePreviews.Placed placed = GatePreviews.placeRingAt(world, ring, dhd, group, stand.get());
        if (placed.outcome() != GatePreviews.Outcome.PLACED)
        {
            sender.sendMessage(notBuilt(sender, why(sender, placed)));
            return;
        }
        GatePreviews.builtAt(world, placed.button().getX(), placed.button().getY(), placed.button().getZ());
        StargateManager.completeStargate(placed.gate(), null, rest[1], options[0], options[1]);
        sender.sendMessage(ChatText.info(Messages.get(sender, "gate.build.built", ChatText.name(rest[1]),
            ChatText.value(at[0] + " " + at[1] + " " + at[2]), ChatText.name(world.getName()),
            ChatText.value(openingCentre(sender, placed.gate())),
            ChatText.value(where(sender, placed.gate().getGatePlayerTeleportLocation())))));
    }

    /** The idc= and net= options after the facing, as {idc, network}; each empty when absent. */
    static String[] optionsOf(final String[] rest)
    {
        String idc = "";
        String network = "";
        for (int i = BUILD_WORDS; i < rest.length; i++)
        {
            if (rest[i].startsWith("idc="))
            {
                idc = rest[i].substring("idc=".length());
            }
            else if (rest[i].startsWith("net="))
            {
                network = rest[i].substring("net=".length());
            }
        }
        return new String[] { idc, network };
    }

    /** Why a placing was refused, in the server's language. */
    static String why(final GatePreviews.Placed placed)
    {
        return why(null, placed);
    }

    /** Why a placing was refused, in the recipient's language. */
    static String why(final CommandSender sender, final GatePreviews.Placed placed)
    {
        return switch (placed.outcome())
        {
            case NOT_FINDABLE -> Messages.get(sender, "gate.build.not-findable");
            case NOT_LOADED -> Messages.get(sender, "gate.build.not-loaded");
            case OUTSIDE_BORDER -> Messages.get(sender, "gate.build.outside-border");
            case IN_THE_WAY -> Messages.get(sender, "gate.build.in-the-way", ChatText.bad(String.join(", ", placed.inTheWay())));
            case NOT_FOUND -> placed.inTheWay().isEmpty() ? Messages.get(sender, "gate.build.not-found") : placed.inTheWay().get(0);
            default -> Messages.get(sender, "gate.build.not-placed", placed.outcome());
        };
    }
}
