package com.wormhole_xtreme.wormhole.logic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Level;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import com.wormhole_xtreme.wormhole.model.DhdShape;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateShapeLayer;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.utils.MaterialUtils;
import com.wormhole_xtreme.wormhole.utils.PluginLog;
import com.wormhole_xtreme.wormhole.utils.WorldUtils;

/**
 * Detection for {@code Version=3} shapes: the DHD first, then the ring near it (plan #46, piece 3).
 *
 * <p>The click on a button stays the trigger. This recognises which DHD type stands around the
 * button, then looks for a ring within the DHD type's range, anchored on the ring's own reference
 * cell (its {@code :EP}, else its first frame cell) rather than on the DHD, so the DHD can stand at
 * any distance. It is tried only when no legacy ({@code Version=2}) shape matched, so the old path
 * wins every tie, and it does nothing at all while no ring or DHD type is loaded.
 *
 * <p>Not part of {@code StargateHelper.checkStargate}: it is called only by a player's own new-gate
 * click, once the player may build, with the click's one facing (never a sweep of six), and by the
 * refresh and regenerate of a gate that is already version 3. A click is cheap by construction: a
 * hard {@link #READ_BUDGET} for everything it reads, no unloaded chunk is ever read, and a miss is
 * remembered for a short while ({@link DhdNegativeCache}).
 *
 * <p>Every choice the owner has not made yet is one constant or method: {@link DhdRange},
 * {@link #FACINGS}, {@link #canHold}, {@link #READ_BUDGET}, {@link #SCAN_BUDGET}, {@link #maxAttempts}
 * and the comparator in {@link #ranked}.
 */
public final class DhdFirstDetection
{
    /** The four ways a ring can face. */
    static final BlockFace[] FACINGS = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    /** The most blocks one click reads in all, scans and ring checks together; spent means no ring was found. */
    static final int READ_BUDGET = 70_000;

    /** The most blocks one scan reads, which caps how far past the range it looks for a ring's far side. */
    static final int SCAN_BUDGET = 45_000;

    /** The most ring placements one click will test before giving up on the rest. */
    static int maxAttempts = 4_000;

    /** The most cheap candidate checks one search makes, which cost no reads but are work: see {@link #placeRing}. */
    static int maxWork = 1_000_000;

    /** What one search may read: {@link #READ_BUDGET}, held here so a test can make a search run out. */
    static int readBudget = READ_BUDGET;

    private DhdFirstDetection() {}

    /**
     * What a search found.
     *
     * @param gate
     *            the gate, ring and DHD bound, or null
     * @param ambiguity
     *            why it refused to choose between two rings, or null
     */
    public record Outcome(Stargate gate, String ambiguity)
    {
        static final Outcome NONE = new Outcome(null, null);

        /** What a player who searched a moment ago gets, told apart from {@link #NONE} by identity, not by value. */
        public static final Outcome WAIT = new Outcome(null, null);
    }

    /** What stands around a button: a DHD type, where its cells are, and whether its sign is hung. */
    private record DhdMatch(DhdShape shape, GateGrid grid, boolean signHung, int cells) {}

    /** One ring that fits, and what ranks it. */
    private record Placement(RingShape ring, Stargate gate, GateGrid grid, Set<String> frame, boolean exactSpot,
        long distanceSquared, boolean undecided)
    {
        /** The same placement, marked as one that fits facing either way with nothing to say which. */
        Placement asUndecided()
        {
            return new Placement(ring, gate, grid, frame, exactSpot, distanceSquared, true);
        }

        int frameCount()
        {
            return frame.size();
        }
    }

    /**
     * {@link #detect} for a call site that returns a gate or nothing: an ambiguity is logged, since
     * there is no player to tell on this path yet.
     */
    public static Stargate detectOrNull(final Block clicked, final BlockFace facing, final boolean enabledOnly)
    {
        final Outcome outcome = detect(clicked, facing, enabledOnly);
        if (outcome.ambiguity() != null)
        {
            PluginLog.log(Level.INFO, outcome.ambiguity());
        }
        return outcome.gate();
    }

    /**
     * Looks for a version 3 gate whose DHD button was just clicked, for a new gate.
     *
     * @param clicked
     *            the button or lever
     * @param facing
     *            the way the button faces
     * @param enabledOnly
     *            true to skip rings an admin turned off, for a gate being built
     * @return the outcome; never null
     */
    public static Outcome detect(final Block clicked, final BlockFace facing, final boolean enabledOnly)
    {
        return detect(clicked, facing, enabledOnly, null);
    }

    /**
     * {@link #detect(Block, BlockFace, boolean)} for a player: one search per player in a short while.
     * Whether the player meant to create a gate is the caller's to decide ({@code Complete}'s pending
     * completion is the explicit trigger today).
     *
     * @param player
     *            who clicked
     * @return the outcome, or {@link Outcome#WAIT} if the player searched a moment ago
     */
    public static Outcome detect(final java.util.UUID player, final Block clicked, final BlockFace facing)
    {
        if (!DhdRateLimit.tryAcquire(player))
        {
            return Outcome.WAIT;
        }
        return detect(clicked, facing, true, null);
    }

    /**
     * {@link #detect(java.util.UUID, Block, BlockFace)} for a player in a {@code gate build} session, which named one
     * ring and perhaps one DHD type: only they are tried, so the common path pays for one ring, not all of them.
     * A miss is not remembered, because the answer depends on which ring was asked for.
     *
     * @param player
     *            who clicked
     * @param ring
     *            the ring they chose
     * @param dhdType
     *            the DHD type they chose, or null for any
     * @return the outcome, or {@link Outcome#WAIT} if the player searched a moment ago; never null
     */
    public static Outcome detectIn(final java.util.UUID player, final Block clicked, final BlockFace facing,
        final RingShape ring, final String dhdType)
    {
        if (!DhdRateLimit.tryAcquire(player))
        {
            return Outcome.WAIT;
        }
        final DhdShape type = dhdType == null ? null : V3ShapeRegistry.getDhds().get(dhdType);
        if (dhdType != null && type == null)
        {
            return new Outcome(null, "The DHD type \"" + dhdType + "\" is not loaded, so the gate cannot be found from it.");
        }
        final Map<String, DhdShape> dhds = type != null ? Map.of(type.getName(), type) : V3ShapeRegistry.getDhds();
        return detect(clicked, facing, new Scope(true, null, Map.of(ring.getShapeName(), ring), dhds, Exact.CHOSEN));
    }

    /**
     * Re-reads a version 3 gate for refresh or regenerate: the gate's own ring and DHD type, at the frame
     * position it already has. It never searches, never ranks other rings, and never moves the gate: if its
     * frame is damaged it finds nothing.
     *
     * @param existing
     *            the registered gate
     * @param button
     *            its DHD button
     * @param given
     *            a facing a caller had to hand, which may be the ring's (the button's own is tried first)
     * @return the outcome; never null
     */
    public static Outcome redetectGate(final Stargate existing, final Block button, final BlockFace given)
    {
        final RingShape ring = V3ShapeRegistry.getRings().get(existing.getGateShapeName());
        // Always from the gate's own dial lever: whichever lever or button a player happened to click (an iris
        // lever on a vertical DHD, say) must not be taken for the DHD.
        final Block dial = existing.getGateDialLeverBlock() != null ? existing.getGateDialLeverBlock() : button;
        if (ring == null || existing.getGateFacing() == null || dial == null || !loaded(dial.getWorld(), dial.getX(), dial.getZ()))
        {
            return Outcome.NONE;
        }
        final BlockFace facing = buttonFacing(existing, dial, given);
        if (facing == null)
        {
            return Outcome.NONE;
        }
        try
        {
            return rematch(existing, dial, facing, ring, new ReadBudget(READ_BUDGET));
        }
        catch (final ReadBudget.Exceeded spent)
        {
            return Outcome.NONE;
        }
    }

    /** Finds the gate's own ring at a block it already holds, with the DHD it already has. */
    private static Outcome rematch(final Stargate existing, final Block dial, final BlockFace facing, final RingShape ring,
        final ReadBudget budget)
    {
        final World world = dial.getWorld();
        final Block holder = holderOfButton(dial, facing);
        final Reference reference = referenceOf(ring);
        if (reference == null || !loaded(world, holder.getX(), holder.getZ()))
        {
            return Outcome.NONE;
        }
        final DhdShape type = V3ShapeRegistry.getDhds().get(existing.getDhdType());
        final DhdMatch dhd = matchOwnDhd(world, holder, facing, type, budget);
        final DhdMatch layout = layoutOf(dhd, type, holder, facing);
        if (layout == null)
        {
            return Outcome.NONE;
        }
        final Set<String> own = keysOf(existing.getGateStructureBlocks());
        for (final Location anchor : existing.getGateStructureBlocks())
        {
            final Stargate gate = matchAt(dial, ring, reference, anchor, existing.getGateFacing(), budget);
            // The ring's frame is within the gate's recorded blocks, which also hold the fittings completion added
            // (name sign, iris lever, redstone): a frame anywhere else is another ring, not this gate.
            if (gate != null && own.containsAll(keysOf(gate.getGateStructureBlocks())))
            {
                gate.setGateName(existing.getGateName());
                return bound(existing, bind(world, dial, facing, layout, gate, ring), dhd != null);
            }
        }
        return Outcome.NONE;
    }

    /** The gate's own DHD type where it stands, else the best of every type. */
    private static DhdMatch matchOwnDhd(final World world, final Block holder, final BlockFace facing, final DhdShape type,
        final ReadBudget budget)
    {
        if (type == null)
        {
            return bestDhd(world, holder, facing, V3ShapeRegistry.getDhds().values(), budget);
        }
        return matchDhd(world, holder, facing, type, budget);
    }

    /**
     * Where the type stands, even if the blocks it needs are not there: a gate built before 2.0 has its fittings where its
     * old shape put them, which may be nowhere the type has cells. Null for a gate with no type to stand.
     */
    private static DhdMatch layoutOf(final DhdMatch found, final DhdShape type, final Block holder, final BlockFace facing)
    {
        if (found != null)
        {
            return found;
        }
        return (type == null) ? null : standing(type, holder, facing);
    }

    /**
     * What a rematch came to once its ring is found and bound.
     *
     * <p>Where the gate's own fittings are is not where the type puts them when it was saved by 1.14 from a shape that hung
     * them elsewhere (Horizontal's sit beside the button, not under it), so they were never the type's: they stay exactly
     * where they are. A gate whose fittings agree with its type is rebound to it, and one whose DHD is not standing finds
     * nothing.
     *
     * @param dhdStands
     *            whether the DHD's blocks were really found
     */
    private static Outcome bound(final Stargate existing, final Stargate bound, final boolean dhdStands)
    {
        if (fittingsMoved(existing, bound))
        {
            // Kept only while the press the gate stored is still there: a gate whose DHD is broken or gone must not
            // be regenerated from positions nothing stands at, which is the nothing it found before 2.0.
            return pressStands(existing) ? new Outcome(keepFittings(existing, bound), null) : Outcome.NONE;
        }
        return dhdStands ? new Outcome(bound, null) : Outcome.NONE;
    }

    /** Whether the button (or lever) the gate recorded for its dial is still at the recorded position. */
    private static boolean pressStands(final Stargate existing)
    {
        final Block press = existing.getGateDialLeverBlock();
        if (press == null)
        {
            return false;
        }
        final Material type = press.getType();
        return MaterialUtils.isButton(type) || (type == Material.LEVER);
    }

    /** A DHD type standing at a holder without asking the world whether its cells are there. */
    private static DhdMatch standing(final DhdShape type, final Block holder, final BlockFace facing)
    {
        final DhdShape.Marker a = type.getActivation();
        return new DhdMatch(type, GateGrid.fromMarker(a.layer(), a.position(), holder.getX(), holder.getY(), holder.getZ(), facing),
            false, 0);
    }

    /** Whether the type's fittings would be somewhere other than where the gate already has the same fitting. */
    private static boolean fittingsMoved(final Stargate existing, final Stargate bound)
    {
        return elsewhere(existing.getGateIrisLeverBlock(), bound.getGateIrisLeverBlock())
            || elsewhere(existing.getGateRedstoneDialActivationBlock(), bound.getGateRedstoneDialActivationBlock())
            || elsewhere(existing.getGateRedstoneSignActivationBlock(), bound.getGateRedstoneSignActivationBlock())
            || elsewhere(existing.getGateRedstoneGateActivatedBlock(), bound.getGateRedstoneGateActivatedBlock());
    }

    private static boolean elsewhere(final Block had, final Block would)
    {
        return had != null && would != null
            && (had.getX() != would.getX() || had.getY() != would.getY() || had.getZ() != would.getZ());
    }

    /** The gate with every fitting, and its name sign, as the existing gate has them. */
    private static Stargate keepFittings(final Stargate existing, final Stargate bound)
    {
        bound.setGateDialLeverBlock(existing.getGateDialLeverBlock());
        bound.setGateIrisLeverBlock(existing.getGateIrisLeverBlock());
        // The ring has one name sign for every DHD, where HorizontalSignDial hung it away from its dial sign.
        bound.setGateNameBlockHolder(existing.getGateNameBlockHolder());
        bound.setGateRedstoneDialActivationBlock(existing.getGateRedstoneDialActivationBlock());
        bound.setGateRedstoneSignActivationBlock(existing.getGateRedstoneSignActivationBlock());
        bound.setGateRedstoneGateActivatedBlock(existing.getGateRedstoneGateActivatedBlock());
        bound.setGateRedstonePowered(existing.isGateRedstonePowered());
        bound.setGateDialSignBlock(existing.getGateDialSignBlock());
        bound.setGateDialSign(existing.getGateDialSign());
        bound.setGateSignPowered(existing.isGateSignPowered());
        bound.setDhdType(existing.getStoredDhdType());
        bound.setDhdFacing(existing.getDhdFacing());
        return bound;
    }

    /** The ring standing with its reference cell on a block, or null where its chunks are not loaded or it does not match. */
    private static Stargate matchAt(final Block dial, final RingShape ring, final Reference reference, final Location anchor,
        final BlockFace ringFacing, final ReadBudget budget)
    {
        final int[] c = {anchor.getBlockX(), anchor.getBlockY(), anchor.getBlockZ()};
        if (!chunksLoaded(dial.getWorld(), c, extent(ring)))
        {
            return null;
        }
        final GateGrid grid = GateGrid.fromMarker(reference.layer(), reference.pos(), c[0], c[1], c[2], ringFacing);
        return StargateHelper.matchAtGrid(dial, grid, ring, budget);
    }

    private static Set<String> keysOf(final List<Location> locations)
    {
        final Set<String> keys = new TreeSet<>();
        for (final Location l : locations)
        {
            keys.add(key(l));
        }
        return keys;
    }

    /**
     * The way a gate's DHD button faces: its own block data if it can be read (a wall button or lever), else the
     * facing kept with the gate, else what the caller had.
     */
    static BlockFace buttonFacing(final Stargate gate, final Block button, final BlockFace given)
    {
        try
        {
            if (button.getBlockData() instanceof org.bukkit.block.data.Directional d)
            {
                return java.util.Optional.ofNullable(d.getFacing()).orElse(kept(gate, given));
            }
        }
        catch (final RuntimeException unreadable)
        {
            // Fall back to what was kept.
        }
        return kept(gate, given);
    }

    private static BlockFace kept(final Stargate gate, final BlockFace given)
    {
        return gate.getDhdFacing() != null ? gate.getDhdFacing() : given;
    }

    /** The holder of a button: what its block data says, else the block behind it for the facing. */
    private static Block holderOfButton(final Block button, final BlockFace facing)
    {
        final Block holder = com.wormhole_xtreme.wormhole.model.DhdBinding.holderOf(button);
        return holder != null ? holder : button.getRelative(WorldUtils.getInverseDirection(facing));
    }

    /**
     * Whether a gate is a version 3 one, bound to a ring from {@link V3ShapeRegistry}.
     *
     * @param gate
     *            any gate
     * @return true if its shape name is a loaded ring and no legacy shape has that name
     */
    public static boolean isVersion3(final Stargate gate)
    {
        return gate != null && gate.getGateShapeName() != null
            && V3ShapeRegistry.getRings().containsKey(gate.getGateShapeName())
            && !StargateShapeRegistry.isStargateShape(gate.getGateShapeName());
    }

    /**
     * Whether a click could have been on a version 3 DHD: a block a loaded DHD type fits, with frame material of
     * some palette within five blocks. Cheap (a few reads), for deciding whether a hint about version 3 is fair.
     *
     * @return true if it could
     */
    public static boolean mightBeDhd(final Block clicked, final BlockFace facing)
    {
        if (V3ShapeRegistry.getRings().isEmpty() || V3ShapeRegistry.getDhds().isEmpty() || clicked == null || facing == null)
        {
            return false;
        }
        final World world = clicked.getWorld();
        if (!loaded(world, clicked.getX(), clicked.getZ()))
        {
            return false;
        }
        final ReadBudget budget = new ReadBudget(2_000);
        try
        {
            final Block holder = holderOfButton(clicked, facing);
            return loaded(world, holder.getX(), holder.getZ())
                && bestDhd(world, holder, facing, V3ShapeRegistry.getDhds().values(), budget) != null
                && !scan(world, holder, 5, budget, materialsOf(new ArrayList<>(V3ShapeRegistry.getRings().values()))).isEmpty();
        }
        catch (final ReadBudget.Exceeded spent)
        {
            return false;
        }
    }

    /** Sets where the per-player rate limit takes the time from, for a test in another package; null for the real clock. */
    public static void rateLimitClockForTest(final java.util.function.LongSupplier clock)
    {
        DhdRateLimit.clock = clock == null ? System::currentTimeMillis : clock;
    }

    /** How far the biggest loaded ring reaches, worked out when the shapes load rather than at every block change. */
    private static volatile int ringReach;

    /**
     * Forgets every remembered miss, as when the shapes are reloaded, or when a ring is turned on or off (a miss
     * remembered while a ring was off is not true once it is on), and works out the biggest ring's reach afresh.
     */
    public static void forgetMisses()
    {
        ringReach = reachOf(new ArrayList<>(V3ShapeRegistry.getRings().values()));
        DhdNegativeCache.clear();
    }

    /**
     * Tells the negative cache a block changed, so a miss near it is not believed any longer.
     *
     * @param world
     *            where
     */
    public static void blockChanged(final World world, final int x, final int y, final int z)
    {
        if (DhdNegativeCache.size() == 0)
        {
            return;   // nothing remembered, so nothing to forget, and no work on every block placed or broken
        }
        // What a search reads reaches as far as the range plus the biggest loaded ring, which may be past the cache's span.
        DhdNegativeCache.blockChanged(world, x, y, z, Math.max(DhdNegativeCache.SPAN, DhdRange.MAX + ringReach));
    }

    /**
     * Finds the gate that standing a given ring made, and no other: the ring is the only one tried, and the
     * frame it finds must be exactly the one given. For placing a preview, which knows what it built; another
     * ring nearby cannot make it ambiguous or give a different gate.
     *
     * @param button
     *            the DHD button just placed
     * @param facing
     *            the way it faces
     * @param ring
     *            the ring that was placed
     * @param frame
     *            the keys ({@code x,y,z}) of the ring's frame and chevron blocks as placed
     * @param dhdType
     *            the DHD type that was placed, the only one tried; null for any
     * @param ringFacing
     *            the way the ring was placed facing, which decides for a symmetric ring; null for any
     * @return the outcome; never null
     */
    public static Outcome detectExact(final Block button, final BlockFace facing, final RingShape ring, final Set<String> frame,
        final String dhdType, final BlockFace ringFacing)
    {
        final DhdShape type = dhdType == null ? null : V3ShapeRegistry.getDhds().get(dhdType);
        if (dhdType != null && type == null)
        {
            // A type that is not loaded is not "any type": refuse, and say why, rather than search wider.
            return new Outcome(null, "The DHD type \"" + dhdType + "\" is not loaded, so the gate cannot be found from it.");
        }
        final Map<String, DhdShape> dhds = type != null ? Map.of(type.getName(), type) : V3ShapeRegistry.getDhds();
        return detect(button, facing, new Scope(false, null, Map.of(ring.getShapeName(), ring), dhds, new Exact(frame, ringFacing)));
    }

    /** A frame and ring facing a found gate must have exactly, for a preview that knows what it built; none for any. */
    private record Exact(Set<String> frame, BlockFace facing)
    {
        static final Exact ANY = new Exact(null, null);

        /** Like {@link #ANY} in what it allows, but a different object, so a search for chosen rings is not remembered as a miss. */
        static final Exact CHOSEN = new Exact(null, null);

        boolean allows(final Placement placement)
        {
            return (frame == null || frame.equals(placement.frame())) && (facing == null || facing == placement.grid().facing());
        }
    }

    /** What a detection may look at: the shapes it tries, the gate it re-reads if any, and what it must find. */
    private record Scope(boolean enabledOnly, Stargate existing, Map<String, RingShape> rings, Map<String, DhdShape> dhds,
        Exact exact)
    {
    }

    private static Outcome detect(final Block clicked, final BlockFace facing, final boolean enabledOnly, final Stargate existing)
    {
        return detect(clicked, facing,
            new Scope(enabledOnly, existing, V3ShapeRegistry.getRings(), V3ShapeRegistry.getDhds(), Exact.ANY));
    }

    private static Outcome detect(final Block clicked, final BlockFace facing, final Scope scope)
    {
        if (scope.rings().isEmpty() || scope.dhds().isEmpty() || clicked == null || facing == null)
        {
            return Outcome.NONE;
        }
        final World world = clicked.getWorld();
        if (!loaded(world, clicked.getX(), clicked.getZ()))
        {
            return Outcome.NONE;
        }
        final Block holder = holderOfButton(clicked, facing);
        if (!loaded(world, holder.getX(), holder.getZ()))
        {
            return Outcome.NONE;
        }
        final boolean memo = scope.existing() == null && scope.exact() == Exact.ANY;
        if (memo && DhdNegativeCache.missed(world, holder.getX(), holder.getY(), holder.getZ(), facing))
        {
            return Outcome.NONE;
        }
        Outcome outcome;
        try
        {
            final Search found = new Search(world, clicked, holder, scope.existing(), new ReadBudget(readBudget));
            found.exact = scope.exact();
            outcome = search(found, facing, scope.enabledOnly(), scope.rings().values(), scope.dhds().values());
        }
        catch (final ReadBudget.Exceeded spent)
        {
            // Told, as a cut-short search is, and not remembered as a miss: nothing was found because the search ran out.
            outcome = new Outcome(null, "Too many blocks stand around that DHD to read in one go; clear some of the "
                + "stray blocks nearby, or build the gate away from them.");
        }
        if (memo && outcome.gate() == null && outcome.ambiguity() == null)
        {
            DhdNegativeCache.remember(world, holder.getX(), holder.getY(), holder.getZ(), facing);
        }
        return outcome;
    }

    /** What one search shares from step to step: where it stands, what it may read, and the DHD once found. */
    private static final class Search
    {
        final World world;
        final Block clicked;
        final Block holder;
        final Stargate existing;
        final ReadBudget budget;
        DhdMatch dhd;
        Exact exact = Exact.ANY;
        int range;
        int radius;
        Set<String> dhdCells;
        Set<Long> standing;
        /** Rings tried and cheap checks made, counted against {@link #maxAttempts} and {@link #maxWork}; cut when spent. */
        int attempts;
        int work;
        boolean cut;
        /** The way the clicked button faces, which settles a ring the DHD stands in the plane of. */
        BlockFace buttonFacing;

        Search(final World world, final Block clicked, final Block holder, final Stargate existing, final ReadBudget budget)
        {
            this.world = world;
            this.clicked = clicked;
            this.holder = holder;
            this.existing = existing;
            this.budget = budget;
        }
    }

    private static Outcome search(final Search s, final BlockFace facing, final boolean enabledOnly,
        final Iterable<RingShape> rings, final Iterable<DhdShape> dhds)
    {
        s.dhd = bestDhd(s.world, s.holder, facing, dhds, s.budget);
        final List<RingShape> usable = new ArrayList<>();
        for (final RingShape ring : rings)
        {
            if (!enabledOnly || StargateShapeRegistry.isEnabled(ring.getShapeName()))
            {
                usable.add(ring);
            }
        }
        if (s.dhd == null || usable.isEmpty())
        {
            return Outcome.NONE;
        }
        s.range = DhdRange.of(s.dhd.shape());
        final int reach = reachOf(usable);
        s.radius = searchRadius(s.range, reach);
        final Set<Material> materials = materialsOf(usable);
        final List<int[]> candidates = scan(s.world, s.holder, s.radius, s.budget, materials);
        // "In range" is decided by the nearest block of a ring (see fit), so a ring in range has all of its blocks
        // within range plus its own reach of the holder: the count can only rule a ring out over that whole cube.
        // A cube cut down to the scan budget no longer holds a whole ring, so then there is no count to test.
        final boolean wholeRings = s.radius >= s.range + reach;
        if (wholeRings && candidates.size() < usable.stream().mapToInt(DhdFirstDetection::frameCells).min().orElse(0))
        {
            return Outcome.NONE;
        }
        s.dhdCells = dhdCells(s.dhd);
        s.standing = new HashSet<>();
        for (final int[] c : candidates)
        {
            s.standing.add(pack(c[0], c[1], c[2]));
        }
        s.buttonFacing = facing;
        final List<Placement> placements = placements(s, usable, candidates);
        if (s.cut)
        {
            // A search that was stopped has not seen every ring, so what it found is not the best: refuse rather than bind it.
            return new Outcome(null, "Too many blocks like the ring's frame stand around that DHD to tell which gate you mean; "
                + "clear the stray ones, or build the gate away from them.");
        }
        return choose(s.world, s.clicked, s.dhd, placements);
    }

    /** A block position as one number, so a search holds no strings per block. */
    private static long pack(final int x, final int y, final int z)
    {
        return ((x & 0x3FFFFFFL) << 38) | ((z & 0x3FFFFFFL) << 12) | (y & 0xFFFL);
    }

    /** Blocks in the cube of a radius. */
    private static long cube(final int radius)
    {
        final long side = (2L * radius) + 1;
        return side * side * side;
    }

    private static boolean loaded(final World world, final int x, final int z)
    {
        return world.isChunkLoaded(x >> 4, z >> 4);
    }

    // ---- the DHD ---------------------------------------------------------------------------

    /**
     * Whether a block can hold a DHD's button: anything that is not air, liquid, a sign or a button.
     * The plan recommends any solid block (decision 9); this is the one place that says what that means.
     *
     * @param m
     *            what stands in the holder's cell
     * @return true if a button can hang on it
     */
    static boolean canHold(final Material m)
    {
        return m != null && !MaterialUtils.isAirMaterial(m) && m != Material.WATER && m != Material.LAVA
            && !MaterialUtils.isWallSign(m) && !MaterialUtils.isButton(m);
    }

    private static DhdMatch bestDhd(final World world, final Block holder, final BlockFace facing,
        final Iterable<DhdShape> types, final ReadBudget budget)
    {
        DhdMatch best = null;
        for (final DhdShape type : types)
        {
            final DhdMatch match = matchDhd(world, holder, facing, type, budget);
            if (match != null && (best == null || beats(match, best)))
            {
                best = match;
            }
        }
        return best;
    }

    /** A hung sign first, then the type that accounts for more cells, then name (so the answer is stable). */
    private static boolean beats(final DhdMatch a, final DhdMatch b)
    {
        if (a.signHung() != b.signHung())
        {
            return a.signHung();
        }
        if (a.cells() != b.cells())
        {
            return a.cells() > b.cells();
        }
        return a.shape().getName().compareTo(b.shape().getName()) < 0;
    }

    /**
     * Whether one DHD type stands around this holder.
     *
     * <p>Its {@code :A} is the holder; every {@code S} cell and the {@code :D} cell must be able to hold a
     * block; a type with a dial sign needs a wall sign actually hung on its {@code :D} cell (so a Sign DHD
     * with no sign is a Plain one, as it is today). A cell in an unloaded chunk is a miss, never a load.
     */
    private static DhdMatch matchDhd(final World world, final Block holder, final BlockFace facing, final DhdShape type,
        final ReadBudget budget)
    {
        final DhdShape.Marker a = type.getActivation();
        final GateGrid grid = GateGrid.fromMarker(a.layer(), a.position(), holder.getX(), holder.getY(), holder.getZ(), facing);
        if (!canHold(typeAt(world, grid, a.layer(), a.position(), budget)))
        {
            return null;
        }
        int cells = 0;
        for (int layerIdx = 1; layerIdx < type.getLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = type.getLayers().get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            for (final Integer[] pos : layer.getLayerBlockPositions())
            {
                if (!canHold(typeAt(world, grid, layerIdx, new int[] {0, pos[1], pos[2]}, budget)))
                {
                    return null;
                }
                cells++;
            }
        }
        boolean signHung = false;
        if (type.hasSign())
        {
            final DhdShape.Marker d = type.getDialSign().orElseThrow();
            final int x = grid.x(d.layer(), d.position()[2]);
            final int y = grid.y(d.position()[1]);
            final int z = grid.z(d.layer(), d.position()[2]);
            final Block signHolder = loaded(world, x + facing.getModX(), z + facing.getModZ()) ? read(world, x, y, z, budget) : null;
            signHung = signHolder != null && canHold(signHolder.getType())
                && MaterialUtils.isWallSign(signHolder.getRelative(facing).getType());
            if (!signHung)
            {
                return null;
            }
        }
        return new DhdMatch(type, grid, signHung, cells);
    }

    /** A cell's material, or null (so not holdable) where the chunk is not loaded. */
    private static Material typeAt(final World world, final GateGrid grid, final int layerIdx, final int[] pos,
        final ReadBudget budget)
    {
        final Block b = read(world, grid.x(layerIdx, pos[2]), grid.y(pos[1]), grid.z(layerIdx, pos[2]), budget);
        return b == null ? null : b.getType();
    }

    /** One charged read; null, and no read, where the chunk is not loaded. */
    private static Block read(final World world, final int x, final int y, final int z, final ReadBudget budget)
    {
        if (!loaded(world, x, z))
        {
            return null;
        }
        budget.charge();
        return world.getBlockAt(x, y, z);
    }

    // ---- the scan --------------------------------------------------------------------------

    /**
     * Every block within a cube around a centre that is frame material of some palette, reading each
     * block once and skipping any chunk that is not loaded.
     */
    static List<int[]> scan(final World world, final Block centre, final int radius, final ReadBudget budget)
    {
        return scan(world, centre, radius, budget, Set.of());
    }

    /** As above, and a block of any of the extra materials counts too. */
    static List<int[]> scan(final World world, final Block centre, final int radius, final ReadBudget budget,
        final Set<Material> extra)
    {
        final List<int[]> found = new ArrayList<>();
        for (int x = centre.getX() - radius; x <= centre.getX() + radius; x++)
        {
            for (int z = centre.getZ() - radius; z <= centre.getZ() + radius; z++)
            {
                if (!loaded(world, x, z))
                {
                    continue;
                }
                for (int y = centre.getY() - radius; y <= centre.getY() + radius; y++)
                {
                    budget.charge();
                    final Material type = world.getBlockAt(x, y, z).getType();
                    if (StargateHelper.isPossibleGateFrameMaterial(type) || extra.contains(type))
                    {
                        found.add(new int[] {x, y, z});
                    }
                }
            }
        }
        return found;
    }

    /** The range plus the biggest ring's reach, cut down to what {@link #SCAN_BUDGET} allows. */
    private static int searchRadius(final int range, final int reach)
    {
        int radius = range + reach;
        while (radius > range && cube(radius) > SCAN_BUDGET)
        {
            radius--;
        }
        return radius;
    }

    /** How far the biggest of the rings reaches from any one of its blocks. */
    private static int reachOf(final List<RingShape> rings)
    {
        int reach = 0;
        for (final RingShape ring : rings)
        {
            reach = Math.max(reach, extent(ring));
        }
        return reach;
    }

    /** The frame materials of the loaded rings, which no version 2 shape or material group need name. */
    private static Set<Material> materialsOf(final List<RingShape> rings)
    {
        final Set<Material> materials = EnumSet.noneOf(Material.class);
        for (final RingShape ring : rings)
        {
            if (ring.getShapeStructureMaterial() != null)
            {
                materials.add(ring.getShapeStructureMaterial());
            }
        }
        return materials;
    }

    private static int extent(final RingShape ring)
    {
        int reach = ring.getShapeLayers().size();
        for (final StargateShapeLayer layer : ring.getShapeLayers())
        {
            if (layer != null)
            {
                for (final Integer[] pos : layer.getLayerBlockPositions())
                {
                    reach = Math.max(reach, Math.max(pos[1], pos[2]));
                }
                for (final Integer[] pos : layer.getLayerChevronPositions())
                {
                    reach = Math.max(reach, Math.max(pos[1], pos[2]));
                }
            }
        }
        return reach;
    }

    /** The keys of a layer's lit cells ([S:L#n]), which may be built in the chevron material instead of the frame's. */
    private static Set<Long> litCells(final StargateShapeLayer layer)
    {
        final Set<Long> lit = new HashSet<>();
        for (final List<Integer[]> wave : layer.getLayerLightPositions())
        {
            if (wave != null)
            {
                wave.forEach(p -> lit.add(StargateHelper.cellKey(p)));
            }
        }
        return lit;
    }

    /** The frame cells of a layer that must be frame material: not its lit cells. */
    private static List<Integer[]> mustBeFrame(final StargateShapeLayer layer)
    {
        final Set<Long> lit = litCells(layer);
        return layer.getLayerBlockPositions().stream().filter(p -> !lit.contains(StargateHelper.cellKey(p))).toList();
    }

    /** The frame cells a ring must have in frame material: its lit cells may be chevron material instead. */
    private static int frameCells(final RingShape ring)
    {
        int count = 0;
        for (final StargateShapeLayer layer : ring.getShapeLayers())
        {
            if (layer != null)
            {
                count += mustBeFrame(layer).size();
            }
        }
        return count;
    }

    // ---- the ring --------------------------------------------------------------------------

    /**
     * The ring's reference cell: its {@code :EP} if that is a frame cell, else its first frame cell.
     *
     * @param layer
     *            the layer's number
     * @param row
     *            the row in it
     * @param col
     *            the column in it
     */
    private record Reference(int layer, int row, int col)
    {
        int[] pos()
        {
            return new int[] {0, row, col};
        }
    }

    private static Reference referenceOf(final RingShape ring)
    {
        Reference exit = null;
        for (int layerIdx = 1; layerIdx < ring.getShapeLayers().size(); layerIdx++)
        {
            final Reference here = exitCell(ring.getShapeLayers().get(layerIdx), layerIdx);
            exit = here != null ? here : exit;
        }
        return exit != null ? exit : firstFrameCell(ring);
    }

    /** The layer's {@code :EP} cell if it is one of its frame cells. */
    private static Reference exitCell(final StargateShapeLayer layer, final int layerIdx)
    {
        final int[] ep = layer == null ? null : layer.getLayerPlayerExitPosition();
        if (ep == null || ep.length != 3)
        {
            return null;
        }
        // A lit exit cell may be built in the chevron material, which the scan does not collect: it cannot anchor.
        final boolean onFrame = mustBeFrame(layer).stream().anyMatch(p -> p[1] == ep[1] && p[2] == ep[2]);
        return onFrame ? new Reference(layerIdx, ep[1], ep[2]) : null;
    }

    private static Reference firstFrameCell(final RingShape ring)
    {
        for (int layerIdx = 1; layerIdx < ring.getShapeLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = ring.getShapeLayers().get(layerIdx);
            final List<Integer[]> cells = layer == null ? List.of() : mustBeFrame(layer);
            if (!cells.isEmpty())
            {
                return new Reference(layerIdx, cells.get(0)[1], cells.get(0)[2]);
            }
        }
        return null;
    }

    private static List<Placement> placements(final Search s, final List<RingShape> rings, final List<int[]> candidates)
    {
        final Map<String, Placement> found = new LinkedHashMap<>();
        for (final RingShape ring : rings)
        {
            final Reference reference = referenceOf(ring);
            if (reference != null && !placeRing(s, ring, reference, candidates, found))
            {
                break;
            }
        }
        return new ArrayList<>(found.values());
    }

    /** Tries one ring at every candidate and facing; false once the search has been cut short. */
    private static boolean placeRing(final Search s, final RingShape ring, final Reference reference, final List<int[]> candidates,
        final Map<String, Placement> found)
    {
        final List<int[]> sample = sampleOf(ring);
        for (final BlockFace facing : FACINGS)
        {
            for (final int[] c : candidates)
            {
                final GateGrid grid = GateGrid.fromMarker(reference.layer(), reference.pos(), c[0], c[1], c[2], facing);
                if (!tryCandidate(s, ring, sample, grid, c, found))
                {
                    return false;
                }
            }
        }
        return true;
    }

    /** One ring at one candidate and facing; false once the search has been cut short. */
    private static boolean tryCandidate(final Search s, final RingShape ring, final List<int[]> sample, final GateGrid grid,
        final int[] anchor, final Map<String, Placement> found)
    {
        // The cheap checks below cost no reads, but they are work all the same, and with many ring files it adds up:
        // it is capped too, and ends the search as the attempts cap does.
        if (++s.work > maxWork)
        {
            s.cut = true;
            return false;
        }
        // Cheap rejections first, from what the scan already holds and without a read, so a floor of the
        // ring's own frame material is not an attempt at every block of it.
        if (!notBehind(grid, s.holder) || !samplesStand(grid, sample, s.standing, s.holder, s.radius))
        {
            return true;
        }
        if (++s.attempts > maxAttempts)
        {
            s.cut = true;
            return false;
        }
        final Placement placement = tryPlace(s, ring, grid, anchor);
        if (placement != null && s.exact.allows(placement))
        {
            keep(s, found, ring.getShapeName() + "|" + placement.frame(), placement);
        }
        return true;
    }

    /**
     * Keeps a placement. A symmetric ring built in the plane of its DHD fits facing either way with the same frame:
     * the facing the DHD's button faces wins; if neither does, the placement is marked undecided, and only if it then
     * wins the choice between rings is the press refused for it.
     */
    private static void keep(final Search s, final Map<String, Placement> found, final String key, final Placement placement)
    {
        final Placement held = found.putIfAbsent(key, placement);
        if (held == null || held.grid().facing() == placement.grid().facing())
        {
            return;
        }
        if (placement.grid().facing() == s.buttonFacing)
        {
            found.put(key, placement);
        }
        else if (!held.undecided() && held.grid().facing() != s.buttonFacing)
        {
            found.put(key, held.asUndecided());
        }
    }

    private static Placement tryPlace(final Search s, final RingShape ring, final GateGrid grid, final int[] anchor)
    {
        if (!chunksLoaded(s.world, anchor, extent(ring)))
        {
            return null;
        }
        final Stargate gate = StargateHelper.matchAtGrid(s.clicked, grid, ring, s.budget);
        return gate == null ? null : fit(s, ring, gate, grid);
    }

    /**
     * A dozen of a ring's frame cells, spread through all of them, which must all be frame material for the ring to
     * stand anywhere: {@code {layer, row, column}} each. A lit cell ([S:L#n]) may be built in the chevron material,
     * which the scan does not collect, as {@code StargateHelper.cellMatches} accepts, so it is never a sample.
     */
    private static List<int[]> sampleOf(final RingShape ring)
    {
        final List<int[]> all = new ArrayList<>();
        for (int layerIdx = 1; layerIdx < ring.getShapeLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = ring.getShapeLayers().get(layerIdx);
            if (layer != null)
            {
                for (final Integer[] p : mustBeFrame(layer))
                {
                    all.add(new int[] {layerIdx, p[1], p[2]});
                }
            }
        }
        final List<int[]> sample = new ArrayList<>();
        final int step = Math.max(1, all.size() / 12);
        for (int i = 0; i < all.size(); i += step)
        {
            sample.add(all.get(i));
        }
        return sample;
    }

    /** Whether every sampled frame cell that lies within the scanned cube is a block the scan found. */
    private static boolean samplesStand(final GateGrid grid, final List<int[]> sample, final Set<Long> standing,
        final Block holder, final int radius)
    {
        for (final int[] cell : sample)
        {
            final int x = grid.x(cell[0], cell[2]);
            final int y = grid.y(cell[1]);
            final int z = grid.z(cell[0], cell[2]);
            final boolean inCube = Math.abs(x - holder.getX()) <= radius && Math.abs(y - holder.getY()) <= radius
                && Math.abs(z - holder.getZ()) <= radius;
            if (inCube && !standing.contains(pack(x, y, z)))
            {
                return false;
            }
        }
        return true;
    }

    /** Every chunk a ring anchored at a cell could touch is loaded, so matching it reads no unloaded chunk. */
    private static boolean chunksLoaded(final World world, final int[] c, final int reach)
    {
        for (int cx = (c[0] - reach) >> 4; cx <= (c[0] + reach) >> 4; cx++)
        {
            for (int cz = (c[2] - reach) >> 4; cz <= (c[2] + reach) >> 4; cz++)
            {
                if (!world.isChunkLoaded(cx, cz))
                {
                    return false;
                }
            }
        }
        return true;
    }

    /** {@link #chunksLoaded} for a test, which has no better way in. */
    static boolean chunksLoadedForTest(final World world, final int[] c, final int reach)
    {
        return chunksLoaded(world, c, reach);
    }

    /** The ring faces the side the DHD stands on: the DHD is never behind the ring plane (layers grow toward the front). */
    private static boolean notBehind(final GateGrid grid, final Block holder)
    {
        final BlockFace f = grid.facing();
        final int plane = (grid.ox() * f.getModX()) + (grid.oz() * f.getModZ());
        return ((holder.getX() * f.getModX()) + (holder.getZ() * f.getModZ())) >= plane;
    }

    private static Placement fit(final Search s, final RingShape ring, final Stargate gate, final GateGrid grid)
    {
        // Only a ring nobody else has registered is a candidate; a gate may re-match its own frame.
        if (ownedElsewhere(s, gate.getGateStructureBlocks())
            || intersects(workingSpace(gate), s.dhdCells) || ownedByAnother(s.world, s.dhdCells, s.existing))
        {
            return null;
        }
        final Set<String> frame = keysOf(gate.getGateStructureBlocks());
        long nearest = Long.MAX_VALUE;
        for (final String k : frame)
        {
            nearest = Math.min(nearest, distanceSquared(s.holder, k));
        }
        for (final Location l : gate.getGatePortalBlocks())
        {
            nearest = Math.min(nearest, distanceSquared(s.holder, key(l)));
        }
        if (nearest > (long) s.range * s.range)
        {
            return null;
        }
        return new Placement(ring, gate, grid, frame, atRingsSpot(ring, grid, s.holder), nearest, false);
    }

    /** Whether any of the blocks belongs to a gate other than the one being re-read. */
    private static boolean ownedElsewhere(final Search s, final List<Location> blocks)
    {
        for (final Location l : blocks)
        {
            final Stargate owner = StargateManager.getGateFromBlock(s.world.getBlockAt(l.getBlockX(), l.getBlockY(), l.getBlockZ()));
            if (owner != null && owner != s.existing)
            {
                return true;
            }
        }
        return false;
    }

    /** Whether the holder stands exactly where the ring says its DHD goes. */
    private static boolean atRingsSpot(final RingShape ring, final GateGrid grid, final Block holder)
    {
        if (!ring.hasDhdSpot())
        {
            return false;
        }
        final int[] p = ring.getDhdPosition();
        return grid.x(ring.getDhdLayer(), p[2]) == holder.getX() && grid.y(p[1]) == holder.getY()
            && grid.z(ring.getDhdLayer(), p[2]) == holder.getZ();
    }

    /** Whether any cell of the DHD belongs to a gate other than the one being re-read. */
    private static boolean ownedByAnother(final World world, final Set<String> cells, final Stargate existing)
    {
        for (final String k : cells)
        {
            final String[] p = k.split(",");
            final Stargate owner = StargateManager.getGateFromBlock(
                world.getBlockAt(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])));
            if (owner != null && owner != existing)
            {
                return true;
            }
        }
        return false;
    }

    /** Portal, woosh and exit cells: where nothing of a DHD may stand. */
    private static Set<String> workingSpace(final Stargate gate)
    {
        final Set<String> space = new HashSet<>();
        for (final Location l : gate.getGatePortalBlocks())
        {
            space.add(key(l));
        }
        for (final List<Location> wave : gate.getGateWooshBlocks())
        {
            if (wave != null)
            {
                for (final Location l : wave)
                {
                    space.add(key(l));
                }
            }
        }
        for (final Location l : new Location[] {gate.getGatePlayerTeleportLocation(), gate.getGateMinecartTeleportLocation()})
        {
            if (l != null)
            {
                space.add(key(l));
            }
        }
        return space;
    }

    /** Every cell a DHD occupies, with the button, sign and lever cells in front of their holders. */
    private static Set<String> dhdCells(final DhdMatch dhd)
    {
        final Set<String> cells = new HashSet<>();
        final GateGrid g = dhd.grid();
        for (int layerIdx = 1; layerIdx < dhd.shape().getLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = dhd.shape().getLayers().get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            for (final Integer[] pos : layer.getLayerBlockPositions())
            {
                cells.add(cell(g, layerIdx, pos[1], pos[2]));
            }
            for (final int[] holder : new int[][] {layer.getLayerActivationPosition(), layer.getLayerDialSignPosition(),
                layer.getLayerIrisActivationPosition()})
            {
                if (holder.length == 3)
                {
                    cells.add(cell(g, layerIdx, holder[1], holder[2]));
                    cells.add(cell(g, layerIdx + 1, holder[1], holder[2]));
                }
            }
            for (final int[] free : new int[][] {layer.getLayerRedstoneDialActivationPosition(),
                layer.getLayerRedstoneSignActivationPosition(), layer.getLayerRedstoneGateActivatedPosition()})
            {
                if (free.length == 3)
                {
                    cells.add(cell(g, layerIdx, free[1], free[2]));
                }
            }
        }
        return cells;
    }

    private static String cell(final GateGrid g, final int layerIdx, final int row, final int col)
    {
        return g.x(layerIdx, col) + "," + g.y(row) + "," + g.z(layerIdx, col);
    }

    private static boolean intersects(final Set<String> a, final Set<String> b)
    {
        for (final String k : b)
        {
            if (a.contains(k))
            {
                return true;
            }
        }
        return false;
    }

    private static String key(final Location l)
    {
        return l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
    }

    private static long distanceSquared(final Block holder, final String key)
    {
        final String[] p = key.split(",");
        final long dx = Long.parseLong(p[0]) - holder.getX();
        final long dy = Long.parseLong(p[1]) - holder.getY();
        final long dz = Long.parseLong(p[2]) - holder.getZ();
        return (dx * dx) + (dy * dy) + (dz * dz);
    }

    // ---- choosing --------------------------------------------------------------------------

    /**
     * Best fit first (more frame blocks), then the ring's own {@code :DHD} spot, then the nearer ring,
     * then name. Change the order here.
     */
    private static Comparator<Placement> ranked()
    {
        return Comparator.comparingInt(Placement::frameCount).reversed()
            .thenComparing((Placement p) -> !p.exactSpot())
            .thenComparingLong(Placement::distanceSquared)
            .thenComparing(p -> p.ring().getShapeName());
    }

    private static boolean tied(final Placement a, final Placement b)
    {
        return a.frameCount() == b.frameCount() && a.exactSpot() == b.exactSpot()
            && a.distanceSquared() == b.distanceSquared();
    }

    private static Outcome choose(final World world, final Block clicked, final DhdMatch dhd, final List<Placement> placements)
    {
        if (placements.isEmpty())
        {
            return Outcome.NONE;
        }
        placements.sort(ranked());
        final Placement best = placements.get(0);
        for (final Placement other : placements.subList(1, placements.size()))
        {
            if (tied(best, other) && !other.frame().equals(best.frame()))
            {
                return new Outcome(null, "Two gates are equally near this DHD: " + describe(best) + " and " + describe(other)
                    + ". Build the DHD closer to one, or use /wormhole gate dhd add <gate>.");
            }
        }
        if (best.undecided())
        {
            return new Outcome(null, "The DHD stands in the plane of the ring " + best.ring().getShapeName()
                + ", so the ring could face either way; stand the DHD in front of it or behind it.");
        }
        // A server that turned off an old paired name (StandardSignDial) keeps that ring and DHD type off however it is built.
        if (!StargateShapeRegistry.isEnabled(best.ring().getShapeName(), dhd.shape().getName()))
        {
            return Outcome.NONE;
        }
        return new Outcome(bind(world, clicked, dhdFacingOf(dhd), dhd, best.gate(), best.ring()), null);
    }

    /** The facing the DHD was matched with: its grid's own. */
    private static BlockFace dhdFacingOf(final DhdMatch dhd)
    {
        return dhd.grid().facing();
    }

    /** Binds the DHD to the ring's gate: its markers, its type, and the way its button faces. */
    private static Stargate bind(final World world, final Block clicked, final BlockFace facing, final DhdMatch dhd,
        final Stargate gate, final RingShape ring)
    {
        final StargateHelper.GateFrame dhdFrame = new StargateHelper.GateFrame(world, dhd.grid());
        boolean signed = false;
        for (int layerIdx = 1; layerIdx < dhd.shape().getLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = dhd.shape().getLayers().get(layerIdx);
            if (layer != null)
            {
                signed |= StargateHelper.recordDialSign(gate, dhdFrame, layer, layerIdx);
                StargateHelper.recordIrisLever(gate, dhdFrame, layer, layerIdx);
                StargateHelper.recordRedstoneMarkers(gate, dhdFrame, layer, layerIdx);
            }
        }
        gate.setGateDialLeverBlock(clicked);
        gate.setGateSignPowered(signed);
        gate.setDhdType(dhd.shape().getName());
        gate.setDhdFacing(facing);
        StargateHelper.applyRedstoneWiring(gate, dhdFrame, ring);
        return gate;
    }

    private static String describe(final Placement p)
    {
        return p.ring().getShapeName() + " at " + p.frame().iterator().next();
    }
}
