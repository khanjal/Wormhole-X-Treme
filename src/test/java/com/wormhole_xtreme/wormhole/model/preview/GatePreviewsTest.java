package com.wormhole_xtreme.wormhole.model.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.function.Predicate;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.util.logging.Level;

import org.bukkit.Axis;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Switch;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.invocation.Invocation;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.config.ConfigManager;
import com.wormhole_xtreme.wormhole.config.ConfigManager.ConfigKeys;
import com.wormhole_xtreme.wormhole.config.ConfigTestSupport;
import com.wormhole_xtreme.wormhole.integration.RegionFlagsTestSupport;
import com.wormhole_xtreme.wormhole.logic.DialSpin;
import com.wormhole_xtreme.wormhole.logic.DialSpinPattern;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Cell;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Palette;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Part;
import com.wormhole_xtreme.wormhole.logic.GateGrid;
import com.wormhole_xtreme.wormhole.model.GateSounds;
import com.wormhole_xtreme.wormhole.model.IrisLayering;
import com.wormhole_xtreme.wormhole.model.IrisSweep;
import com.wormhole_xtreme.wormhole.model.IrisSweepDriver;
import com.wormhole_xtreme.wormhole.model.MaterialGroup;
import com.wormhole_xtreme.wormhole.model.MaterialGroupRegistry;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateIrisAnimator;
import com.wormhole_xtreme.wormhole.model.StargateShapeLayer;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.utils.HiddenEntities;
import com.wormhole_xtreme.wormhole.utils.MaterialUtils;
import com.wormhole_xtreme.wormhole.utils.RecordingCreation;
import com.wormhole_xtreme.wormhole.utils.Sounds;

/**
 * What a gate build preview puts in the world, who sees it, and when it goes.
 *
 * <p>Every display here is a real entity on the server. One that is shown to somebody else, saved
 * with the chunk, or left behind when its owner leaves is a block only one player can see the
 * reason for, so each way a preview ends is checked to take its displays with it.
 */
class GatePreviewsTest
{
    /** Standard's frame and chevrons, and the button on its DHD. */
    private static final int STANDARD_BLOCKS = 19;

    /** And its opening, which the server's block limit counts too. */
    private static final int STANDARD_OPENING = 21;

    @TempDir
    File tempDir;

    private WormholeXTreme plugin;
    private World world;
    private Player owner;
    private final List<BlockDisplay> spawned = new ArrayList<>();
    private final List<Interaction> buttons = new ArrayList<>();
    private final Map<Material, BlockData> data = new EnumMap<>(Material.class);
    private Runnable dialStep;
    /**
     * Every iris step booked and not cancelled, in the order they were booked.
     *
     * <p>A map rather than one slot. Holding only the latest hides a sweep that was never
     * called off: the second sweep's booking simply overwrites the first's, and a test can no
     * longer tell one running sweep from two.
     */
    private final Map<Integer, Runnable> irisPending = new LinkedHashMap<>();
    private int nextIrisTask = 1;
    private BukkitTask dialTask;
    private final List<Long> dialDelays = new ArrayList<>();
    /**
     * Holds an iris sweep's next step, with a cancel that really drops it.
     *
     * <p>A task mock that accepts {@code cancel()} and does nothing makes a called-off sweep
     * look exactly like a running one, so an iris toggled twice would run the first sweep's
     * leftovers over the second's and the test would never notice.
     *
     * @param step
     *            the step the sweep booked
     * @return the task standing for it
     */
    private BukkitTask bookIrisStep(final Runnable step)
    {
        final int id = nextIrisTask++;
        irisPending.put(id, step);
        final BukkitTask task = mock(BukkitTask.class);
        doAnswer(invocation ->
        {
            irisPending.remove(id);
            return null;
        }).when(task).cancel();
        return task;
    }

    /**
     * Runs an iris sweep to its end.
     *
     * <p>The iris arrives a ring at a time now, booked through the same {@code later} seam the
     * dial uses, so a test that wants the finished iris has to run the sweep out first -- the
     * same way {@link #dialStep} is run for a dial.
     */
    private void finishIrisSweep()
    {
        for (int guard = 0; !irisPending.isEmpty() && (guard < 60); guard++)
        {
            final Integer id = irisPending.keySet().iterator().next();
            irisPending.remove(id).run();
        }
    }

    /** What stands in the world, by x, y and z; air everywhere else. */
    private final Map<List<Integer>, Material> standing = new HashMap<>();
    /** Players online besides the owner. */
    private final Map<UUID, Player> others = new HashMap<>();
    /** Where a block was written, in order. */
    private final List<List<Integer>> written = new ArrayList<>();
    private final long[] now = { 1_000_000L };
    private Stargate3DShape standard;
    private final RecordingCreation creation = new RecordingCreation(type ->
    {
        if (type == Interaction.class)
        {
            final Interaction button = mock(Interaction.class);
            when(button.isValid()).thenReturn(true);
            buttons.add(button);
            return button;
        }
        final BlockDisplay display = mock(BlockDisplay.class);
        when(display.isValid()).thenReturn(true);
        spawned.add(display);
        return display;
    });

    @BeforeEach
    void setUp() throws Exception
    {
        plugin = mock(WormholeXTreme.class);
        PluginTestSupport.install(plugin);
        ConfigTestSupport.clear();
        // These tests pin the chevrons' and the woosh's timing; the ring's turn has its own test.
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, false);
        standard = new Stargate3DShape(Files.readAllLines(
            Paths.get("src/test/resources/shapes/legacy/Standard.shape")).toArray(new String[0]));

        world = mock(World.class);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv ->
        {
            final Block block = mock(Block.class);
            when(block.getBlockData()).thenAnswer(read -> GatePreviews.blockData.apply(
                (standing.get(List.of(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))) == null) ? Material.AIR
                    : standing.get(List.of(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)))));
            final List<Integer> at = List.of(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            // AIR rather than null where nothing stands: that is what a real block answers, and
            // the layering asks whether a cell is air before drawing into it.
            when(block.getType()).thenReturn(standing.getOrDefault(at, Material.AIR));
            Mockito.doAnswer(set ->
            {
                written.add(at);
                data.forEach((material, shown) ->
                {
                    if (shown == set.getArgument(0))
                    {
                        standing.put(at, material);
                    }
                });
                return null;
            }).when(block).setBlockData(any(BlockData.class), Mockito.anyBoolean());
            return block;
        });
        final WorldBorder border = mock(WorldBorder.class);
        when(border.isInside(any(Location.class))).thenReturn(true);
        when(world.getWorldBorder()).thenReturn(border);
        GatePreviews.occupied = (w, x, y, z) -> false;
        HiddenEntities.creationWith(creation);

        owner = mock(Player.class);
        when(owner.getUniqueId()).thenReturn(UUID.randomUUID());
        when(owner.getWorld()).thenReturn(world);
        standAt(0.5, 0.5, 180f);

        GatePreviews.clock = () -> now[0];
        GatePreviews.online = id -> id.equals(owner.getUniqueId()) ? owner : others.get(id);
        // Buttons and levers share Switch data, as on a server.
        GatePreviews.blockData = material -> data.computeIfAbsent(material,
            m -> ((m == Material.STONE_BUTTON) || (m == Material.LEVER)) ? buttonData() : mock(BlockData.class));
        GatePreviews.later = (ticks, step) ->
        {
            dialStep = step;
            dialDelays.add(ticks);
            dialTask = mock(BukkitTask.class);
            return dialTask;
        };
        GatePreviews.irisLater = (ticks, step) -> bookIrisStep(step);
    }

    @AfterEach
    void tearDown() throws Exception
    {
        GatePreviews.clear();
        MaterialGroupRegistry.load(null);
        HiddenEntities.creationWith(null);
        ConfigTestSupport.clear();
        IrisSweepDriver.resetPaceForTest();
        PluginTestSupport.remove();
    }

    private static Directional buttonData()
    {
        final Switch data = mock(Switch.class);
        when(data.getFaces()).thenReturn(Set.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST));
        return data;
    }

    /** Puts the owner's feet at a spot at y 64, looking along a yaw, level. */
    private void standAt(final double x, final double z, final float yaw)
    {
        when(owner.getLocation()).thenReturn(new Location(world, x, 64.0, z, yaw, 0f));
        when(owner.getEyeLocation()).thenReturn(new Location(world, x, 65.62, z, yaw, 0f));
    }

    /** Standard, north of whoever looks north from the origin: its DHD in the block in front. */
    private List<Cell> standardLookingNorth()
    {
        return GateBlueprint.of(standard, GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH));
    }

    /**
     * A preview is one display a block, not saved, hidden from everybody, and shown to its owner.
     *
     * <p>The hiding has to happen before the display is added to the world, or every player in
     * range is sent it first.
     */
    @Test
    void aPreviewIsOneHiddenUnsavedDisplayABlockShownOnlyToItsOwner()
    {
        final Player bystander = mock(Player.class);

        assertEquals(GatePreviews.Shown.SHOWN, GatePreviews.show(owner, standard, null));

        assertEquals(STANDARD_BLOCKS, spawned.size());
        assertEquals(1, buttons.size(), "and the box a click on its button lands on");
        assertEquals(Collections.nCopies(STANDARD_BLOCKS + 1, true), creation.hiddenWhenAdded,
            "each unsaved and hidden by the time it was added");
        for (final BlockDisplay display : spawned)
        {
            final InOrder order = inOrder(display, owner);
            order.verify(display).setBlock(any(BlockData.class));
            order.verify(owner).showEntity(plugin, display);
        }
        verifyNoInteractions(bystander);
    }

    /** Each display stands on a cell of the blueprint, and the button is turned to face the builder. */
    @Test
    void theDisplaysStandOnTheBlueprintWithTheButtonFacingTheBuilder()
    {
        final List<Location> places = creation.places;
        final Directional button = buttonData();
        GatePreviews.blockData = material -> (material == Material.STONE_BUTTON) ? button : mock(BlockData.class);

        GatePreviews.show(owner, standard, null);

        final List<Cell> cells = standardLookingNorth();
        assertEquals(cells.size() + 1, places.size(), "the displays, and the button's box last");
        for (int i = 0; i < cells.size(); i++)
        {
            assertEquals(new Location(world, cells.get(i).x(), cells.get(i).y(), cells.get(i).z()), places.get(i));
        }
        verify(button).setFacing(BlockFace.SOUTH);
    }

    /** A second preview stands beside the first, so every shape can be shown side by side. */
    @Test
    void aSecondPreviewStandsBesideTheFirstRatherThanReplacingIt()
    {
        GatePreviews.show(owner, standard, null);
        standAt(40.5, 0.5, 180f);
        GatePreviews.show(owner, standard, null);

        assertEquals(2, GatePreviews.countOf(owner.getUniqueId()));
        assertEquals(2 * STANDARD_BLOCKS, spawned.size());
        spawned.forEach(display -> verify(display, never()).remove());
    }

    /** Clearing takes away the preview looked at, and leaves the others standing. */
    @Test
    void clearingTakesAwayOnlyThePreviewLookedAt()
    {
        GatePreviews.show(owner, standard, null);
        standAt(40.5, 0.5, 180f);
        GatePreviews.show(owner, standard, null);
        final List<BlockDisplay> first = new ArrayList<>(spawned.subList(0, STANDARD_BLOCKS));
        final List<BlockDisplay> second = new ArrayList<>(spawned.subList(STANDARD_BLOCKS, spawned.size()));

        standAt(40.5, 1.5, 0f); // a step back, out of the preview, looking away
        assertFalse(GatePreviews.clearLookedAt(owner), "looking south, away from both");
        standAt(40.5, 0.5, 180f);
        assertTrue(GatePreviews.clearLookedAt(owner));

        second.forEach(display -> verify(display).remove());
        first.forEach(display -> verify(display, never()).remove());
        assertEquals(1, GatePreviews.countOf(owner.getUniqueId()));
    }

    /** clear all takes every preview a player has. */
    @Test
    void clearAllTakesEveryPreview()
    {
        GatePreviews.show(owner, standard, null);
        standAt(40.5, 0.5, 180f);
        GatePreviews.show(owner, standard, null);

        assertEquals(2, GatePreviews.clearAll(owner));

        spawned.forEach(display -> verify(display).remove());
        assertEquals(0, GatePreviews.countOf(owner.getUniqueId()));
    }

    /** Quitting or changing world takes a player's previews with them. */
    @Test
    void forgettingAPlayerTakesTheirPreviews()
    {
        GatePreviews.show(owner, standard, null);

        GatePreviews.forget(owner.getUniqueId());

        spawned.forEach(display -> verify(display).remove());
        assertEquals(0, GatePreviews.blocksShown());
    }

    /**
     * A preview times out once its owner stops using build commands, and not while they keep
     * using them.
     */
    @Test
    void aPreviewTimesOutUnlessItsOwnerKeepsUsingBuildCommands()
    {
        GatePreviews.show(owner, standard, null);

        now[0] += 9 * 60_000L;
        standAt(0.5, 1.5, 0f); // a step back, out of the preview, looking away
        GatePreviews.clearLookedAt(owner);
        now[0] += 6 * 60_000L;
        GatePreviews.tick();
        spawned.forEach(display -> verify(display, never()).remove());

        now[0] += 5 * 60_000L;
        GatePreviews.tick();
        spawned.forEach(display -> verify(display).remove());
        assertEquals(0, GatePreviews.countOf(owner.getUniqueId()));
    }

    /** A gate found where a preview's button stood takes the preview away; one found elsewhere does not. */
    @Test
    void aGateBuiltWhereThePreviewStoodTakesThePreviewAway()
    {
        GatePreviews.show(owner, standard, null);
        final Cell button = standardLookingNorth().stream().filter(c -> c.part() == Part.BUTTON).findFirst()
            .orElseThrow();

        GatePreviews.builtAt(world, button.x() + 1, button.y(), button.z());
        assertEquals(1, GatePreviews.countOf(owner.getUniqueId()));

        GatePreviews.builtAt(world, button.x(), button.y(), button.z());
        assertEquals(0, GatePreviews.countOf(owner.getUniqueId()));
        spawned.forEach(display -> verify(display).remove());
    }

    /** A preview that would take the server past its block limit is refused, and nothing is spawned. */
    @Test
    void aPreviewPastTheServersBlockLimitIsRefused()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_PREVIEW_MAX_BLOCKS, STANDARD_BLOCKS + STANDARD_OPENING);

        assertEquals(GatePreviews.Shown.SHOWN, GatePreviews.show(owner, standard, null));
        assertEquals(GatePreviews.Shown.OVER_LIMIT, GatePreviews.show(owner, standard, null));

        assertEquals(STANDARD_BLOCKS, spawned.size());
        assertEquals(1, GatePreviews.countOf(owner.getUniqueId()));
    }

    /**
     * Asking for a preview the limit refuses still counts as using build commands, so the ones
     * already standing do not time out on a player who is busy trying.
     */
    @Test
    void aRefusedPreviewStillKeepsTheOthersFromTimingOut()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_PREVIEW_MAX_BLOCKS, STANDARD_BLOCKS + STANDARD_OPENING);
        GatePreviews.show(owner, standard, null);

        now[0] += 9 * 60_000L;
        assertEquals(GatePreviews.Shown.OVER_LIMIT, GatePreviews.show(owner, standard, null));
        now[0] += 9 * 60_000L;
        GatePreviews.tick();

        assertEquals(1, GatePreviews.countOf(owner.getUniqueId()), "renewed nine minutes in, so still up at eighteen");
        spawned.forEach(display -> verify(display, never()).remove());
    }

    /**
     * A display the server dropped with its chunk comes back once the chunk is loaded again, and
     * not before: a preview never loads a chunk.
     */
    @Test
    void aDisplayDroppedWithItsChunkComesBackOnlyOnceTheChunkIsLoaded()
    {
        GatePreviews.show(owner, standard, null);
        final BlockDisplay dropped = spawned.get(0);
        when(dropped.isValid()).thenReturn(false);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);

        GatePreviews.tick();
        assertEquals(STANDARD_BLOCKS, spawned.size(), "nothing spawned into an unloaded chunk");

        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        GatePreviews.tick();
        assertEquals(STANDARD_BLOCKS + 1, spawned.size(), "the one dropped display, and only that one");
    }

    /** Disabling the plugin takes every preview on the server. */
    @Test
    void disablingTakesEveryPreviewOnTheServer()
    {
        final Player other = mock(Player.class);
        when(other.getUniqueId()).thenReturn(UUID.randomUUID());
        when(other.getLocation()).thenReturn(new Location(world, 80.5, 64.0, 0.5, 180f, 0f));
        GatePreviews.show(owner, standard, null);
        GatePreviews.show(other, standard, null);

        GatePreviews.restoreAll();

        assertEquals(2 * STANDARD_BLOCKS, spawned.size());
        spawned.forEach(display -> verify(display).remove());
        assertEquals(0, GatePreviews.blocksShown());
    }

    private List<BlockDisplay> ringDisplaysOfWave(final int wave)
    {
        final List<Cell> cells = standardLookingNorth();
        final List<BlockDisplay> out = new ArrayList<>();
        for (int i = 0; i < cells.size(); i++)
        {
            if (cells.get(i).wave() == wave)
            {
                out.add(spawned.get(i));
            }
        }
        return out;
    }

    private List<BlockDisplay> dhdDisplays()
    {
        final List<Cell> cells = standardLookingNorth();
        final List<BlockDisplay> out = new ArrayList<>();
        for (int i = 0; i < cells.size(); i++)
        {
            if (cells.get(i).dhd())
            {
                out.add(spawned.get(i));
            }
        }
        return out;
    }

    /**
     * -activate lights the chevrons a wave at a time, sends the kawoosh out and back, and leaves the
     * opening filled, as a gate dials.
     *
     * <p>Standard has no chevron material, so a lit chevron is its light material, glowstone. The
     * wormhole is water, which no block display draws, so it is sent to the owner as fake blocks
     * the way a real gate draws it: three woosh steps of 21, 13 and 5 cells out, the same back, then
     * the 21-cell opening.
     */
    @Test
    void activatingLightsTheChevronsThenSendsTheKawooshOutAndBackAndFillsTheOpening()
    {
        GatePreviews.show(owner, standard, null);

        assertEquals(GatePreviews.Control.DIALLING, GatePreviews.activate(owner));
        assertNotNull(dialStep, "a dial runs on a timer");

        dialStep.run();
        ringDisplaysOfWave(1).forEach(d -> verify(d).setBlock(data.get(Material.GLOWSTONE)));
        ringDisplaysOfWave(2).forEach(d -> verify(d, never()).setBlock(data.get(Material.GLOWSTONE)));
        for (int wave = 2; wave <= 7; wave++)
        {
            dialStep.run();
        }
        ringDisplaysOfWave(7).forEach(d -> verify(d).setBlock(data.get(Material.GLOWSTONE)));
        verify(owner, never()).sendBlockChange(any(Location.class), any(BlockData.class));

        for (int step = 1; step <= 3; step++)
        {
            dialStep.run();
        }
        verify(owner, times(21 + 13 + 5)).sendBlockChange(any(Location.class), eq(data.get(Material.WATER)));

        dialStep.run();
        dialStep.run();
        dialStep.run();

        verify(owner, times(21 + 13 + 5)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
        verify(owner, times((21 + 13 + 5) + 21)).sendBlockChange(any(Location.class), eq(data.get(Material.WATER)));
        final long light = standard.getShapeLightTicks();
        final long woosh = standard.getShapeWooshTicks();
        final long hold = Stargate.LAST_CHEVRON_PAUSE_TICKS;
        assertEquals(List.of(light, light, light, light, light, light, light, hold, woosh, woosh, woosh, woosh, woosh),
            dialDelays, "chevrons the shape's light ticks apart, the last held before the woosh, and the woosh its"
                + " ticks apart, as a real gate times them, then nothing more");
        assertEquals(STANDARD_BLOCKS, spawned.size(), "the wormhole is fake blocks, not displays");
    }

    /**
     * A preview's wormhole is laid in the preview's own plane, the way a real gate lays its own.
     *
     * <p>The same bug a real gate had: a {@code NETHER_PORTAL} portal material carries an axis,
     * and the default is right for half the gates and edge-on for the other half. Pinned here as
     * well as on the gate because the two draw down different paths, and the whole point of
     * {@code DrawnHorizon} was that a rule living in one of them eventually stops matching the
     * other.
     */
    @Test
    void aPreviewsWormholeIsLaidInThePreviewsPlane()
    {
        final Orientable portal = mock(Orientable.class);
        when(portal.getAxes()).thenReturn(EnumSet.of(Axis.X, Axis.Z));
        data.put(Material.WATER, portal);

        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 10; step++)
        {
            dialStep.run();
        }

        // The builder looks north, so the preview faces south and its opening runs across X.
        verify(portal, atLeastOnce()).setAxis(Axis.X);
        verify(portal, never()).setAxis(Axis.Z);
    }

    /**
     * And so is a preview's shut iris, which stands in displays rather than in sent blocks.
     *
     * <p>A separate path from the wormhole above, and the one a nether-portal iris would come
     * down. The blueprint's own cells are not covered because they cannot be: a blueprint is
     * frame, chevron, button and dial sign, and the opening is a list of its own.
     */
    @Test
    void aPreviewsShutIrisIsLaidInThePreviewsPlane()
    {
        final Orientable iris = mock(Orientable.class);
        when(iris.getAxes()).thenReturn(EnumSet.of(Axis.X, Axis.Z));
        data.put(Material.STONE, iris);

        GatePreviews.show(owner, standard, null);
        GatePreviews.iris(owner);
        finishIrisSweep();

        verify(iris, atLeastOnce()).setAxis(Axis.X);
        verify(iris, never()).setAxis(Axis.Z);
    }

    /** -activate on a gate that is open shuts it down: the chevrons go out and the opening is taken back. */
    @Test
    void activatingAnOpenGateShutsItDown()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }

        assertEquals(GatePreviews.Control.SHUT_DOWN, GatePreviews.activate(owner));

        verify(owner, times((21 + 13 + 5) + 21)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
        ringDisplaysOfWave(1).forEach(d -> verify(d, Mockito.atLeast(2)).setBlock(data.get(Material.OBSIDIAN)));
    }

    /** A gate found where an open preview stood takes back the wormhole it sent its owner. */
    @Test
    void aGateBuiltWhereAnOpenPreviewStoodTakesBackItsWormhole()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }
        final Cell button = standardLookingNorth().stream().filter(c -> c.part() == Part.BUTTON).findFirst()
            .orElseThrow();

        GatePreviews.builtAt(world, button.x(), button.y(), button.z());

        verify(owner, times((21 + 13 + 5) + 21)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
    }

    /** Clearing an open preview whose chunk has unloaded sends nothing back, and loads nothing to do it. */
    @Test
    void clearingAnOpenPreviewInAnUnloadedChunkLeavesTheChunkAlone()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }
        final int sentBack = (21 + 13 + 5);
        verify(owner, times(sentBack)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);

        final long reads = readsOfTheWorld();

        assertEquals(1, GatePreviews.clearAll(owner));

        verify(owner, times(sentBack)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
        assertEquals(reads, readsOfTheWorld(), "nothing read, so nothing loaded");
    }

    private long readsOfTheWorld()
    {
        return Mockito.mockingDetails(world).getInvocations().stream()
            .filter(call -> "getBlockAt".equals(call.getMethod().getName())).count();
    }

    private void place(final Cell cell, final Material material)
    {
        standing.put(List.of(cell.x(), cell.y(), cell.z()), material);
    }

    private static float scaleOf(final BlockDisplay display)
    {
        final ArgumentCaptor<Transformation> drawn = ArgumentCaptor.forClass(Transformation.class);
        verify(display, Mockito.atLeastOnce()).setTransformation(drawn.capture());
        return drawn.getValue().getScale().x();
    }

    /**
     * The guide takes a correctly placed block's display away, draws a block still to place small, and
     * outlines a wrong one in red; turned off, it draws the whole gate again.
     */
    @Test
    void theGuideDrawsWhatIsLeftSmallWhatIsWrongInRedAndNothingOverWhatIsDone()
    {
        final List<Cell> cells = standardLookingNorth();
        GatePreviews.show(owner, standard, null);
        final BlockDisplay done = spawned.get(0);
        final BlockDisplay wrong = spawned.get(1);
        final BlockDisplay left = spawned.get(2);
        place(cells.get(0), Material.OBSIDIAN);
        place(cells.get(1), Material.DIRT);

        assertEquals(GatePreviews.Control.GUIDE_ON, GatePreviews.guide(owner));

        verify(done).remove();
        assertEquals(1.02f, scaleOf(wrong), 1e-6f);
        verify(wrong).setGlowing(true);
        verify(wrong).setGlowColorOverride(Color.RED);
        assertEquals(0.5f, scaleOf(left), 1e-6f);
        verify(left, never()).setGlowing(true);
        assertEquals(STANDARD_BLOCKS, spawned.size(), "nothing new drawn");

        assertEquals(GatePreviews.Control.GUIDE_OFF, GatePreviews.guide(owner));

        assertEquals(STANDARD_BLOCKS + 1, spawned.size(), "the placed block's display back");
        assertEquals(1.0f, scaleOf(wrong), 1e-6f);
        final InOrder glow = inOrder(wrong);
        glow.verify(wrong).setGlowing(true);
        glow.verify(wrong).setGlowing(false);
        assertEquals(1.0f, scaleOf(left), 1e-6f);
    }

    /** With the guide on, a block in the opening is marked in red glass, and the mark goes once it is cleared. */
    @Test
    void theGuideMarksABlockInTheOpeningUntilItIsCleared()
    {
        GatePreviews.show(owner, standard, null);
        final Cell inTheWay = GateBlueprint.openingOf(standard,
            GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH)).get(0);
        place(inTheWay, Material.COBBLESTONE);

        GatePreviews.guide(owner);

        assertEquals(new Location(world, inTheWay.x(), inTheWay.y(), inTheWay.z()),
            creation.places.get(creation.places.size() - 1));
        final BlockDisplay mark = spawned.get(spawned.size() - 1);
        verify(mark).setBlock(data.get(Material.RED_STAINED_GLASS));
        verify(mark).setGlowing(true);

        standing.clear();
        GatePreviews.tick();

        verify(mark).remove();
    }

    /** Once every block is in place and the opening clear, the builder is told, once. */
    @Test
    void theBuilderIsToldOnceWhenEveryBlockIsInPlace()
    {
        final List<Cell> cells = standardLookingNorth();
        GatePreviews.show(owner, standard, null);
        GatePreviews.guide(owner);
        for (final Cell cell : cells)
        {
            place(cell, (cell.part() == Part.BUTTON) ? Material.OAK_BUTTON : Material.OBSIDIAN);
        }
        final Cell last = cells.get(0);
        standing.remove(List.of(last.x(), last.y(), last.z()));
        GatePreviews.tick();
        verify(owner, never()).sendMessage(contains("is built!"));

        final Cell inTheWay = GateBlueprint.openingOf(standard,
            GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH)).get(5);
        place(inTheWay, Material.DIRT);
        place(last, Material.OBSIDIAN);
        GatePreviews.tick();
        verify(owner, never()).sendMessage(contains("is built!"));

        standing.remove(List.of(inTheWay.x(), inTheWay.y(), inTheWay.z()));
        GatePreviews.tick();
        GatePreviews.tick();

        verify(owner, times(1)).sendMessage(contains("Standard is built!"));
        assertTrue(spawned.stream().allMatch(display -> Mockito.mockingDetails(display).getInvocations().stream()
            .anyMatch(call -> "remove".equals(call.getMethod().getName()))), "and nothing is drawn over the gate");
    }

    /** A dial sign is not needed for the gate to be found, so the build is finished without one. */
    @Test
    void aSignDialGateIsFinishedWithoutItsSign() throws Exception
    {
        final Stargate3DShape signDial = new Stargate3DShape(Files.readAllLines(
            Paths.get("src/test/resources/shapes/legacy/StandardSignDial.shape")).toArray(new String[0]));
        final List<Cell> cells = GateBlueprint.of(signDial, GateBlueprint.inFrontOf(signDial, 0, 64, 0, BlockFace.NORTH));
        assertTrue(cells.stream().anyMatch(cell -> cell.part() == Part.DIAL_SIGN));
        GatePreviews.show(owner, signDial, null);
        for (final Cell cell : cells)
        {
            if (cell.part() != Part.DIAL_SIGN)
            {
                place(cell, (cell.part() == Part.BUTTON) ? Material.LEVER : Material.OBSIDIAN);
            }
        }

        GatePreviews.guide(owner);

        verify(owner).sendMessage(contains("StandardSignDial is built!"));
    }

    /** A finished preview says so in the builder's own client language (#26). */
    @Test
    void aFinishedBuildIsAnnouncedInThePlayersLanguage() throws Exception
    {
        when(owner.getLocale()).thenReturn("qq");
        final Stargate3DShape signDial = new Stargate3DShape(Files.readAllLines(
            Paths.get("src/test/resources/shapes/legacy/StandardSignDial.shape")).toArray(new String[0]));
        GatePreviews.show(owner, signDial, null);
        for (final Cell cell : GateBlueprint.of(signDial, GateBlueprint.inFrontOf(signDial, 0, 64, 0, BlockFace.NORTH)))
        {
            if (cell.part() != Part.DIAL_SIGN)
            {
                place(cell, (cell.part() == Part.BUTTON) ? Material.LEVER : Material.OBSIDIAN);
            }
        }

        GatePreviews.guide(owner);

        verify(owner).sendMessage(contains("QQ StandardSignDial built."));
    }

    /**
     * A block placed or broken inside a preview redraws it on the next tick, once however many change
     * in that tick; one outside it redraws nothing.
     */
    @Test
    void aChangedBlockRedrawsThePreviewItStandsInOnTheNextTick()
    {
        final Cell first = standardLookingNorth().get(0);
        GatePreviews.show(owner, standard, null);
        GatePreviews.guide(owner);
        dialDelays.clear();

        GatePreviews.blockChanged(world, first.x() + 50, first.y(), first.z());
        assertTrue(dialDelays.isEmpty(), "outside the preview");

        place(first, Material.OBSIDIAN);
        GatePreviews.blockChanged(world, first.x(), first.y(), first.z());
        GatePreviews.blockChanged(world, first.x(), first.y(), first.z());
        assertEquals(List.of(1L), dialDelays);
        verify(spawned.get(0), never()).remove();

        dialStep.run();

        verify(spawned.get(0)).remove();
        GatePreviews.blockChanged(world, first.x(), first.y(), first.z());
        assertEquals(List.of(1L, 1L), dialDelays, "and the next change is seen");
    }

    /** A redraw queued for a preview cleared before it runs draws nothing back. */
    @Test
    void aRedrawForAClearedPreviewDrawsNothing()
    {
        final Cell first = standardLookingNorth().get(0);
        GatePreviews.show(owner, standard, null);
        GatePreviews.blockChanged(world, first.x(), first.y(), first.z());
        GatePreviews.clearAll(owner);
        final int drawn = spawned.size();

        dialStep.run();

        assertEquals(drawn, spawned.size());
    }

    /** A real button on the preview's takes clicks: the preview's own box goes, guide or not. */
    @Test
    void aRealButtonOnThePreviewsTakesTheClicks()
    {
        final Cell button = standardLookingNorth().stream().filter(c -> c.part() == Part.BUTTON).findFirst()
            .orElseThrow();
        GatePreviews.show(owner, standard, null);
        assertEquals(1, buttons.size());

        place(button, Material.STONE_BUTTON);
        GatePreviews.blockChanged(world, button.x(), button.y(), button.z());
        dialStep.run();

        verify(buttons.get(0)).remove();
        assertEquals(1, buttons.size(), "and none put back");
    }

    /** -materials counts what the preview takes, what is left to place, and what is in its opening. */
    @Test
    void theMaterialsListCountsWhatIsLeft()
    {
        final List<Cell> cells = standardLookingNorth();
        GatePreviews.show(owner, standard, null);
        place(cells.get(0), Material.OBSIDIAN);
        place(cells.get(1), Material.OBSIDIAN);
        place(GateBlueprint.openingOf(standard, GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH)).get(3),
            Material.DIRT);

        final GatePreviews.Materials list = GatePreviews.materials(owner);

        assertEquals("Standard", list.shape());
        assertEquals(List.of(new BuildGuide.Need("obsidian", STANDARD_BLOCKS - 1, STANDARD_BLOCKS - 3),
            new BuildGuide.Need("button or lever", 1, 1)), list.needs());
        assertEquals(1, list.blocked());
        assertEquals(Material.OBSIDIAN, list.frame());

        standAt(0.5, 1.5, 0f);
        assertNull(GatePreviews.materials(owner), "looking away");
    }

    /** Right-clicking the preview's button dials it; a second click inside the same moment is the same click. */
    @Test
    void rightClickingThePreviewsButtonDialsItOnce()
    {
        GatePreviews.show(owner, standard, null);
        final Interaction button = buttons.get(0);

        assertTrue(GatePreviews.pressed(owner, button));
        assertNotNull(dialStep, "the click dialled it");
        final Runnable first = dialStep;

        now[0] += 100L;
        assertTrue(GatePreviews.pressed(owner, button));
        verify(dialTask, never()).cancel();

        now[0] += 1_000L;
        assertTrue(GatePreviews.pressed(owner, button));
        verify(dialTask).cancel();
        assertEquals(first, dialStep, "shut down, not dialled again");

        assertFalse(GatePreviews.pressed(owner, mock(Interaction.class)), "somebody else's entity is not a button");
    }

    /** -iris closes an iris of the iris material over the opening, and opens it again. */
    @Test
    void theIrisClosesOverTheOpeningAndOpensAgain()
    {
        GatePreviews.show(owner, standard, null);

        assertEquals(GatePreviews.Control.IRIS_CLOSED, GatePreviews.iris(owner));
        finishIrisSweep();
        final List<BlockDisplay> iris = new ArrayList<>(spawned.subList(STANDARD_BLOCKS, spawned.size()));
        assertEquals(STANDARD_OPENING, iris.size(), "every cell of the opening, once the sweep is out");
        iris.forEach(d -> verify(d).setBlock(data.get(Material.STONE)));

        assertEquals(GatePreviews.Control.IRIS_OPENED, GatePreviews.iris(owner));
        finishIrisSweep();
        iris.forEach(d -> verify(d).remove());
    }

    /** -material redresses the preview in a group, or changes one role; a non-block changes nothing. */
    @Test
    void materialsChangeByGroupOrByRole()
    {
        GatePreviews.show(owner, standard, null);
        final BlockDisplay frame = spawned.get(0);
        GatePreviews.blockData = material ->
        {
            if (material == Material.DIAMOND)
            {
                throw new IllegalArgumentException("not a block");
            }
            return data.computeIfAbsent(material, m -> mock(BlockData.class));
        };

        assertEquals(GatePreviews.Control.CHANGED, GatePreviews.material(owner,
            new MaterialGroup("Atlantis", Material.LAPIS_BLOCK, Material.WATER,
                Material.STONE, Material.SEA_LANTERN, Material.OAK_WALL_SIGN)));
        verify(frame).setBlock(data.get(Material.LAPIS_BLOCK));

        assertEquals(GatePreviews.Control.CHANGED,
            GatePreviews.material(owner, GateBlueprint.Role.FRAME, Material.GOLD_BLOCK));
        verify(frame).setBlock(data.get(Material.GOLD_BLOCK));

        assertEquals(GatePreviews.Control.NOT_A_BLOCK,
            GatePreviews.material(owner, GateBlueprint.Role.FRAME, Material.DIAMOND));
        assertEquals(Material.GOLD_BLOCK, GatePreviews.of(owner.getUniqueId()).get(0).palette().structure());
    }

    /** Changing the portal material of an open preview sends its owner the wormhole in the new one. */
    @Test
    void anOpenPreviewShowsANewPortalMaterialAtOnce()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }

        assertEquals(GatePreviews.Control.CHANGED,
            GatePreviews.material(owner, GateBlueprint.Role.PORTAL, Material.LAVA));

        verify(owner, times(STANDARD_OPENING)).sendBlockChange(any(Location.class), eq(data.get(Material.LAVA)));
    }

    /**
     * -layer shows the layers up to one: the next each time, all again after the last, or a number; a
     * number past the last changes nothing.
     */
    @Test
    void layersShowUpToOneAtATimeThenAll()
    {
        final List<Cell> cells = standardLookingNorth();
        final List<Integer> built = cells.stream().map(Cell::layer).distinct().sorted().toList();
        assertEquals(2, built.size(), "Standard: its ring, and its DHD in front");
        GatePreviews.show(owner, standard, null);
        final List<BlockDisplay> first = new ArrayList<>(spawned);

        assertEquals(new GatePreviews.Layers(1, 2, true), GatePreviews.layers(owner, GatePreviews.NEXT_LAYER));

        for (int i = 0; i < cells.size(); i++)
        {
            if (cells.get(i).layer() == built.get(0))
            {
                verify(first.get(i), never()).remove();
            }
            else
            {
                verify(first.get(i)).remove();
            }
        }
        assertTrue(cells.stream().anyMatch(cell -> cell.layer() != built.get(0)), "something was hidden");
        verify(buttons.get(0)).remove();

        assertEquals(new GatePreviews.Layers(2, 2, true), GatePreviews.layers(owner, GatePreviews.NEXT_LAYER));
        final int back = spawned.size();
        assertTrue(back > first.size(), "the second layer drawn again");

        assertEquals(new GatePreviews.Layers(2, 2, false), GatePreviews.layers(owner, 3));
        assertEquals(back, spawned.size());

        assertEquals(new GatePreviews.Layers(0, 2, true), GatePreviews.layers(owner, GatePreviews.NEXT_LAYER));
        assertEquals(new GatePreviews.Layers(1, 2, true), GatePreviews.layers(owner, 1));
        assertEquals(new GatePreviews.Layers(0, 2, true), GatePreviews.layers(owner, GatePreviews.ALL_LAYERS));

        standAt(0.5, 1.5, 0f);
        assertNull(GatePreviews.layers(owner, 1), "looking away");
    }

    /**
     * A preview stood on a button already placed lands where a gate detected from that button would:
     * the same cells as one stood in front of a player whose DHD it is.
     */
    @Test
    void aPreviewOnAPlacedButtonStandsWhereTheGateWouldBeFound()
    {
        final List<Cell> expected = GateBlueprint.of(standard, GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.WEST));
        final Cell buttonCell = expected.stream().filter(c -> c.part() == Part.BUTTON).findFirst().orElseThrow();
        final Block button = mock(Block.class);
        when(button.getWorld()).thenReturn(world);
        when(button.getX()).thenReturn(buttonCell.x() + 30);
        when(button.getY()).thenReturn(buttonCell.y());
        when(button.getZ()).thenReturn(buttonCell.z());

        assertEquals(GatePreviews.Shown.SHOWN, GatePreviews.showOn(owner, standard, null, button, BlockFace.EAST));

        for (int i = 0; i < expected.size(); i++)
        {
            final Cell cell = expected.get(i);
            assertEquals(new Location(world, cell.x() + 30, cell.y(), cell.z()), creation.places.get(i));
        }
    }

    /** -dhd hides the DHD and its button for a picture of the ring alone, and shows them again. */
    @Test
    void theDhdHidesForAPictureOfTheRingAndComesBack()
    {
        GatePreviews.show(owner, standard, null);
        final List<BlockDisplay> dhd = dhdDisplays();
        final List<BlockDisplay> ring = ringDisplaysOfWave(1);
        assertEquals(3, dhd.size(), "Standard's DHD: its block, the iris lever's block, and the button");

        assertEquals(GatePreviews.Control.DHD_HIDDEN, GatePreviews.toggleDhd(owner));
        dhd.forEach(d -> verify(d).remove());
        ring.forEach(d -> verify(d, never()).remove());
        verify(buttons.get(0)).remove();

        assertEquals(GatePreviews.Control.DHD_SHOWN, GatePreviews.toggleDhd(owner));
        assertEquals(STANDARD_BLOCKS + dhd.size(), spawned.size(), "the DHD's displays back");
        assertEquals(2, buttons.size(), "and its button's box");
    }

    /** Every control answers that nothing is looked at when the player looks away from their previews. */
    @Test
    void theControlsNeedAPreviewLookedAt()
    {
        GatePreviews.show(owner, standard, null);
        standAt(0.5, 1.5, 0f); // a step back, out of the preview, looking away

        assertEquals(GatePreviews.Control.NOT_LOOKING, GatePreviews.activate(owner));
        assertEquals(GatePreviews.Control.NOT_LOOKING, GatePreviews.iris(owner));
        assertEquals(GatePreviews.Control.NOT_LOOKING, GatePreviews.toggleDhd(owner));
        assertEquals(GatePreviews.Control.NOT_LOOKING,
            GatePreviews.material(owner, GateBlueprint.Role.FRAME, Material.GOLD_BLOCK));
        assertEquals(STANDARD_BLOCKS, spawned.size());
    }

    /** Clearing a preview part way through dialling stops the dial and takes the button's box too. */
    @Test
    void clearingADiallingPreviewStopsTheDial()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        dialStep.run();

        assertEquals(1, GatePreviews.clearAll(owner));

        verify(dialTask).cancel();
        verify(buttons.get(0)).remove();
    }

    /**
     * A Standard gate is shown the classic way, its chevrons drawn as frame, and -chevrons shows the
     * group's chevron blocks and hides them again. Lit, a plain chevron shows the light material, as
     * a gate built without chevron blocks does.
     */
    @Test
    void aStandardGateStartsWithPlainChevronsAndChevronsShowsThem()
    {
        final MaterialGroup lamps = new MaterialGroup(
            "Standard", Material.OBSIDIAN, Material.WATER, Material.STONE, Material.GLOWSTONE, Material.OAK_WALL_SIGN,
            Material.REDSTONE_LAMP);
        GatePreviews.show(owner, standard, lamps);
        final BlockDisplay chevron = ringDisplaysOfWave(1).get(0);
        verify(chevron).setBlock(data.get(Material.OBSIDIAN));
        verify(chevron, never()).setBlock(data.get(Material.REDSTONE_LAMP));

        assertEquals(GatePreviews.Control.CHEVRONS_SHOWN, GatePreviews.toggleChevrons(owner));
        verify(chevron).setBlock(data.get(Material.REDSTONE_LAMP));

        assertEquals(GatePreviews.Control.CHEVRONS_PLAIN, GatePreviews.toggleChevrons(owner));
        GatePreviews.activate(owner);
        dialStep.run();
        verify(chevron).setBlock(data.get(Material.GLOWSTONE));
    }

    /** Any other group shows its chevron blocks from the start: they are its look. */
    @Test
    void anotherGroupShowsItsChevronsFromTheStart()
    {
        final MaterialGroup atlantis = new MaterialGroup(
            "Atlantis", Material.OBSIDIAN, Material.WATER, Material.STONE, Material.GLOWSTONE, Material.OAK_WALL_SIGN,
            Material.REDSTONE_LAMP);
        GatePreviews.show(owner, standard, atlantis);

        verify(ringDisplaysOfWave(1).get(0)).setBlock(data.get(Material.REDSTONE_LAMP));
        assertEquals(Material.REDSTONE_LAMP, GatePreviews.of(owner.getUniqueId()).get(0).drawnPalette().chevron());
    }

    /** The limit counts a preview's opening too, since dialling or closing the iris fills it. */
    @Test
    void theBlockLimitCountsTheOpening()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_PREVIEW_MAX_BLOCKS, (STANDARD_BLOCKS + STANDARD_OPENING) - 1);

        assertEquals(GatePreviews.Shown.OVER_LIMIT, GatePreviews.show(owner, standard, null));
        assertTrue(spawned.isEmpty());
    }

    /**
     * A closing iris covers the wormhole rather than taking it back; clearing takes it back.
     *
     * <p>It used to take it back, from when the iris stood in the horizon's place instead of in
     * front of it. Reported from a server: the water was replaced with air a beat before the
     * first ring of the sweep arrived, so the wormhole read as having closed rather than been
     * covered -- and a sweep over empty air is a sweep over nothing.
     *
     * <p>Since the preview stacks its layers, "covered" means the wormhole moves a block behind
     * the ring for a viewer in front, exactly as a real gate's does -- not that it is taken
     * away. Through a glass iris it reads the same either way; what must never happen is the
     * opening going empty.
     */
    @Test
    void aClosingIrisCoversTheWormholeAndClearingTakesItBack()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }
        final int takenBackByTheWoosh = 21 + 13 + 5;

        GatePreviews.iris(owner);
        finishIrisSweep();
        assertTrue(wormholeSendsAlong(owner, -1) > 0,
            "the wormhole moved a block behind the ring rather than being taken away");

        GatePreviews.iris(owner);
        finishIrisSweep();
        assertTrue(wormholeSendsAlong(owner, 0) > 0, "and comes back to the ring when the iris opens");

        assertEquals(1, GatePreviews.clearAll(owner));
        verify(owner, atLeast(takenBackByTheWoosh + 21)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
    }

    /** The preview's opening cells, as the blueprint lays them out for the fixture's preview. */
    private List<Cell> openingCells()
    {
        return GateBlueprint.openingOf(standard, GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH));
    }

    /** The facing of the fixture's preview: the way its DHD's button faces, back at the owner. */
    private BlockFace previewFacing()
    {
        return GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH).facing();
    }

    /** Opens the fixture's preview, with its wormhole showing. */
    private void openThePreview()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }
    }

    /** A shared viewer standing the given number of blocks along the facing from the opening. */
    private Player viewerAlong(final String name, final int steps)
    {
        final Player viewer = onlineHere(name);
        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();
        final Location at = new Location(world, cell.x() + (steps * facing.getModX()) + 0.5,
            cell.y() + (steps * facing.getModY()), cell.z() + (steps * facing.getModZ()) + 0.5);
        when(viewer.getLocation()).thenReturn(at);
        when(viewer.getEyeLocation()).thenReturn(at);
        GatePreviews.share(owner, viewer);
        return viewer;
    }

    /**
     * The same, out to one side of the gate as well as along its facing.
     *
     * @param name
     *            the viewer's name
     * @param along
     *            blocks along the facing, negative for behind
     * @param aside
     *            blocks across it, along whichever horizontal axis the facing does not use
     * @return the viewer, already shared the preview
     */
    private Player viewerAside(final String name, final int along, final int aside)
    {
        final Player viewer = onlineHere(name);
        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();
        final Location at = new Location(world,
            cell.x() + (along * facing.getModX()) + (facing.getModX() == 0 ? aside : 0) + 0.5,
            cell.y() + (along * facing.getModY()),
            cell.z() + (along * facing.getModZ()) + (facing.getModZ() == 0 ? aside : 0) + 0.5);
        when(viewer.getLocation()).thenReturn(at);
        when(viewer.getEyeLocation()).thenReturn(at);
        GatePreviews.share(owner, viewer);
        return viewer;
    }

    /**
     * The display spawned at a cell, offset along the facing.
     *
     * @return the display, or null if nothing was spawned there
     */
    private BlockDisplay displayAt(final Cell cell, final int steps)
    {
        final BlockFace facing = previewFacing();
        final int x = cell.x() + (steps * facing.getModX());
        final int y = cell.y() + (steps * facing.getModY());
        final int z = cell.z() + (steps * facing.getModZ());
        for (int i = 0; i < creation.places.size(); i++)
        {
            final Location at = creation.places.get(i);
            if ((at.getBlockX() == x) && (at.getBlockY() == y) && (at.getBlockZ() == z)
                && (creation.created.get(i) instanceof BlockDisplay display))
            {
                return display;
            }
        }
        return null;
    }

    /**
     * How many of a viewer's hand-backs -- block changes to what really stands there, which in
     * this fixture is air -- landed on the cells a given number of steps along the facing.
     */
    private long handBacksAlong(final Player viewer, final int steps)
    {
        final BlockFace facing = previewFacing();
        final Set<List<Integer>> wanted = new HashSet<>();
        for (final Cell cell : openingCells())
        {
            wanted.add(List.of(cell.x() + (steps * facing.getModX()), cell.y() + (steps * facing.getModY()),
                cell.z() + (steps * facing.getModZ())));
        }
        final ArgumentCaptor<Location> where = ArgumentCaptor.forClass(Location.class);
        verify(viewer, atLeastOnce()).sendBlockChange(where.capture(), eq(data.get(Material.AIR)));
        return where.getAllValues().stream()
            .filter(at -> wanted.contains(List.of(at.getBlockX(), at.getBlockY(), at.getBlockZ()))).count();
    }

    /** Whether a display was ever spawned at a cell, offset along the facing. */
    private boolean spawnedAt(final Cell cell, final int steps)
    {
        final BlockFace facing = previewFacing();
        final int x = cell.x() + (steps * facing.getModX());
        final int y = cell.y() + (steps * facing.getModY());
        final int z = cell.z() + (steps * facing.getModZ());
        return creation.places.stream().anyMatch(
            at -> (at.getBlockX() == x) && (at.getBlockY() == y) && (at.getBlockZ() == z));
    }

    /**
     * How many of the wormhole's block changes to a viewer landed on the opening's own cells,
     * or on the cells a given number of steps along the facing from them.
     *
     * <p>Counted over the whole ring rather than one cell of it: a cell whose far side is not
     * free keeps the iris in the ring and shows no wormhole at all, which is the intended
     * fallback and not something an assertion about one cell should trip over.
     */
    private long wormholeSendsAlong(final Player viewer, final int steps)
    {
        final BlockFace facing = previewFacing();
        final Set<List<Integer>> wanted = new HashSet<>();
        for (final Cell cell : openingCells())
        {
            wanted.add(List.of(cell.x() + (steps * facing.getModX()), cell.y() + (steps * facing.getModY()),
                cell.z() + (steps * facing.getModZ())));
        }
        final ArgumentCaptor<Location> where = ArgumentCaptor.forClass(Location.class);
        verify(viewer, atLeastOnce()).sendBlockChange(where.capture(), eq(data.get(Material.WATER)));
        return where.getAllValues().stream()
            .filter(at -> wanted.contains(List.of(at.getBlockX(), at.getBlockY(), at.getBlockZ()))).count();
    }

    /**
     * The last thing a viewer was sent in a cell offset from the ring, which is what they are
     * still looking at.
     *
     * <p>A count, or an at-least-once, says only that the right block passed through at some
     * point. A sweep sends one picture and the settled draw after it sends another, so a test
     * that asks whether a block was ever sent is answered by the sweep and says nothing about
     * what is left standing when it ends.
     *
     * @param steps
     *            how far along the preview's facing, so -1 is a block behind the ring
     * @return the block data last sent there, or null if nothing was
     */
    private BlockData lastSentAlong(final Player viewer, final int steps)
    {
        final BlockFace facing = previewFacing();
        final Set<List<Integer>> wanted = new HashSet<>();
        for (final Cell cell : openingCells())
        {
            wanted.add(List.of(cell.x() + (steps * facing.getModX()), cell.y() + (steps * facing.getModY()),
                cell.z() + (steps * facing.getModZ())));
        }
        final ArgumentCaptor<Location> where = ArgumentCaptor.forClass(Location.class);
        final ArgumentCaptor<BlockData> what = ArgumentCaptor.forClass(BlockData.class);
        verify(viewer, atLeastOnce()).sendBlockChange(where.capture(), what.capture());
        BlockData last = null;
        for (int i = 0; i < where.getAllValues().size(); i++)
        {
            final Location at = where.getAllValues().get(i);
            if (wanted.contains(List.of(at.getBlockX(), at.getBlockY(), at.getBlockZ())))
            {
                last = what.getAllValues().get(i);
            }
        }
        return last;
    }

    /**
     * A viewer behind a shut iris sees the wormhole in the ring, with the iris beyond it.
     *
     * <p>The real gate has read this way since #424; the preview showed everyone the front's
     * picture, which from behind is the wormhole a block the wrong side of the iris. A preview
     * that rehearses the gate has to rehearse this too.
     */
    @Test
    void aViewerBehindSeesTheWormholeInTheRingAndTheIrisBeyondIt()
    {
        openThePreview();
        final Player behind = viewerAlong("Bea", -4);
        clearInvocations(behind);

        GatePreviews.iris(owner);
        finishIrisSweep();

        assertTrue(spawnedAt(openingCells().get(0), 1),
            "an iris display stands a block along the facing, which is what a viewer behind sees");
        assertTrue(wormholeSendsAlong(behind, 0) > 0, "and the wormhole is in the ring for them");
        assertEquals(0, wormholeSendsAlong(behind, -1),
            "not a block behind it, which from where they stand is in front of the iris");
    }

    /**
     * A viewer behind is shown the iris beyond the ring, and not the one in it.
     *
     * <p>Both sets stand while a preview is stacked, so which one a viewer sees is the whole of
     * what makes the two sides different. Shown both, somebody behind the gate would see two
     * irises; shown the ring's alone, they would see the front's picture.
     */
    @Test
    void aViewerBehindIsShownTheIrisBeyondTheRingAndNotTheOneInIt()
    {
        openThePreview();
        final Player behind = viewerAlong("Bea", -4);

        GatePreviews.iris(owner);
        finishIrisSweep();

        final Cell cell = openingCells().get(0);
        verify(behind, atLeastOnce()).showEntity(plugin, displayAt(cell, 1));
        verify(behind, atLeastOnce()).hideEntity(plugin, displayAt(cell, 0));
    }

    /**
     * The owner, in front, keeps the iris in the ring and the wormhole behind it.
     */
    @Test
    void aViewerInFrontKeepsTheIrisInTheRing()
    {
        openThePreview();
        clearInvocations(owner);

        GatePreviews.iris(owner);
        finishIrisSweep();

        assertTrue(wormholeSendsAlong(owner, -1) > 0, "the wormhole is a block behind the ring for them");
    }

    /**
     * Walking round a stacked preview restacks it for that viewer.
     *
     * <p>A preview redraws itself every hundred ticks, which cannot follow somebody walking
     * round one: without the move hook they would keep the other side's picture for up to five
     * seconds, or until something else redrew.
     */
    @Test
    void walkingRoundAStackedPreviewRestacksItForThatViewer()
    {
        openThePreview();
        final Player walker = viewerAlong("Wes", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        clearInvocations(walker);

        // Round to the front, where the wormhole belongs a block behind the ring instead.
        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();
        final Location front = new Location(world, cell.x() + (4 * facing.getModX()) + 0.5,
            cell.y() + (4 * facing.getModY()), cell.z() + (4 * facing.getModZ()) + 0.5);
        // Where the step ends, which is what the move event carries: a player is still reported
        // at the step they are leaving while it is being handled, so their own location would
        // say they are still behind the gate.
        GatePreviews.moved(walker, front);

        assertTrue(wormholeSendsAlong(walker, -1) > 0,
            "from the front the wormhole belongs a block behind the ring, and the step is what says so");
    }

    /**
     * Re-opening the iris takes back the wormhole a stacked preview drew off the ring.
     *
     * <p>Everything that hands a preview's blocks back works from the opening's own cells, and a
     * stacked wormhole is not in them: it is a block behind the ring for a viewer in front. The
     * sent set recorded the ring cell rather than the one actually written, so opening the iris
     * again left a water block hanging a block behind the gate until the chunk reloaded.
     */
    @Test
    void openingTheIrisAgainTakesBackTheWormholeDrawnOffTheRing()
    {
        openThePreview();
        GatePreviews.iris(owner);
        finishIrisSweep();
        clearInvocations(owner);

        GatePreviews.iris(owner);
        finishIrisSweep();

        assertTrue(handBacksAlong(owner, -1) > 0,
            "the cell the stacked wormhole was drawn in is handed back, not just the ring");
    }

    /**
     * Clearing a stacked preview takes back the wormhole it drew off the ring.
     */
    @Test
    void clearingAStackedPreviewTakesBackTheWormholeOffTheRing()
    {
        openThePreview();
        GatePreviews.iris(owner);
        finishIrisSweep();
        clearInvocations(owner);

        assertEquals(1, GatePreviews.clearAll(owner));

        assertTrue(handBacksAlong(owner, -1) > 0, "the block behind the ring goes back with the rest");
    }

    /**
     * Somebody shared a stacked preview gets their own side of it, not both irises.
     *
     * <p>Sharing shows a new viewer every display standing and catches them up on the blocks
     * sent, neither of which knows about sides: they were handed both iris sets -- one of them
     * a stray block right in front of them -- and the wormhole in the ring, which is the wrong
     * cell for anybody in front.
     */
    @Test
    void sharingAStackedPreviewGivesTheNewViewerTheirOwnSide()
    {
        openThePreview();
        GatePreviews.iris(owner);
        finishIrisSweep();

        // In front, where the owner is: the iris beyond the ring is not theirs to see.
        final Player late = onlineHere("Lee");
        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();
        final Location front = new Location(world, cell.x() + (4 * facing.getModX()) + 0.5,
            cell.y() + (4 * facing.getModY()), cell.z() + (4 * facing.getModZ()) + 0.5);
        when(late.getLocation()).thenReturn(front);
        when(late.getEyeLocation()).thenReturn(front);
        GatePreviews.share(owner, late);

        verify(late, atLeastOnce()).hideEntity(plugin, displayAt(cell, 1));
        assertTrue(wormholeSendsAlong(late, -1) > 0, "and their wormhole is behind the ring, where they stand to see it");
    }

    /**
     * Somebody who is not shown a preview is not drawn one by walking past it.
     *
     * <p>The restack ran for any player in the world. A passer-by was shown one of the two iris
     * sets -- entities hidden from everybody until somebody is told to see them -- and sent the
     * wormhole, and nothing would ever take either back: every teardown path reaches only the
     * people watching. Somebody else's unshared build site would appear as a floating iris.
     */
    @Test
    void walkingPastAPreviewNobodyHasSharedShowsItToNobody()
    {
        openThePreview();
        GatePreviews.iris(owner);
        finishIrisSweep();
        final Player passerBy = onlineHere("Pat");
        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();

        GatePreviews.moved(passerBy, new Location(world, cell.x() + (4 * facing.getModX()) + 0.5,
            cell.y() + (4 * facing.getModY()), cell.z() + (4 * facing.getModZ()) + 0.5));

        verify(passerBy, never()).sendBlockChange(any(Location.class), any(BlockData.class));
        verify(passerBy, never()).showEntity(eq(plugin), any(BlockDisplay.class));
    }

    /**
     * From round the side of a stacked preview, the iris keeps the ring.
     *
     * <p>A preview is a sheet of displays with nothing either side to hide a second one behind.
     * Seen from the side, the iris beyond the ring was a slab standing a block clear of the
     * gate with daylight around it, and the wormhole a block the other way was another -- the
     * two layers read as two slabs rather than one gate. The preview collapses to a single
     * layer from there, as the real gate does.
     *
     * @see com.wormhole_xtreme.wormhole.model.IrisLayeringTest
     */
    @Test
    void fromOffToTheSideOfAStackedPreviewTheWormholeKeepsTheRing()
    {
        openThePreview();
        final Player side = viewerAside("Sid", -1, 12);
        clearInvocations(side);

        GatePreviews.iris(owner);
        finishIrisSweep();

        final Cell cell = openingCells().get(0);
        // Neither iris is theirs: the one beyond the ring would stand clear of the gate, and
        // the one in the ring is where the wormhole goes for somebody behind it.
        verify(side, atLeastOnce()).hideEntity(plugin, displayAt(cell, 1));
        verify(side, atLeastOnce()).hideEntity(plugin, displayAt(cell, 0));
        assertTrue(wormholeSendsAlong(side, 0) > 0, "and the wormhole is in the ring for them");
    }

    /**
     * A stacked draw says in the log what it decided, once the log is asking for it.
     *
     * <p>A preview takes a different path from a built gate -- its iris is a display entity and
     * its wormhole a block change -- so the gate's own line never appears for one. Testing a
     * preview and reading the gate's log is how an evening went missing.
     */
    @Test
    void aStackedDrawSaysInTheLogWhereItPutTheLayers()
    {
        when(plugin.isLoggable(Level.FINE)).thenReturn(Boolean.TRUE);
        openThePreview();

        GatePreviews.iris(owner);
        finishIrisSweep();

        final ArgumentCaptor<String> said = ArgumentCaptor.forClass(String.class);
        verify(plugin, atLeastOnce()).prettyLog(eq(Level.FINE), said.capture());
        final String line = said.getAllValues().stream()
            .filter(s -> s.startsWith("Preview layers:")).findFirst().orElse(null);
        assertNotNull(line, "a stacked preview logs its own line: " + said.getAllValues());
        assertTrue(line.contains("Cells=" + openingCells().size()), line);
        assertTrue(line.contains("WithHorizon="), line);
        assertTrue(line.contains("FirstHorizon="), line);
    }

    /**
     * A see-through iris sweeping shut moves the wormhole behind as it covers, not at the end.
     *
     * <p>A preview's iris is a display entity standing in the same cell as the wormhole rather
     * than a block replacing it, so an opaque one hides the water and needs nothing. A
     * see-through one does not hide it -- the game declines to draw a liquid behind a
     * translucent block -- so the cell read as empty and the gate appeared to erase its own
     * wormhole a ring at a time, then produce it again when the sweep ended and the layers
     * were finally stacked.
     *
     * <p>Asserted with the sweep still running, which is the whole point: at the end it always
     * looked right.
     */
    @Test
    void aGlassIrisSweepMovesTheWormholeBehindAsItCovers()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        clearInvocations(front);

        GatePreviews.iris(owner);

        assertFalse(irisPending.isEmpty(),
            "the sweep is still running -- without this the assertion below holds at the end anyway");
        verify(front, atLeastOnce()).sendBlockChange(any(Location.class),
            argThat(d -> (d == data.get(Material.BLUE_ICE)) || (d == data.get(Material.PACKED_ICE))));
    }

    /**
     * And the wormhole it moves behind is laid in the preview's plane, like everything else.
     *
     * <p>The horizon is built down a third path again, beside the wormhole and the iris, so it
     * could have kept the game's default on its own. The two ices are only the carrier here --
     * neither really has an axis -- but they are what this fixture's horizon draws, and a palette
     * is free to name a portal material that does.
     */
    @Test
    void theWormholeMovedBehindAGlassIrisIsLaidInThePreviewsPlane()
    {
        final Orientable ice = mock(Orientable.class);
        when(ice.getAxes()).thenReturn(EnumSet.of(Axis.X, Axis.Z));
        data.put(Material.BLUE_ICE, ice);
        data.put(Material.PACKED_ICE, ice);
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        viewerAlong("Fran", 4);

        GatePreviews.iris(owner);

        verify(ice, atLeastOnce()).setAxis(Axis.X);
        verify(ice, never()).setAxis(Axis.Z);
    }

    /**
     * A see-through iris sweeping open gives the wormhole back a ring at a time, not all at once.
     *
     * <p>The mirror of the closing sweep, and it went wrong the same way. An opening iris is
     * unstacked from its very first ring, and unstacking handed every cell's far layer back
     * together -- so the ice vanished from the whole opening while most of it was still covered
     * by glass, and the gate opened onto nothing until each ring's water caught up.
     *
     * <p>Asserted mid-sweep, and against the count: some cells have their wormhole back and
     * some do not, which is the whole claim. All of them at once is the bug.
     */
    @Test
    void aGlassIrisSweepGivesTheWormholeBackARingAtATime()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        clearInvocations(front);

        GatePreviews.iris(owner);

        assertFalse(irisPending.isEmpty(),
            "the opening sweep is still running -- at the end everything is handed back anyway");
        final long given = handBacksAlong(front, -1);
        assertTrue(given > 0, "some of the far layer has come back already");
        assertTrue(given < openingCells().size(),
            "but not all of it: " + given + " of " + openingCells().size()
                + " handed back while most of the opening is still covered");
    }

    /**
     * An opaque iris sweeping shut leaves the wormhole in the ring, where its display covers it.
     *
     * <p>Nothing to move: the display stands in the cell the water is in and hides it, which is
     * what a preview has always done. Moving it would be work for a picture nobody can tell
     * apart, and the sweep runs on every cell of every ring. Nor is the ring sent again (#432):
     * the wormhole is already there.
     */
    @Test
    void anOpaqueIrisSweepLeavesTheWormholeInTheRing()
    {
        openThePreview();
        final Player front = viewerAlong("Fran", 4);
        assertEquals(openingCells().size(), lastSentPerCellAlong(front, 0).size(),
            "they were sent the wormhole in every ring cell when shared");
        clearInvocations(front);

        GatePreviews.iris(owner);

        assertFalse(irisPending.isEmpty(), "the sweep is still running");
        verify(front, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /**
     * A preview behind a see-through iris draws the wormhole as a look-alike, as a gate does.
     *
     * <p>This was exempted at first, on the grounds that a preview's iris is a display entity
     * and an entity takes no part in block face culling. True, and not the whole rule: a
     * translucent entity hides translucent water behind it just the same, and the preview went
     * on showing nothing long after the gate had been fixed. The decision is shared now, so
     * the two cannot drift apart again.
     *
     * <p>Asserted on what is left standing rather than on what went past. An at-least-once here
     * was answered by the ice the sweep sends on its way across, so the settled draw that follows
     * could have gone back to sending water -- invisible behind the glass -- and this still
     * passed.
     */
    @Test
    void aPreviewBehindAGlassIrisDrawsTheWormholeAsALookAlike()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        clearInvocations(front);

        GatePreviews.iris(owner);
        finishIrisSweep();

        final BlockData settled = lastSentAlong(front, -1);
        assertTrue((settled == data.get(Material.BLUE_ICE)) || (settled == data.get(Material.PACKED_ICE)),
            "the cell behind the ring is still showing a look-alike once the sweep has ended: " + settled);
    }

    /**
     * A cell with nothing beyond the ring keeps the wormhole in the ring, for a viewer behind.
     *
     * <p>Without room for two layers there is no stacking to do at that cell. What belongs in
     * the plane is drawn first and the other layer follows when there is somewhere for it, so
     * from behind that is the wormhole, with no iris over it.
     *
     * <p>This inverts what the test here used to assert -- that the iris kept the ring, so a
     * shut gate could never read as an open one. Walking along the back of a gate swapping the
     * wormhole out for bare iris and back again looked more broken than it looked safe, and
     * the barrier itself never moved: a preview has nothing to walk through at all, and a real
     * gate refuses on its state rather than its picture.
     */
    @Test
    void aCellWithNoRoomBeyondKeepsTheWormholeInTheRingFromBehind()
    {
        openThePreview();
        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();
        // Something built where that cell's iris would go for a viewer behind.
        standing.put(List.of(cell.x() + facing.getModX(), cell.y() + facing.getModY(),
            cell.z() + facing.getModZ()), Material.STONE);
        final Player behind = viewerAlong("Bea", -4);

        GatePreviews.iris(owner);
        finishIrisSweep();

        assertFalse(spawnedAt(cell, 1), "nothing to stand in beyond the ring at that cell");
        verify(behind, atLeastOnce()).hideEntity(plugin, displayAt(cell, 0));
        assertTrue(wormholeSendsAlong(behind, 0) > 0, "and the wormhole is in the ring for them");
    }

    /**
     * Stopping sharing a stacked preview takes back the wormhole drawn off the ring.
     *
     * <p>What is handed back on unsharing is the cells the preview sent, which are the opening's
     * own. A viewer drawn from the front had theirs a block behind the ring, so it stayed on
     * their screen after the preview was gone from it.
     */
    @Test
    void unsharingAStackedPreviewTakesBackTheWormholeOffTheRing()
    {
        openThePreview();
        final Player lee = viewerAlong("Lee", 4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        clearInvocations(lee);

        // Sharing again is how sharing is stopped.
        GatePreviews.share(owner, lee);

        assertTrue(handBacksAlong(lee, -1) > 0, "the cell their wormhole stood in goes back with the rest");
    }

    /**
     * Restyling a stacked preview dresses the iris beyond the ring too.
     *
     * <p>Both sets are the same iris, and only one of them was restyled: a viewer behind the
     * gate went on looking at the block the preview wore before.
     */
    @Test
    void restylingAStackedPreviewDressesTheIrisBeyondTheRing()
    {
        openThePreview();
        viewerAlong("Bea", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        final BlockDisplay beyond = displayAt(openingCells().get(0), 1);
        clearInvocations(beyond);

        assertEquals(GatePreviews.Control.CHANGED,
            GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.IRON_BLOCK));

        verify(beyond, atLeastOnce()).setBlock(data.get(Material.IRON_BLOCK));
    }

    /**
     * A preview is not stacked while its iris is sweeping across.
     *
     * <p>The sweep covers the wormhole ring by ring, so the wormhole has to stay in the ring for
     * it to be seen covering anything. Moving it behind the gate at the first ring empties the
     * opening for the length of the sweep, which is what the report above looked like.
     */
    @Test
    void aPreviewIsNotStackedUntilItsSweepHasCrossed()
    {
        openThePreview();
        viewerAlong("Sam", -4);

        GatePreviews.iris(owner);

        assertFalse(spawnedAt(openingCells().get(0), 1), "no iris beyond the ring while the sweep is crossing");

        finishIrisSweep();

        assertTrue(spawnedAt(openingCells().get(0), 1), "and it stands once the sweep is over");
    }

    /**
     * Dialling behind a closed iris sends no kawoosh.
     *
     * <p>Every woosh step lands on or past the iris, so a real gate draws none of them with it
     * shut (#404). The preview drew all three out and back through its own closed iris.
     *
     * <p>The wormhole is still sent -- opening behind a shut iris is not the same as not opening
     * -- but since the preview stacks its layers it goes a block behind the ring for the owner,
     * who is in front, and the ring is handed back. Counting the water sends is what says no
     * woosh wave was drawn: exactly the opening's worth, all of them in the same plane.
     */
    @Test
    void dialingBehindAClosedIrisSendsNoKawoosh()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.iris(owner);
        finishIrisSweep();
        clearInvocations(owner);

        GatePreviews.activate(owner);
        // Seven chevrons, then one woosh stage: behind a shut iris the woosh ends there and books
        // nothing after it.
        for (int step = 0; step < 7; step++)
        {
            dialStep.run();
        }
        final int booked = dialDelays.size();
        dialStep.run();

        verify(owner, times(21)).sendBlockChange(any(Location.class), eq(data.get(Material.WATER)));
        assertEquals(21, wormholeSendsAlong(owner, -1),
            "all of them a block behind the ring, where a shut iris puts the wormhole for somebody in front,"
                + " and not one of them a woosh wave");
        assertEquals(booked, dialDelays.size(), "and nothing more is booked after it");
    }

    /**
     * Closing the iris partway through the kawoosh takes back what of it is already out.
     *
     * <p>The steps still to come are skipped behind the closed iris, but the first had already
     * been sent, and it stood in front of the iris until the woosh drew back a second later. It
     * goes on the next woosh step now, as it does on a real gate: the two play one sequence.
     */
    @Test
    void closingTheIrisMidKawooshTakesBackWhatIsOut()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 8; step++)
        {
            dialStep.run();
        }
        verify(owner, times(21)).sendBlockChange(any(Location.class), eq(data.get(Material.WATER)));

        GatePreviews.iris(owner);
        dialStep.run();

        verify(owner, times(21)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
        verify(owner, times(21 + 21)).sendBlockChange(any(Location.class), eq(data.get(Material.WATER)));
    }

    /**
     * An iris closed while the chevrons are still locking hides the kawoosh that follows.
     *
     * <p>What decides is the iris at the moment the woosh would play, not when dialling began.
     */
    @Test
    void anIrisClosedDuringDiallingHidesTheKawoosh()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 3; step++)
        {
            dialStep.run();
        }
        GatePreviews.iris(owner);
        finishIrisSweep();
        for (int step = 3; step < 8; step++)
        {
            dialStep.run();
        }

        verify(owner, times(21)).sendBlockChange(any(Location.class), eq(data.get(Material.WATER)));
    }

    /**
     * An iris opened while the chevrons are still locking lets the kawoosh through.
     *
     * <p>The other way round from the test above: closed when dialling began, open by the time
     * the woosh plays, so the woosh is drawn.
     */
    @Test
    void anIrisOpenedDuringDiallingLetsTheKawooshThrough()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.iris(owner);
        finishIrisSweep();
        GatePreviews.activate(owner);
        for (int step = 0; step < 3; step++)
        {
            dialStep.run();
        }
        GatePreviews.iris(owner);
        finishIrisSweep();
        for (int step = 3; step < 13; step++)
        {
            dialStep.run();
        }

        verify(owner, atLeast((21 + 13 + 5) + 21)).sendBlockChange(any(Location.class), eq(data.get(Material.WATER)));
    }

    /**
     * The horizon is still being sent while the iris sweeps over it.
     *
     * <p>The assertion the one above cannot make by counting: that the water is there *during*
     * the sweep, which is the whole of what was reported. Taken at the moment the first ring
     * lands, before the sweep has finished and before anything else has had a chance to redraw:
     * the last block the owner was sent in every ring cell is still the wormhole.
     */
    @Test
    void theWormholeIsStillDrawnWhileTheIrisSweepsAcrossIt()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }

        GatePreviews.iris(owner);

        assertFalse(irisPending.isEmpty(), "the sweep is still running");
        final Map<List<Integer>, BlockData> inRing = lastSentPerCellAlong(owner, 0);
        assertEquals(openingCells().size(), inRing.size(), "every ring cell was sent the wormhole when it opened");
        assertTrue(inRing.values().stream().allMatch(d -> d == data.get(Material.WATER)),
            "and none of it was taken away as the iris began to cover it: " + inRing.values());
    }

    /** Obsidian frames are one a gate can be found by, as a server's Standard group makes them. */
    private static void obsidianFramesAreFindable()
    {
        MaterialGroupRegistry.load(Map.of("Standard", Map.of("structure", "OBSIDIAN")));
    }

    private final List<Object[]> detected = new ArrayList<>();

    private Stargate detectsAGate()
    {
        final Stargate gate = mock(Stargate.class);
        GatePreviews.detector = (button, facing, shape) ->
        {
            detected.add(new Object[] { button, facing, shape });
            return gate;
        };
        return gate;
    }

    /**
     * -place builds the frame and then the button, turned to face the builder and hung on the wall,
     * leaves the opening empty, and finds the gate from that button facing that way.
     */
    @Test
    void placingBuildsTheFrameThenTheButtonAndFindsTheGateFromIt()
    {
        obsidianFramesAreFindable();
        final Stargate gate = detectsAGate();
        final List<Cell> cells = standardLookingNorth();
        GatePreviews.show(owner, standard, null);

        final GatePreviews.Placed placed = GatePreviews.place(owner);

        assertEquals(GatePreviews.Outcome.PLACED, placed.outcome());
        assertEquals(cells.stream().map(c -> List.of(c.x(), c.y(), c.z())).toList(), written,
            "every block, frame first and the button last");
        for (final Cell cell : cells)
        {
            assertEquals((cell.part() == Part.BUTTON) ? Material.STONE_BUTTON : Material.OBSIDIAN,
                standing.get(List.of(cell.x(), cell.y(), cell.z())), cell.toString());
        }
        final Switch button = (Switch) data.get(Material.STONE_BUTTON);
        verify(button).setAttachedFace(FaceAttachable.AttachedFace.WALL);
        verify(button, Mockito.atLeastOnce()).setFacing(BlockFace.SOUTH);
        assertEquals(1, detected.size());
        final Block pressed = (Block) detected.get(0)[0];
        assertEquals(placed.button(), pressed);
        assertEquals(BlockFace.SOUTH, detected.get(0)[1]);
        assertEquals(standard, detected.get(0)[2]);
        assertEquals(gate, placed.gate());
        verify(pressed, Mockito.atLeastOnce()).setBlockData(data.get(Material.STONE_BUTTON), false);
    }

    /** A block already right is left standing, so a half-built gate is finished rather than rebuilt. */
    @Test
    void placingKeepsBlocksAlreadyRight()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        final List<Cell> cells = standardLookingNorth();
        place(cells.get(0), Material.OBSIDIAN);
        GatePreviews.show(owner, standard, null);

        assertEquals(GatePreviews.Outcome.PLACED, GatePreviews.place(owner).outcome());

        final List<Integer> kept = List.of(cells.get(0).x(), cells.get(0).y(), cells.get(0).z());
        assertFalse(written.contains(kept));
        assertEquals(cells.size() - 1, written.size());
    }

    private Stargate registeredGateBeside(final String name)
    {
        final Stargate near = new Stargate();
        near.setGateName(name);
        near.setGateWorld(world);
        near.getGatePortalBlocks().add(new Location(world, 0, 64, 0));
        StargateManager.registerStargate(near);
        return near;
    }

    /**
     * A preview too near another gate places nothing, even for a player allowed to repair gates:
     * the refusal comes before a block is written, not after, so no frame is left unregistered.
     */
    @Test
    void placingTooCloseToAnotherGateWritesNothing()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        GatePreviews.show(owner, standard, null);
        ConfigTestSupport.set(ConfigKeys.MIN_GATE_DISTANCE, 500);
        final Stargate near = registeredGateBeside("Nearby");
        try
        {
            final GatePreviews.Placed placed = GatePreviews.place(owner, true);

            assertEquals(GatePreviews.Outcome.TOO_CLOSE, placed.outcome());
            assertTrue(placed.inTheWay().get(0).contains("Nearby"), placed.inTheWay().toString());
            assertTrue(written.isEmpty(), "blocks were written before the refusal");
        }
        finally
        {
            StargateManager.removeStargate(near);
        }
    }

    /**
     * Placing at the owner's gate quota writes nothing (#633).
     *
     * <p>Checked afterwards, at the offer, it had already built the frame and the DHD, and left them standing as
     * a structure that was not a gate.
     */
    @Test
    void placingAtTheGateQuotaWritesNothing()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        GatePreviews.show(owner, standard, null);
        ConfigTestSupport.set(ConfigKeys.MAX_GATES_PER_PLAYER, 1);
        final Stargate mine = registeredGateBeside("Mine");
        mine.setGateOwner(owner.getUniqueId().toString());
        try
        {
            final GatePreviews.Placed placed = GatePreviews.place(owner, true);

            assertEquals(GatePreviews.Outcome.OVER_QUOTA, placed.outcome());
            assertTrue(placed.inTheWay().get(0).contains("limit"), placed.inTheWay().toString());
            assertTrue(written.isEmpty(), "blocks were written before the refusal");
        }
        finally
        {
            StargateManager.removeStargate(mine);
        }
    }

    /** A preview laid over a gate already standing is a repair, and a repair is of a gate already counted. */
    @Test
    void aPreviewOverAStandingGateIsNotRefusedForTheQuota()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        GatePreviews.show(owner, standard, null);
        ConfigTestSupport.set(ConfigKeys.MAX_GATES_PER_PLAYER, 1);
        final Stargate mine = registeredGateBeside("Under");
        mine.setGateOwner(owner.getUniqueId().toString());
        GatePreviews.gateAt = (w, x, y, z) -> mine;
        try
        {
            assertNotEquals(GatePreviews.Outcome.OVER_QUOTA, GatePreviews.place(owner, false).outcome());
        }
        finally
        {
            StargateManager.removeStargate(mine);
        }
    }

    /** A preview laid over a gate already standing is a repair or an obstruction, never "too close". */
    @Test
    void aPreviewOverAStandingGateIsNotRefusedAsTooClose()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        GatePreviews.show(owner, standard, null);
        ConfigTestSupport.set(ConfigKeys.MIN_GATE_DISTANCE, 500);
        final Stargate near = registeredGateBeside("Under");
        GatePreviews.gateAt = (w, x, y, z) -> near;
        try
        {
            assertNotEquals(GatePreviews.Outcome.TOO_CLOSE, GatePreviews.place(owner, false).outcome());
        }
        finally
        {
            StargateManager.removeStargate(near);
        }
    }

    /**
     * Building by coordinates places the gate as a preview's place does, with no player: nothing is
     * drawn.
     */
    @Test
    void placingAtAGridBuildsTheGateWithoutShowingOrKeepingAPreview()
    {
        obsidianFramesAreFindable();
        final Stargate gate = detectsAGate();
        final List<Cell> cells = standardLookingNorth();

        final GatePreviews.Placed placed = GatePreviews.placeAt(world, standard, null,
            GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH));

        assertEquals(GatePreviews.Outcome.PLACED, placed.outcome());
        assertEquals(gate, placed.gate());
        for (final Cell cell : cells)
        {
            assertEquals((cell.part() == Part.BUTTON) ? Material.STONE_BUTTON : Material.OBSIDIAN,
                standing.get(List.of(cell.x(), cell.y(), cell.z())), cell.toString());
        }
        assertTrue(spawned.isEmpty(), "nothing drawn");
    }

    /**
     * A button or lever already on the wall facing the builder stays; one facing away or on the floor is
     * replaced by the wall button a placed gate has.
     */
    @Test
    void placingKeepsOnlyASwitchHungTheWayAButtonWouldHang()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        final Cell buttonCell = standardLookingNorth().stream().filter(c -> c.part() == Part.BUTTON).findFirst()
            .orElseThrow();
        final List<Integer> at = List.of(buttonCell.x(), buttonCell.y(), buttonCell.z());
        final Switch hung = (Switch) buttonData();
        when(hung.getAttachedFace()).thenReturn(FaceAttachable.AttachedFace.WALL);
        when(hung.getFacing()).thenReturn(BlockFace.SOUTH);
        data.put(Material.OAK_BUTTON, hung);
        place(buttonCell, Material.OAK_BUTTON);
        GatePreviews.show(owner, standard, null);

        GatePreviews.place(owner);
        assertFalse(written.contains(at), "a wall button facing the builder stays");

        written.clear();
        when(hung.getFacing()).thenReturn(BlockFace.NORTH);
        GatePreviews.clearAll(owner);
        place(buttonCell, Material.OAK_BUTTON);
        GatePreviews.show(owner, standard, null);
        GatePreviews.place(owner);
        assertTrue(written.contains(at), "one facing away is replaced");

        written.clear();
        final Switch lever = (Switch) GatePreviews.blockData
            .apply(Material.LEVER);
        when(lever.getAttachedFace()).thenReturn(FaceAttachable.AttachedFace.WALL);
        when(lever.getFacing()).thenReturn(BlockFace.SOUTH);
        GatePreviews.clearAll(owner);
        place(buttonCell, Material.LEVER);
        GatePreviews.show(owner, standard, null);
        GatePreviews.place(owner);
        assertFalse(written.contains(at), "a lever on the wall facing the builder stays too");

        when(lever.getAttachedFace()).thenReturn(FaceAttachable.AttachedFace.FLOOR);
        GatePreviews.clearAll(owner);
        place(buttonCell, Material.LEVER);
        GatePreviews.show(owner, standard, null);
        GatePreviews.place(owner);
        assertTrue(written.contains(at), "one on the floor is replaced");
        assertEquals(Material.STONE_BUTTON, standing.get(at));
    }

    /** A sign-dial shape's sign is left for the builder to write the gate's name on. */
    @Test
    void placingLeavesTheDialSignToTheBuilder() throws Exception
    {
        obsidianFramesAreFindable();
        detectsAGate();
        final Stargate3DShape signDial = new Stargate3DShape(Files.readAllLines(
            Paths.get("src/test/resources/shapes/legacy/StandardSignDial.shape")).toArray(new String[0]));
        final Cell sign = GateBlueprint.of(signDial, GateBlueprint.inFrontOf(signDial, 0, 64, 0, BlockFace.NORTH))
            .stream().filter(c -> c.part() == Part.DIAL_SIGN).findFirst().orElseThrow();
        GatePreviews.show(owner, signDial, null);

        assertEquals(GatePreviews.Outcome.PLACED, GatePreviews.place(owner).outcome());

        assertFalse(written.isEmpty());
        assertFalse(written.contains(List.of(sign.x(), sign.y(), sign.z())));
    }

    /**
     * Anything in the way, a wrong block in the frame or anything in the opening, refuses the whole
     * gate before a block is placed, naming five and counting the rest.
     */
    @Test
    void anythingInTheWayRefusesItAllAndNamesWhat()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        final List<Cell> cells = standardLookingNorth();
        final List<Cell> opening = GateBlueprint.openingOf(standard, GateBlueprint.inFrontOf(standard, 0, 64, 0,
            BlockFace.NORTH));
        GatePreviews.show(owner, standard, null);
        place(cells.get(0), Material.STONE);
        for (int i = 0; i < 6; i++)
        {
            place(opening.get(i), Material.DIRT);
        }

        final GatePreviews.Placed placed = GatePreviews.place(owner);

        assertEquals(GatePreviews.Outcome.IN_THE_WAY, placed.outcome());
        assertEquals(6, placed.inTheWay().size());
        assertEquals("stone at " + cells.get(0).x() + " " + cells.get(0).y() + " " + cells.get(0).z(),
            placed.inTheWay().get(0));
        assertTrue(placed.inTheWay().get(1).startsWith("dirt at "));
        assertEquals("2 more", placed.inTheWay().get(5));
        assertTrue(written.isEmpty(), "nothing placed");
        assertTrue(detected.isEmpty());
    }

    /** A block a gate or ring already owns is in the way, even where it is air. */
    @Test
    void aBlockAGateOrRingOwnsIsInTheWay()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        final Cell owned = GateBlueprint.openingOf(standard, GateBlueprint.inFrontOf(standard, 0, 64, 0,
            BlockFace.NORTH)).get(2);
        GatePreviews.occupied = (w, x, y, z) -> (x == owned.x()) && (y == owned.y()) && (z == owned.z());
        GatePreviews.show(owner, standard, null);

        final GatePreviews.Placed placed = GatePreviews.place(owner);

        assertEquals(GatePreviews.Outcome.IN_THE_WAY, placed.outcome());
        assertEquals(List.of("a gate or ring at " + owned.x() + " " + owned.y() + " " + owned.z()), placed.inTheWay());
        assertTrue(written.isEmpty());
    }

    /**
     * Nothing is placed for a frame no group would find, a gate reaching into an unloaded chunk or past
     * the world border, or a preview nobody is looking at; a gate placed but not found says so.
     */
    @Test
    void placingIsRefusedBeforeAnythingIsWrittenWhenItCannotWork()
    {
        detectsAGate();
        obsidianFramesAreFindable();
        GatePreviews.show(owner, standard, null);
        GatePreviews.material(owner, GateBlueprint.Role.FRAME, Material.GOLD_BLOCK);
        assertEquals(GatePreviews.Outcome.NOT_FINDABLE, GatePreviews.place(owner).outcome());
        GatePreviews.material(owner, GateBlueprint.Role.FRAME, Material.OBSIDIAN);

        final WorldBorder border = world.getWorldBorder();
        when(border.isInside(any(Location.class))).thenReturn(false);
        assertEquals(GatePreviews.Outcome.OUTSIDE_BORDER, GatePreviews.place(owner).outcome());
        when(border.isInside(any(Location.class))).thenReturn(true);

        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        assertEquals(GatePreviews.Outcome.NOT_LOADED, GatePreviews.place(owner).outcome());
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);

        standAt(0.5, 1.5, 0f);
        assertEquals(GatePreviews.Outcome.NOT_LOOKING, GatePreviews.place(owner).outcome());
        assertTrue(written.isEmpty());
        assertTrue(detected.isEmpty());

        standAt(0.5, 0.5, 180f);
        GatePreviews.detector = (button, facing, shape) -> null;
        assertEquals(GatePreviews.Outcome.NOT_FOUND, GatePreviews.place(owner).outcome());
        assertFalse(written.isEmpty(), "placed, then not found");
    }

    /** A player online in the preview's world, besides its owner. */
    private Player onlineHere(final String name)
    {
        final Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn(name);
        when(player.getWorld()).thenReturn(world);
        // Online, as somebody standing in the world is: the move hook asks before it redraws.
        when(player.isOnline()).thenReturn(true);
        others.put(player.getUniqueId(), player);
        return player;
    }

    /**
     * Sharing shows every display to that player, but not the button, which only the owner presses;
     * sharing again hides them all.
     */
    @Test
    void sharingShowsThePreviewToThatPlayerAndSharingAgainHidesIt()
    {
        final Player alex = onlineHere("Alex");
        GatePreviews.show(owner, standard, null);

        assertEquals(GatePreviews.Shared.SHARED, GatePreviews.share(owner, alex));

        assertEquals(STANDARD_BLOCKS, spawned.size());
        spawned.forEach(display -> verify(alex).showEntity(plugin, display));
        verify(alex, never()).showEntity(plugin, buttons.get(0));
        assertEquals(new GatePreviews.Audience(false, List.of("Alex")), GatePreviews.audience(owner));

        assertEquals(GatePreviews.Shared.UNSHARED, GatePreviews.share(owner, alex));

        spawned.forEach(display -> verify(alex).hideEntity(plugin, display));
        assertEquals(new GatePreviews.Audience(false, List.of()), GatePreviews.audience(owner));
        assertEquals(GatePreviews.Shared.SELF, GatePreviews.share(owner, owner));
        standAt(0.5, 1.5, 0f);
        assertEquals(GatePreviews.Shared.NOT_LOOKING, GatePreviews.share(owner, alex));
        assertNull(GatePreviews.audience(owner));
    }

    /**
     * The preview's iris arrives a ring at a time, not all at once.
     *
     * <p>The whole reason the preview exists is to rehearse a gate before building it, and the
     * iris animation is one of the things worth rehearsing. It was instant here while a real
     * gate swept, so the preview was answering a question about a gate it did not match.
     */
    @Test
    void theIrisSweepsOntoThePreviewARingAtATime()
    {
        GatePreviews.show(owner, standard, null);

        GatePreviews.iris(owner);

        final int afterFirstRing = spawned.size() - STANDARD_BLOCKS;
        assertTrue(afterFirstRing > 0, "the first ring is drawn at once");
        assertTrue(afterFirstRing < STANDARD_OPENING,
            "but not the whole opening: " + afterFirstRing + " of " + STANDARD_OPENING);
        assertEquals(1, irisPending.size(), "and the rest is booked");

        finishIrisSweep();

        assertEquals(STANDARD_OPENING, spawned.size() - STANDARD_BLOCKS, "every cell by the end");
    }

    /**
     * Toggling the iris again mid-sweep calls the first sweep off.
     *
     * <p>Two sweeps running over one preview would add and remove the same cells in whatever
     * order their steps happened to fire, and whichever finished last would decide what the
     * preview showed -- which is not necessarily the state the iris is actually in. Somebody
     * flipping the iris back and forth to look at it is exactly the person who would find that.
     */
    @Test
    void togglingTheIrisAgainMidSweepCallsOffTheFirst()
    {
        GatePreviews.show(owner, standard, null);

        GatePreviews.iris(owner);
        assertEquals(1, irisPending.size(), "the closing sweep is part way through");

        // Straight back open, without letting the close finish.
        assertEquals(GatePreviews.Control.IRIS_OPENED, GatePreviews.iris(owner));

        assertEquals(1, irisPending.size(),
            "the closing sweep's step was dropped, not left waiting beside the opening one");
        finishIrisSweep();
        assertEquals(0, countStanding(), "and the opening sweep finished");
    }

    /** How many of the opening's displays are still standing rather than removed. */
    private long countStanding()
    {
        return spawned.subList(STANDARD_BLOCKS, spawned.size()).stream()
            .filter(display -> Mockito.mockingDetails(display).getInvocations().stream()
                .noneMatch(invocation -> "remove".equals(invocation.getMethod().getName())))
            .count();
    }

    /** A display drawn after sharing, here the closed iris, is shown to the viewer as well. */
    @Test
    void aDisplayDrawnLaterIsShownToViewersToo()
    {
        final Player alex = onlineHere("Alex");
        GatePreviews.show(owner, standard, null);
        GatePreviews.share(owner, alex);
        final int before = spawned.size();

        GatePreviews.iris(owner);
        finishIrisSweep();

        assertEquals(STANDARD_BLOCKS + STANDARD_OPENING, spawned.size());
        spawned.subList(before, spawned.size()).forEach(display -> verify(alex).showEntity(plugin, display));
    }

    /**
     * A viewer is sent the kawoosh and the wormhole as its owner is, is sent the open wormhole on
     * joining late, and has it taken back when the owner shuts it down or stops sharing.
     */
    @Test
    void viewersAreSentTheWormholeAndHaveItTakenBack()
    {
        final Player alex = onlineHere("Alex");
        final Player sam = onlineHere("Sam");
        GatePreviews.show(owner, standard, null);
        GatePreviews.share(owner, alex);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }
        verify(alex, times((21 + 13 + 5) + 21)).sendBlockChange(any(Location.class), eq(data.get(Material.WATER)));

        GatePreviews.share(owner, sam);
        verify(sam, times(21)).sendBlockChange(any(Location.class), eq(data.get(Material.WATER)));

        GatePreviews.share(owner, sam);
        verify(sam, times(21)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));

        GatePreviews.activate(owner);
        verify(alex, times((21 + 13 + 5) + 21)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
        verify(sam, times(21)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
    }

    /** Dials the held preview until its woosh is under way, with the wormhole not yet open. */
    private void dialIntoTheWoosh()
    {
        final GatePreview preview = thePreview();
        for (int step = 0; (step < 2000) && (preview.wooshStage() < 1) && !preview.open(); step++)
        {
            dialStep.run();
        }
        assertFalse(preview.open(), "the woosh is still going out");
    }

    /** The last block a viewer was sent in each cell, which is what they are still looking at. */
    private Map<List<Integer>, BlockData> lastSights(final Player viewer)
    {
        final Map<List<Integer>, BlockData> last = new HashMap<>();
        for (final Invocation i : mockingDetails(viewer).getInvocations())
        {
            if (i.getMethod().getName().equals("sendBlockChange"))
            {
                final Location at = i.getArgument(0);
                last.put(List.of(at.getBlockX(), at.getBlockY(), at.getBlockZ()), i.getArgument(1));
            }
        }
        return last;
    }

    /**
     * An owner who leaves mid-woosh takes the woosh back from the viewers, not only the opening.
     *
     * <p>The kawoosh stands in cells of its own, which the opening's do not cover. A viewer was
     * left looking at water in the air.
     */
    @Test
    void anOwnerLeavingMidWooshTakesTheWooshBackFromViewers()
    {
        final Player alex = onlineHere("Alex");
        GatePreviews.show(owner, standard, null);
        GatePreviews.share(owner, alex);
        GatePreviews.activate(owner);
        dialIntoTheWoosh();
        assertTrue(lastSights(alex).containsValue(data.get(Material.WATER)), "the woosh reached them");

        GatePreviews.forget(owner.getUniqueId());

        assertFalse(lastSights(alex).containsValue(data.get(Material.WATER)), "and none is left showing");
    }

    /**
     * Somebody shared a preview mid-woosh is caught up on the woosh, and has it taken back when
     * they are unshared.
     */
    @Test
    void aViewerSharedWithMidWooshIsSentItAndHasItTakenBackWhenUnshared()
    {
        final Player lee = onlineHere("Lee");
        GatePreviews.show(owner, standard, null);
        GatePreviews.activate(owner);
        dialIntoTheWoosh();

        GatePreviews.share(owner, lee);
        assertTrue(lastSights(lee).containsValue(data.get(Material.WATER)), "caught up on the woosh going out");

        GatePreviews.share(owner, lee);
        assertFalse(lastSights(lee).containsValue(data.get(Material.WATER)), "and none is left showing");
    }

    /** Somebody who went offline is not watching, though the preview is still shared with them. */
    @Test
    void aViewerWhoWentOfflineIsNotWatching()
    {
        final Player alex = onlineHere("Alex");
        GatePreviews.show(owner, standard, null);
        GatePreviews.share(owner, alex);
        assertEquals(List.of(owner, alex), PreviewAudience.watching(owner, thePreview()), "watching while here");

        others.remove(alex.getUniqueId());

        assertEquals(List.of(owner), PreviewAudience.watching(owner, thePreview()));
    }

    /** An owner who is in another world is not watching a preview that stands in this one. */
    @Test
    void anOwnerInAnotherWorldIsNotWatching()
    {
        GatePreviews.show(owner, standard, null);
        assertEquals(List.of(owner), PreviewAudience.watching(owner, thePreview()), "watching from the same world");

        final World elsewhere = mock(World.class);
        when(owner.getWorld()).thenReturn(elsewhere);

        assertEquals(List.of(), PreviewAudience.watching(owner, thePreview()));
    }

    /** Sharing with somebody who is offline shows them nothing, and is not an error. */
    @Test
    void sharingWithSomebodyWhoIsOfflineShowsThemNothing()
    {
        final Player alex = onlineHere("Alex");
        others.remove(alex.getUniqueId());
        GatePreviews.show(owner, standard, null);

        assertEquals(GatePreviews.Shared.SHARED, GatePreviews.share(owner, alex));

        verify(alex, never()).showEntity(any(), any());
        assertEquals(Set.of(), thePreview().shownTo(), "they are not among those shown it");
        assertEquals(new GatePreviews.Audience(false, List.of("Alex")), GatePreviews.audience(owner),
            "though it is still shared with them, for when they are back");
    }

    /** Unsharing somebody who went offline takes them off the list without touching them. */
    @Test
    void unsharingSomebodyWhoWentOfflineDropsThemFromThoseShownIt()
    {
        final Player alex = onlineHere("Alex");
        GatePreviews.show(owner, standard, null);
        GatePreviews.share(owner, alex);
        assertEquals(Set.of(alex.getUniqueId()), thePreview().shownTo());
        others.remove(alex.getUniqueId());

        assertEquals(GatePreviews.Shared.UNSHARED, GatePreviews.share(owner, alex));

        assertEquals(Set.of(), thePreview().shownTo());
    }

    /**
     * Unsharing a stacked preview forgets which side the viewer was on. A viewer shared with again
     * later is dealt a side afresh, and not one from before.
     */
    @Test
    void unsharingAStackedPreviewForgetsWhichSideTheViewerWasOn()
    {
        openThePreview();
        GatePreviews.iris(owner);
        finishIrisSweep();
        final Player lee = viewerAlong("Lee", 4);
        assertTrue(thePreview().sides().containsKey(lee.getUniqueId()), "dealt a side while shared");

        GatePreviews.share(owner, lee);

        assertFalse(thePreview().sides().containsKey(lee.getUniqueId()));
    }

    /**
     * Somebody in front of a stacked preview is sent the wormhole where they see it and nowhere
     * else: the ring cells are the wrong ones for them.
     */
    @Test
    void aViewerSharedWithInFrontOfAStackedPreviewIsSentNothingInTheRing()
    {
        openThePreview();
        GatePreviews.iris(owner);
        finishIrisSweep();

        final Player lee = viewerAlong("Lee", 4);

        assertTrue(wormholeSendsAlong(lee, -1) > 0, "the wormhole is behind the ring for them");
        assertEquals(0, wormholeSendsAlong(lee, 0), "and none is in the ring");
    }

    /** A preview that is not mid-sweep leaves no sweep bookkeeping for a viewer shared with it. */
    @Test
    void aViewerSharedWithAnIdlePreviewHasNoSweepBookkeeping()
    {
        final Player alex = onlineHere("Alex");
        GatePreviews.show(owner, standard, null);

        GatePreviews.share(owner, alex);

        assertFalse(thePreview().sweepDrawn().containsKey(alex.getUniqueId()));
    }

    /** Opens the fixture's preview with a shared viewer who has been sent the wormhole. */
    private Player openForAViewer()
    {
        openThePreview();
        final Player alex = onlineHere("Alex");
        GatePreviews.share(owner, alex);
        assertTrue(lastSights(alex).containsValue(data.get(Material.WATER)), "the wormhole reached them");
        return alex;
    }

    /** Removing the preview an owner is looking at takes its wormhole back from the viewers. */
    @Test
    void removingTheLookedAtPreviewTakesTheWormholeBackFromViewers()
    {
        final Player alex = openForAViewer();

        assertTrue(GatePreviews.clearLookedAt(owner));

        assertFalse(lastSights(alex).containsValue(data.get(Material.WATER)), "none is left showing");
    }

    /** A preview that times out takes its wormhole back from the viewers as it goes. */
    @Test
    void aPreviewThatTimesOutTakesTheWormholeBackFromViewers()
    {
        final Player alex = openForAViewer();

        now[0] += 60 * 60_000L;
        GatePreviews.tick();

        assertEquals(0, GatePreviews.countOf(owner.getUniqueId()), "it timed out");
        assertFalse(lastSights(alex).containsValue(data.get(Material.WATER)), "none is left showing");
    }

    /** Disabling the plugin takes every wormhole back from the viewers. */
    @Test
    void restoringAllPreviewsTakesTheWormholeBackFromViewers()
    {
        final Player alex = openForAViewer();

        GatePreviews.restoreAll();

        assertFalse(lastSights(alex).containsValue(data.get(Material.WATER)), "none is left showing");
    }

    /**
     * Shared with everyone, a preview is shown to whoever is in its world, including anyone arriving
     * later, and stops being counted for anyone who leaves; sharing again hides it from them.
     */
    @Test
    void sharedWithEveryoneItReachesWhoeverIsInTheWorld()
    {
        final Player alex = onlineHere("Alex");
        final Player sam = onlineHere("Sam");
        when(world.getPlayers()).thenReturn(List.of(owner, alex));
        GatePreviews.show(owner, standard, null);

        assertEquals(GatePreviews.Shared.SHARED_ALL, GatePreviews.shareAll(owner));
        spawned.forEach(display -> verify(alex).showEntity(plugin, display));
        verify(sam, never()).showEntity(any(), any());
        assertEquals(new GatePreviews.Audience(true, List.of()), GatePreviews.audience(owner));

        when(world.getPlayers()).thenReturn(List.of(owner, alex, sam));
        GatePreviews.tick();
        spawned.forEach(display -> verify(sam).showEntity(plugin, display));

        final World elsewhere = mock(World.class);
        when(sam.getWorld()).thenReturn(elsewhere);
        when(world.getPlayers()).thenReturn(List.of(owner, alex));
        GatePreviews.tick();
        when(sam.getWorld()).thenReturn(world);
        when(world.getPlayers()).thenReturn(List.of(owner, alex, sam));
        GatePreviews.tick();
        spawned.forEach(display -> verify(sam, times(2)).showEntity(plugin, display));

        assertEquals(GatePreviews.Shared.UNSHARED_ALL, GatePreviews.shareAll(owner));
        spawned.forEach(display -> verify(alex).hideEntity(plugin, display));
        spawned.forEach(display -> verify(sam).hideEntity(plugin, display));
        verify(owner, never()).hideEntity(any(), any());
        spawned.forEach(display -> verify(owner, times(1)).showEntity(plugin, display));
    }

    /** A player shared with while in another world is shown the preview once they arrive in its world. */
    @Test
    void aViewerInAnotherWorldIsShownItOnArriving()
    {
        final Player alex = onlineHere("Alex");
        final World elsewhere = mock(World.class);
        when(alex.getWorld()).thenReturn(elsewhere);
        GatePreviews.show(owner, standard, null);

        GatePreviews.share(owner, alex);
        verify(alex, never()).showEntity(any(), any());

        when(alex.getWorld()).thenReturn(world);
        GatePreviews.tick();

        spawned.forEach(display -> verify(alex).showEntity(plugin, display));
    }

    /** A viewer who relogs has forgotten what they were shown, so the next tick shows it again. */
    @Test
    void aViewerWhoRelogsIsShownItAgain()
    {
        final Player alex = onlineHere("Alex");
        GatePreviews.show(owner, standard, null);
        GatePreviews.share(owner, alex);

        GatePreviews.forget(alex.getUniqueId());
        GatePreviews.tick();

        spawned.forEach(display -> verify(alex, times(2)).showEntity(plugin, display));
    }

    /** An owner who leaves takes their open wormhole back from viewers as well. */
    @Test
    void anOwnerLeavingTakesTheWormholeBackFromViewers()
    {
        final Player alex = onlineHere("Alex");
        GatePreviews.show(owner, standard, null);
        GatePreviews.share(owner, alex);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }

        GatePreviews.forget(owner.getUniqueId());

        verify(alex, times((21 + 13 + 5) + 21)).sendBlockChange(any(Location.class), eq(data.get(Material.AIR)));
    }

    /**
     * With the ring turning (#357), a light travels round the frame before each chevron: it starts
     * half the ring from the chevron, lands on it at the end of the turn, and the chevron then locks,
     * the turn taking the chevron's own interval.
     */
    @Test
    void theRingsLightTravelsToTheChevronBeforeItLocks()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, "PEGASUS");
        final List<Cell> cells = standardLookingNorth();
        final DialSpin spin = DialSpin.of(cells,
            GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH));
        final Cell start = spin.path(1).get(0);
        GatePreviews.show(owner, standard, null);
        final BlockDisplay startDisplay = spawned.get(cells.indexOf(start));
        GatePreviews.activate(owner);

        dialStep.run();

        verify(startDisplay).setBlock(data.get(Material.GLOWSTONE));
        ringDisplaysOfWave(1).forEach(d -> verify(d, never()).setBlock(data.get(Material.GLOWSTONE)));

        final int ticks = standard.getShapeLightTicks();
        for (int step = 1; step < ticks - 1; step++)
        {
            dialStep.run();
        }
        // Each check sees only its own tick: the light's last, then the lock.
        final List<BlockDisplay> chevron = ringDisplaysOfWave(1);
        chevron.forEach(Mockito::clearInvocations);
        dialStep.run();
        assertTrue(chevron.stream().anyMatch(d -> mockingDetails(d).getInvocations()
            .stream().anyMatch(i -> i.getMethod().getName().equals("setBlock")
                && data.get(Material.GLOWSTONE).equals(i.getArgument(0)))), "the light's last tick lands on chevron 1");

        chevron.forEach(Mockito::clearInvocations);
        dialStep.run();

        chevron.forEach(d -> verify(d).setBlock(data.get(Material.GLOWSTONE)));
        assertTrue(dialDelays.subList(1, ticks + 1).stream().allMatch(d -> d == 1L), "the light moves a cell a tick");
    }

    /**
     * The TOP turn rests on the top as a chevron locks: the top is still lit once the lock
     * is drawn, and the next chevron locks the rest later, as a real gate's does.
     */
    @Test
    void theTopTurnRestsOnTheTopAfterALock()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, "TOP");
        final List<Cell> cells = standardLookingNorth();
        final DialSpin spin = DialSpin.of(cells,
            GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH));
        final List<Cell> path = spin.path(DialSpinPattern.TOP, 1);
        GatePreviews.show(owner, standard, null);
        final BlockDisplay top = spawned.get(cells.indexOf(path.get(path.size() - 1)));
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        GatePreviews.activate(owner);
        final int ticks = standard.getShapeLightTicks();
        for (int step = 0; step < ticks; step++)
        {
            dialStep.run();
        }
        Mockito.clearInvocations(top);

        dialStep.run();

        assertEquals(1, preview.litWaves(), "the first chevron locked");
        final List<BlockData> shown = mockingDetails(top).getInvocations().stream()
            .filter(i -> i.getMethod().getName().equals("setBlock")).map(i -> i.<BlockData>getArgument(0)).toList();
        assertEquals(data.get(Material.GLOWSTONE), shown.get(shown.size() - 1), "the top still lit as it locks");
        for (int step = 0; step < (DialSpin.TOP_HOLD_TICKS + ticks); step++)
        {
            dialStep.run();
            assertEquals(1, preview.litWaves(), "resting, then turning, at step " + step);
        }
        dialStep.run();
        assertEquals(2, preview.litWaves());
    }

    /**
     * Under UNIVERSE a locked chevron rides round with the ring rather than also lighting in its own
     * place, as a real gate's does; lit in both, half the gate stood lit.
     */
    @Test
    void aUniverseChevronDoesNotLightInPlace()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, "UNIVERSE");
        GatePreviews.show(owner, standard, null);
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        GatePreviews.activate(owner);
        final List<BlockDisplay> chevron = ringDisplaysOfWave(1);
        // UNIVERSE's turn outlasts the chevron's interval, so step to the lock itself, not by the interval.
        for (int step = 0; (step < 200) && (preview.litWaves() < 1); step++)
        {
            dialStep.run();
        }
        assertEquals(1, preview.litWaves(), "chevron 1 locked");

        for (final BlockDisplay d : chevron)
        {
            final List<BlockData> shown = mockingDetails(d).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("setBlock")).map(i -> i.<BlockData>getArgument(0)).toList();
            assertFalse(shown.isEmpty(), "chevron 1 was redrawn as it locked");
            assertNotEquals(data.get(Material.GLOWSTONE), shown.get(shown.size() - 1), "and not as lit");
        }
    }

    /**
     * Under UNIVERSE only the ring's front layer rides, so the last lock lights every chevron in
     * place: a Grand preview's back layer, which never rides, is lit once the dial is done.
     */
    @Test
    void aUniversePreviewLightsEveryLayerAtTheLastLock() throws Exception
    {
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, "UNIVERSE");
        final Stargate3DShape grand = new Stargate3DShape(Files.readAllLines(
            Paths.get("src/test/resources/shapes/legacy/Grand.shape")).toArray(new String[0]));
        final List<Cell> cells = GateBlueprint.of(grand, GateBlueprint.inFrontOf(grand, 0, 64, 0, BlockFace.NORTH));
        GatePreviews.show(owner, grand, null);
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        assertNotNull(preview.spin(), "a Grand preview turns");
        GatePreviews.activate(owner);
        for (int step = 0; (step < 2000) && (preview.litWaves() < preview.lastWave()); step++)
        {
            dialStep.run();
        }
        assertEquals(preview.lastWave(), preview.litWaves(), "the dial finished");

        final List<Cell> behind = cells.stream()
            .filter(c -> (c.wave() > 0) && (c.wave() <= preview.lastWave()) && !preview.spin().ring().contains(c)).toList();
        assertFalse(behind.isEmpty(), "Grand's chevrons have a layer behind the ring");
        for (final Cell cell : behind)
        {
            final List<BlockData> shown = mockingDetails(spawned.get(cells.indexOf(cell))).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("setBlock")).map(i -> i.<BlockData>getArgument(0)).toList();
            assertEquals(data.get(Material.GLOWSTONE), shown.isEmpty() ? null : shown.get(shown.size() - 1),
                "chevron " + cell.wave() + " lit behind the ring");
        }
    }

    /**
     * Shutting a preview down at any point in its woosh, out or back, takes every woosh block back:
     * the owner's last sight of each block the preview sent is the real one. Found in-game on the
     * big gates, whose woosh is long enough to catch.
     */
    @Test
    void shuttingAPreviewMidWooshTakesTheWooshBack() throws Exception
    {
        final Stargate3DShape massive = new Stargate3DShape(Files.readAllLines(
            Paths.get("src/test/resources/shapes/legacy/Massive.shape")).toArray(new String[0]));
        GatePreviews.show(owner, massive, null);
        final int stages = 2 * GatePreviews.of(owner.getUniqueId()).get(0).lastWoosh();
        assertTrue(stages > 6, "Massive has a long woosh");
        for (int stop = 1; stop <= stages; stop++)
        {
            final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
            GatePreviews.activate(owner);
            for (int step = 0; (step < 2000) && (preview.wooshStage() < stop) && !preview.open(); step++)
            {
                dialStep.run();
            }
            GatePreviews.activate(owner);

            final Map<List<Integer>, Object> last = new HashMap<>();
            for (final Invocation i : mockingDetails(owner).getInvocations())
            {
                if (i.getMethod().getName().equals("sendBlockChange"))
                {
                    final Location at = i.getArgument(0);
                    last.put(List.of(at.getBlockX(), at.getBlockY(), at.getBlockZ()), i.getArgument(1));
                }
            }
            assertFalse(last.isEmpty(), "the woosh was sent");
            final List<List<Integer>> left = last.entrySet().stream()
                .filter(e -> !data.get(Material.AIR).equals(e.getValue())).map(Map.Entry::getKey).toList();
            assertEquals(List.of(), left, "woosh blocks still showing after a shut down at stage " + stop);
        }
    }

    /** Stands a Standard frame north of the owner with one frame block missing, belonging to the gate given. */
    private Cell standAGateShortOfOneBlock(final Stargate gate)
    {
        final List<Cell> cells = standardLookingNorth();
        final Cell hole = cells.get(0);
        for (final Cell cell : cells)
        {
            if ((cell != hole) && (cell.part() != Part.BUTTON) && (cell.part() != Part.DIAL_SIGN))
            {
                place(cell, Material.OBSIDIAN);
            }
        }
        GatePreviews.occupied = (w, x, y, z) -> standing.containsKey(List.of(x, y, z));
        GatePreviews.gateAt = (w, x, y, z) -> standing.containsKey(List.of(x, y, z)) ? gate : null;
        return hole;
    }

    /**
     * A preview over one gate already there fills only what that gate is missing, and hands that gate
     * back to be regenerated, rather than finding a second gate in the same blocks.
     *
     * <p>Lithium, a {@code Massive} gate brought in by the importer, stood a frame block short, and a
     * preview could not be placed over it: every other block it needed was the gate's.
     */
    @Test
    void placingOverOneGateFillsWhatItIsMissingAndHandsThatGateBack()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        final Stargate existing = mock(Stargate.class);
        final Cell hole = standAGateShortOfOneBlock(existing);
        final Cell button = standardLookingNorth().stream().filter(c -> c.part() == Part.BUTTON).findFirst().orElseThrow();
        GatePreviews.show(owner, standard, null);

        final GatePreviews.Placed placed = GatePreviews.place(owner, true);

        assertEquals(GatePreviews.Outcome.REPAIRED, placed.outcome());
        assertSame(existing, placed.gate());
        assertEquals(List.of(List.of(hole.x(), hole.y(), hole.z()), List.of(button.x(), button.y(), button.z())),
            written, "the missing frame block, then the button");
        assertEquals(Material.OBSIDIAN, standing.get(List.of(hole.x(), hole.y(), hole.z())));
        assertTrue(detected.isEmpty(), "no second gate is looked for");
    }

    /** Without leave to change a gate that is there, its blocks are in the way as before. */
    @Test
    void placingOverAGateWithoutLeaveIsRefused()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        standAGateShortOfOneBlock(mock(Stargate.class));
        GatePreviews.show(owner, standard, null);

        final GatePreviews.Placed placed = GatePreviews.place(owner, false);

        assertEquals(GatePreviews.Outcome.IN_THE_WAY, placed.outcome());
        assertTrue(placed.inTheWay().get(0).startsWith("a gate or ring at "), placed.inTheWay().toString());
        assertTrue(written.isEmpty());
    }

    /** Over two gates, or a gate and a ring, nothing is placed: there is no one gate to fill in. */
    @Test
    void placingOverTwoGatesOrAGateAndARingIsRefused()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        final Stargate one = mock(Stargate.class);
        final Stargate two = mock(Stargate.class);
        final Cell hole = standAGateShortOfOneBlock(one);
        final Cell other = standardLookingNorth().get(1);
        GatePreviews.gateAt = (w, x, y, z) -> standing.containsKey(List.of(x, y, z))
            ? ((x == other.x()) && (y == other.y()) && (z == other.z())) ? two : one : null;
        GatePreviews.show(owner, standard, null);

        assertEquals(GatePreviews.Outcome.IN_THE_WAY, GatePreviews.place(owner, true).outcome());

        GatePreviews.gateAt = (w, x, y, z) -> standing.containsKey(List.of(x, y, z))
            ? ((x == other.x()) && (y == other.y()) && (z == other.z())) ? null : one : null;
        assertEquals(GatePreviews.Outcome.IN_THE_WAY, GatePreviews.place(owner, true).outcome(),
            "a block owned but by no gate is a ring's");
        assertTrue(written.isEmpty());
        assertEquals(null, standing.get(List.of(hole.x(), hole.y(), hole.z())));
    }

    /** A wrong block in a gate it stands over is still in the way: filling in never replaces anything. */
    @Test
    void placingOverAGateLeavesAWrongBlockInTheWay()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        final Cell hole = standAGateShortOfOneBlock(mock(Stargate.class));
        final Cell stone = standardLookingNorth().get(1);
        place(stone, Material.STONE);
        GatePreviews.show(owner, standard, null);

        final GatePreviews.Placed placed = GatePreviews.place(owner, true);

        assertEquals(GatePreviews.Outcome.IN_THE_WAY, placed.outcome());
        assertEquals(List.of("stone at " + stone.x() + " " + stone.y() + " " + stone.z()), placed.inTheWay());
        assertTrue(written.isEmpty());
        assertEquals(null, standing.get(List.of(hole.x(), hole.y(), hole.z())));
    }

    /** Loads a group framed in obsidian whose gates turn PEGASUS (half the ring), while the server turns none. */
    private MaterialGroup turningGroup()
    {
        MaterialGroupRegistry.load(Map.of("Turning",
            Map.of("structure", "OBSIDIAN", "light", "GLOWSTONE", "dial-spin", "pegasus")));
        return MaterialGroupRegistry.getGroup("Turning");
    }

    /**
     * A preview dials with its material group's ring pattern (#366), as a gate of that group
     * would: here the server turns no ring, and a group set to pegasus turns one anyway.
     */
    @Test
    void aPreviewTurnsItsGroupsPatternWhereTheServerTurnsNone()
    {
        final List<Cell> cells = standardLookingNorth();
        final Cell start = DialSpin.of(cells,
            GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH)).path(1).get(0);
        GatePreviews.show(owner, standard, turningGroup());
        final BlockDisplay startDisplay = spawned.get(cells.indexOf(start));
        GatePreviews.activate(owner);

        dialStep.run();

        verify(startDisplay).setBlock(data.get(Material.GLOWSTONE));
        ringDisplaysOfWave(1).forEach(d -> verify(d, never()).setBlock(data.get(Material.GLOWSTONE)));
    }

    /**
     * A preview whose frame is recoloured out of its group dials as the gate built from it would be
     * detected, by its frame: no longer that group's pattern, so here no turn, and chevron 1 locks
     * at once. It kept the group it was shown with. Found by a Sonnet review.
     */
    @Test
    void aPreviewRecolouredOutOfItsGroupStopsTurningItsPattern()
    {
        final List<Cell> cells = standardLookingNorth();
        final Cell start = DialSpin.of(cells,
            GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH)).path(1).get(0);
        GatePreviews.show(owner, standard, turningGroup());
        final BlockDisplay startDisplay = spawned.get(cells.indexOf(start));
        GatePreviews.material(owner, GateBlueprint.Role.FRAME, Material.GOLD_BLOCK);
        Mockito.clearInvocations(startDisplay);
        GatePreviews.activate(owner);

        dialStep.run();

        ringDisplaysOfWave(1).forEach(d -> verify(d).setBlock(data.get(Material.GLOWSTONE)));
        if (!ringDisplaysOfWave(1).contains(startDisplay))
        {
            verify(startDisplay, never()).setBlock(data.get(Material.GLOWSTONE));
        }
    }

    /**
     * A preview recoloured mid-turn into a frame whose group turns none puts back the cell the
     * turn had lit, rather than leaving it lit through every chevron after. Found by a Fable review.
     */
    @Test
    void aPreviewRecolouredToNoTurnMidTurnTakesTheLightBack()
    {
        final List<Cell> cells = standardLookingNorth();
        final Cell start = DialSpin.of(cells,
            GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH)).path(1).get(0);
        GatePreviews.show(owner, standard, turningGroup());
        final BlockDisplay startDisplay = spawned.get(cells.indexOf(start));
        GatePreviews.activate(owner);
        dialStep.run();
        verify(startDisplay).setBlock(data.get(Material.GLOWSTONE));

        GatePreviews.material(owner, GateBlueprint.Role.FRAME, Material.GOLD_BLOCK);
        dialStep.run();

        assertTrue(GatePreviews.of(owner.getUniqueId()).get(0).spinCells().isEmpty(), "the turn's light is taken back");
        verify(startDisplay, Mockito.atLeastOnce()).setBlock(data.get(Material.GOLD_BLOCK));
    }

    /** The last block a viewer was sent in each cell offset from the ring, cell by cell. */
    private Map<List<Integer>, BlockData> lastSentPerCellAlong(final Player viewer, final int steps)
    {
        final BlockFace facing = previewFacing();
        final Set<List<Integer>> wanted = new HashSet<>();
        for (final Cell cell : openingCells())
        {
            wanted.add(List.of(cell.x() + (steps * facing.getModX()), cell.y() + (steps * facing.getModY()),
                cell.z() + (steps * facing.getModZ())));
        }
        final ArgumentCaptor<Location> where = ArgumentCaptor.forClass(Location.class);
        final ArgumentCaptor<BlockData> what = ArgumentCaptor.forClass(BlockData.class);
        verify(viewer, atLeastOnce()).sendBlockChange(where.capture(), what.capture());
        final Map<List<Integer>, BlockData> last = new HashMap<>();
        for (int i = 0; i < where.getAllValues().size(); i++)
        {
            final Location at = where.getAllValues().get(i);
            final List<Integer> key = List.of(at.getBlockX(), at.getBlockY(), at.getBlockZ());
            if (wanted.contains(key))
            {
                last.put(key, what.getAllValues().get(i));
            }
        }
        return last;
    }

    /**
     * A viewer who walks round a preview while its see-through iris sweeps shut keeps no ice on
     * their near side (#442). The sweep put the stand-in wormhole behind the ring from where they
     * stood, and walking round left it on the side they now stand on: a solid block the server
     * does not have, which they walked into. It is handed back when they cross.
     */
    @Test
    void aViewerWhoWalksRoundMidSweepKeepsNoIceOnTheirNearSide()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player walker = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        for (int step = 0; (step < 2) && !irisPending.isEmpty(); step++)
        {
            final Integer id = irisPending.keySet().iterator().next();
            irisPending.remove(id).run();
        }
        assertFalse(irisPending.isEmpty(), "still sweeping");
        final BlockData ice = data.get(Material.BLUE_ICE);
        final BlockData packed = data.get(Material.PACKED_ICE);
        assertTrue(lastSentPerCellAlong(walker, -1).values().stream().anyMatch(d -> (d == ice) || (d == packed)),
            "from in front, some covered ring has its wormhole behind the gate: the fixture is sweeping");

        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();
        final Location behind = new Location(world, cell.x() - (4 * facing.getModX()) + 0.5,
            cell.y() - (4 * facing.getModY()), cell.z() - (4 * facing.getModZ()) + 0.5);
        when(walker.getLocation()).thenReturn(behind);
        when(walker.getEyeLocation()).thenReturn(behind);
        GatePreviews.moved(walker, behind);

        assertTrue(lastSentPerCellAlong(walker, -1).values().stream().noneMatch(d -> (d == ice) || (d == packed)),
            "no ice is left on the side they now stand on; from behind, the wormhole keeps the ring");
    }

    /**
     * A viewer who crosses to a side with nowhere beyond the ring to stand the wormhole in keeps
     * the wormhole in the ring (#442). The hand-back took the ring cell too, and the wormhole
     * vanished from it until the next step redrew it. Found by a Sonnet review.
     */
    @Test
    void aViewerCrossingToABlockedSideKeepsTheWormholeInTheRing()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final BlockFace facing = previewFacing();
        for (final Cell cell : openingCells())
        {
            // Stone a block behind the ring: from in front there is nowhere to put the wormhole.
            standing.put(List.of(cell.x() - facing.getModX(), cell.y() - facing.getModY(), cell.z() - facing.getModZ()),
                Material.STONE);
        }
        final Player walker = viewerAlong("Fran", -4);
        GatePreviews.iris(owner);
        for (int step = 0; (step < 2) && !irisPending.isEmpty(); step++)
        {
            final Integer id = irisPending.keySet().iterator().next();
            irisPending.remove(id).run();
        }
        assertFalse(irisPending.isEmpty(), "still sweeping");
        // From behind, every ring cell holds the wormhole, covered or not.
        final Map<List<Integer>, BlockData> inRing = lastSentPerCellAlong(walker, 0);
        assertEquals(openingCells().size(), inRing.size(), "every ring cell has been sent the wormhole");
        assertTrue(inRing.values().stream().allMatch(d -> d == portalData()),
            "and every one is showing it before the crossing: " + inRing.values());
        clearInvocations(walker);

        final Cell first = openingCells().get(0);
        final Location front = new Location(world, first.x() + (4 * facing.getModX()) + 0.5,
            first.y() + (4 * facing.getModY()), first.z() + (4 * facing.getModZ()) + 0.5);
        when(walker.getLocation()).thenReturn(front);
        when(walker.getEyeLocation()).thenReturn(front);
        GatePreviews.moved(walker, front);

        // In front, the stone leaves nowhere off the ring, so the ring keeps it: no hand-back of the
        // ring, no ice on their near side, nothing sent at all.
        verify(walker, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /** What the fixture draws a wormhole in the ring as. */
    private BlockData portalData()
    {
        return MaterialUtils.laidAcross(GatePreviews.blockData.apply(Material.WATER), previewFacing());
    }

    /**
     * A viewer who crosses from in front to behind mid-sweep has the wormhole put back in the ring
     * for them (#442). Covering a ring from in front takes the ring's wormhole back for that viewer
     * and stands it behind; crossing, the stand-in went but the ring stayed empty until the next
     * step. Found by a Fable review.
     */
    @Test
    void aViewerWhoWalksRoundToTheBackGetsTheWormholeBackInTheRing()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player walker = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        final Integer first = irisPending.keySet().iterator().next();
        irisPending.remove(first).run();
        assertFalse(irisPending.isEmpty(), "still sweeping");
        clearInvocations(walker);

        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();
        final Location behind = new Location(world, cell.x() - (4 * facing.getModX()) + 0.5,
            cell.y() - (4 * facing.getModY()), cell.z() - (4 * facing.getModZ()) + 0.5);
        when(walker.getLocation()).thenReturn(behind);
        when(walker.getEyeLocation()).thenReturn(behind);
        GatePreviews.moved(walker, behind);

        final Map<List<Integer>, BlockData> inRing = lastSentPerCellAlong(walker, 0);
        assertFalse(inRing.isEmpty(), "the covered rings are sent to them");
        assertTrue(inRing.values().stream().allMatch(d -> d == portalData()),
            "as the wormhole, not the bare opening the covering left: " + inRing.values());
    }

    /**
     * A preview cleared while its see-through iris sweeps takes its stand-in wormhole back from
     * everybody it was drawn for (#442). Taking back only asked after viewers with a settled side,
     * and a sweep records none, so the ice stayed on them for good. Found by a Fable review.
     */
    @Test
    void aPreviewClearedMidSweepTakesItsIceBack()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        for (int step = 0; (step < 2) && !irisPending.isEmpty(); step++)
        {
            final Integer id = irisPending.keySet().iterator().next();
            irisPending.remove(id).run();
        }
        final BlockData ice = data.get(Material.BLUE_ICE);
        final BlockData packed = data.get(Material.PACKED_ICE);
        assertTrue(lastSentPerCellAlong(front, -1).values().stream().anyMatch(d -> (d == ice) || (d == packed)),
            "ice stands behind the covered rings");

        GatePreviews.clearAll(owner);

        assertTrue(lastSentPerCellAlong(front, -1).values().stream().noneMatch(d -> (d == ice) || (d == packed)),
            "and none is left once the preview is gone");
    }

    /** Steps a closing sweep along without finishing it. */
    private void stepIrisSweep(final int steps)
    {
        for (int step = 0; (step < steps) && !irisPending.isEmpty(); step++)
        {
            final Integer id = irisPending.keySet().iterator().next();
            irisPending.remove(id).run();
        }
    }

    /** Moves a viewer to so many blocks along the preview's facing, negative for behind, and tells the preview. */
    private void walkTo(final Player viewer, final int steps)
    {
        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();
        final Location at = new Location(world, cell.x() + (steps * facing.getModX()) + 0.5,
            cell.y() + (steps * facing.getModY()), cell.z() + (steps * facing.getModZ()) + 0.5);
        when(viewer.getLocation()).thenReturn(at);
        when(viewer.getEyeLocation()).thenReturn(at);
        GatePreviews.moved(viewer, at);
    }

    /**
     * A viewer who crosses from behind to in front mid-sweep gets the stand-in wormhole behind the
     * ring, on their new far side, for every ring already covered (#442).
     */
    @Test
    void aViewerWhoWalksRoundToTheFrontGetsTheWormholeBehindTheRing()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player walker = viewerAlong("Fran", -4);
        GatePreviews.iris(owner);
        stepIrisSweep(2);
        assertFalse(irisPending.isEmpty(), "still sweeping");
        clearInvocations(walker);

        walkTo(walker, 4);

        final BlockData ice = data.get(Material.BLUE_ICE);
        final BlockData packed = data.get(Material.PACKED_ICE);
        assertTrue(lastSentPerCellAlong(walker, -1).values().stream().anyMatch(d -> (d == ice) || (d == packed)),
            "the covered rings' wormhole stands behind the gate, their new far side");
    }

    /** A step mid-sweep that keeps a viewer on the same side changes nothing for them. */
    @Test
    void aStepThatStaysOnTheSameSideSendsNothing()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player walker = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        stepIrisSweep(2);
        clearInvocations(walker);

        walkTo(walker, 5);

        verify(walker, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /** Nothing moves for a crosser behind an opaque iris, whose wormhole never left the ring. */
    @Test
    void anOpaqueIrisSweepHasNothingToMoveForACrosser()
    {
        openThePreview();
        final Player walker = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        stepIrisSweep(2);
        assertFalse(irisPending.isEmpty(), "still sweeping");
        clearInvocations(walker);

        walkTo(walker, -4);
        // And back: from in front, the covered rings would otherwise move behind the gate.
        walkTo(walker, 4);

        verify(walker, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /**
     * A preview's iris crosses as the group its frame names says (#427), as the gate built from it
     * would: here the server sweeps and an obsidian group set to instant closes it at once.
     */
    @Test
    void aPreviewsIrisFollowsItsGroupsAnimation()
    {
        MaterialGroupRegistry.load(Map.of("Snap",
            Map.of("structure", "OBSIDIAN", "iris-animation", "instant")));
        openThePreview();

        GatePreviews.iris(owner);

        assertTrue(irisPending.isEmpty(), "no sweep is booked: the iris is shut at once");
    }

    /** A shape turned off since it was previewed is not built for real: nothing goes down. */
    @Test
    void aPreviewOfAShapeTurnedOffSincePlacesNothing()
    {
        when(plugin.getDataFolder()).thenReturn(tempDir);
        assertTrue(new File(tempDir, "shapes" + File.separator + "gate").mkdirs());
        obsidianFramesAreFindable();
        detectsAGate();
        standardLookingNorth();
        GatePreviews.show(owner, standard, null);
        StargateShapeRegistry.setEnabled(standard.getShapeName(), false);
        try
        {
            assertEquals(GatePreviews.Outcome.SHAPE_OFF, GatePreviews.place(owner).outcome());
            assertTrue(written.isEmpty(), "nothing may be placed for a shape that is off");
            assertTrue(detected.isEmpty());
        }
        finally
        {
            StargateShapeRegistry.setEnabled(standard.getShapeName(), true);
        }
    }

    /** A ring previewed with a DHD type its owner may no longer build with is not built for real: nothing goes down. */
    @Test
    void aPreviewOfARingWhoseDhdTypeIsWithheldSincePlacesNothing()
    {
        when(plugin.getDataFolder()).thenReturn(tempDir);
        obsidianFramesAreFindable();
        detectsAGate();
        standardLookingNorth();
        final com.wormhole_xtreme.wormhole.model.RingShape ring = new com.wormhole_xtreme.wormhole.model.RingShape(new String[] {
            "Name=Ring5", "Version=3", "GateShape=", "",
            "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""});
        final com.wormhole_xtreme.wormhole.model.DhdShape dhd = new com.wormhole_xtreme.wormhole.model.DhdShape(new String[] {
            "Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"});
        assertEquals(GatePreviews.Shown.SHOWN, GatePreviews.showRing(owner, ring, dhd, null, 4));
        when(owner.isPermissionSet("wormhole.build-dhd.plain")).thenReturn(true);
        when(owner.hasPermission("wormhole.build-dhd.plain")).thenReturn(false);

        assertEquals(GatePreviews.Outcome.DHD_NOT_ALLOWED, GatePreviews.place(owner).outcome());
        assertTrue(written.isEmpty(), "nothing may be placed with a DHD type the server withholds");
        assertTrue(detected.isEmpty());
    }

    /**
     * A preview with one block in a region refusing its owner gate building places nothing at all.
     *
     * <p>Asked before the first block goes down: a frame half-built up to a region's edge is what the
     * region owner denied, and the owner of the preview could not take it back down there either.
     */
    @Test
    void aRegionRefusingOneBlockOfThePreviewPlacesNothing()
    {
        obsidianFramesAreFindable();
        detectsAGate();
        final List<Cell> cells = standardLookingNorth();
        GatePreviews.show(owner, standard, null);
        final Cell denied = cells.get(cells.size() / 2);
        RegionFlagsTestSupport.install((who, where, action) -> (where.getBlockX() != denied.x())
            || (where.getBlockY() != denied.y()) || (where.getBlockZ() != denied.z()));
        try
        {
            assertEquals(GatePreviews.Outcome.NOT_ALLOWED_HERE, GatePreviews.place(owner).outcome());
            assertTrue(written.isEmpty(), "nothing may be placed once a region refuses");
            assertTrue(detected.isEmpty());

            RegionFlagsTestSupport.install((who, where, action) -> true);
            assertEquals(GatePreviews.Outcome.PLACED, GatePreviews.place(owner).outcome());
        }
        finally
        {
            RegionFlagsTestSupport.remove();
        }
    }


    // ---- The invariants a preview's iris sweep shares with a real gate's (#429) -------------
    //
    // IrisSweepOrderingTest pins the same invariants through the gate's own loop. A change that
    // folds the two loops into one driver has to leave every one of them as it found it.

    /** What an iris sweep asked the preview's {@code irisLater} seam for, in ticks. */
    private final List<Long> irisDelays = new ArrayList<>();
    /** The task each of those bookings handed back. */
    private final List<BukkitTask> irisTasks = new ArrayList<>();
    /** Whether {@link #drawsMade} is counting. */
    private boolean countingDraws;
    /** How often the preview was asked for a block's data while counting, which is what a draw does. */
    private int drawsMade;
    /** Whether the preview was still marked as sweeping each time it was asked, while counting. */
    private final List<Boolean> sweepingWhenDrawn = new ArrayList<>();

    /** Records what the sweep books and when the preview draws, on top of the usual fixture. */
    private void watchTheSweep()
    {
        GatePreviews.irisLater = (ticks, step) ->
        {
            irisDelays.add(ticks);
            final BukkitTask task = bookIrisStep(step);
            irisTasks.add(task);
            return task;
        };
        final Function<Material, BlockData> inner = GatePreviews.blockData;
        GatePreviews.blockData = material ->
        {
            if (countingDraws)
            {
                drawsMade++;
                final List<GatePreview> held = GatePreviews.of(owner.getUniqueId());
                sweepingWhenDrawn.add(!held.isEmpty() && held.get(0).sweeping());
            }
            return inner.apply(material);
        };
    }

    private GatePreview thePreview()
    {
        return GatePreviews.of(owner.getUniqueId()).get(0);
    }

    /** The opening's cells with an iris display standing in them, by index. */
    private Set<Integer> irisDrawn()
    {
        final List<BlockDisplay> displays = thePreview().openingDisplays();
        final Set<Integer> drawn = new TreeSet<>();
        for (int i = 0; i < displays.size(); i++)
        {
            if (displays.get(i) != null)
            {
                drawn.add(i);
            }
        }
        return drawn;
    }

    /** The style the held preview's iris sweeps in, worked out as the preview does it. */
    private String previewsIrisStyle()
    {
        return ConfigManager.getGateIrisAnimation(null,
            MaterialGroupRegistry.getGroupByStructureMaterial(thePreview().palette().structure()));
    }

    /** The opening's cell indexes in the rings a sweep of this style is asked for, each sorted. */
    private List<List<Integer>> ringsAsAsked(final boolean closing, final String style)
    {
        final List<Cell> cells = openingCells();
        final List<Location> places = new ArrayList<>();
        final IdentityHashMap<Location, Integer> index = new IdentityHashMap<>();
        for (int i = 0; i < cells.size(); i++)
        {
            final Location at = new Location(world, cells.get(i).x(), cells.get(i).y(), cells.get(i).z());
            places.add(at);
            index.put(at, i);
        }
        final int cap = IrisSweepDriver.stepCap();
        final List<List<Location>> rings = closing
            ? IrisSweep.closingOrder(places, IrisSweep.Style.of(style), cap, thePreview().grid().facing())
            : IrisSweep.openingOrder(places, IrisSweep.Style.of(style), cap, thePreview().grid().facing());
        final List<List<Integer>> out = new ArrayList<>();
        for (final List<Location> ring : rings)
        {
            final List<Integer> indexes = new ArrayList<>();
            for (final Location at : ring)
            {
                indexes.add(index.get(at));
            }
            indexes.sort(null);
            out.add(indexes);
        }
        return out;
    }

    /**
     * Runs the sweep one booked step at a time, calling {@code capture} once now and once after
     * each step.
     */
    private void walkIrisSweep(final Runnable capture)
    {
        capture.run();
        for (int guard = 0; !irisPending.isEmpty() && (guard < 60); guard++)
        {
            final Integer id = irisPending.keySet().iterator().next();
            irisPending.remove(id).run();
            capture.run();
        }
    }

    /**
     * Toggles the iris and returns the rings its sweep displayed or hid, in the order it did, read
     * off which cells of the opening have an iris display standing in them after each step.
     *
     * <p>The displays, not the preview's record of which cells should show: a step that updated
     * the record without drawing it would leave the record right and the picture a ring behind.
     *
     * @param closing
     *            true if the sweep puts displays up, false if it takes them down
     */
    private List<List<Integer>> ringsSeen(final boolean closing)
    {
        final List<Set<Integer>> shown = new ArrayList<>();
        shown.add(irisDrawn());
        GatePreviews.iris(owner);
        walkIrisSweep(() -> shown.add(irisDrawn()));
        final List<List<Integer>> rings = new ArrayList<>();
        for (int i = 1; i < shown.size(); i++)
        {
            final Set<Integer> moved = new TreeSet<>(shown.get(closing ? i : i - 1));
            moved.removeAll(shown.get(closing ? i - 1 : i));
            if (!moved.isEmpty())
            {
                rings.add(new ArrayList<>(moved));
            }
        }
        return rings;
    }

    /**
     * Which of the opening's cells a viewer was sent something the test recognises for, in the
     * cells this many blocks along the preview's facing, as sorted cell indexes.
     */
    private List<Integer> cellsSentAlong(final Player viewer, final int steps, final Predicate<BlockData> wanted)
    {
        final BlockFace facing = previewFacing();
        final List<Cell> cells = openingCells();
        final ArgumentCaptor<Location> where = ArgumentCaptor.forClass(Location.class);
        final ArgumentCaptor<BlockData> what = ArgumentCaptor.forClass(BlockData.class);
        verify(viewer, atLeast(0)).sendBlockChange(where.capture(), what.capture());
        final List<Integer> out = new ArrayList<>();
        for (int i = 0; i < where.getAllValues().size(); i++)
        {
            final Location at = where.getAllValues().get(i);
            if (!wanted.test(what.getAllValues().get(i)))
            {
                continue;
            }
            for (int c = 0; c < cells.size(); c++)
            {
                if ((at.getBlockX() == (cells.get(c).x() + (steps * facing.getModX())))
                    && (at.getBlockY() == (cells.get(c).y() + (steps * facing.getModY())))
                    && (at.getBlockZ() == (cells.get(c).z() + (steps * facing.getModZ()))))
                {
                    out.add(c);
                }
            }
        }
        out.sort(null);
        return out;
    }

    /**
     * A preview's sweep books one step per ring, each the configured number of ticks after the last.
     *
     * <p>A real gate's sweep reads the same two settings. Folding the two loops into one driver
     * must not change how many steps either takes or how far apart they are: a step per ring that
     * went missing shortens the animation, and a pace that fell back to a constant changes how
     * every iris looks without failing anything else.
     */
    @Test
    void aPreviewsSweepBooksOneStepPerRingAtTheConfiguredPace()
    {
        IrisSweepDriver.setPaceForTest(7, 0);
        watchTheSweep();
        GatePreviews.show(owner, standard, null);
        final int rings = ringsAsAsked(true, previewsIrisStyle()).size();
        assertTrue(rings > 1, "a sweep of one ring has no pace to speak of: " + rings);

        GatePreviews.iris(owner);
        finishIrisSweep();
        assertEquals(Collections.nCopies(rings, 7L), irisDelays,
            "closing: one booking per ring, each seven ticks after the last, not the default two");

        irisDelays.clear();
        GatePreviews.iris(owner);
        finishIrisSweep();
        assertEquals(Collections.nCopies(rings, 7L), irisDelays, "and opening the same");
    }

    /**
     * A preview's sweep has stopped sweeping by the time it settles, and has let go of its task.
     *
     * <p>The settle draw stacks the layers, which it does only for a preview that is not
     * sweeping: run first, it would draw the sweep's own half-finished picture. And a sweep that
     * stays registered after it finishes is cancelled by the next toggle, a task that has already
     * run being cancelled in its place.
     */
    @Test
    void aPreviewsSweepIsNoLongerSweepingWhenItSettles()
    {
        watchTheSweep();
        GatePreviews.show(owner, standard, null);
        for (final boolean closing : new boolean[] {true, false})
        {
            GatePreviews.iris(owner);
            assertTrue(thePreview().sweeping(), "a sweep is running (closing: " + closing + ")");
            // Every step books exactly one more, so the sweep is on its settle step when the
            // number of bookings is the number of rings.
            final int rings = ringsAsAsked(closing, previewsIrisStyle()).size();
            while (irisDelays.size() < rings)
            {
                // A sweep that stopped booking early would otherwise leave this loop spinning.
                assertFalse(irisPending.isEmpty(),
                    "the sweep stopped after " + irisDelays.size() + " of " + rings + " bookings (closing: " + closing + ")");
                stepIrisSweep(1);
            }
            assertEquals(1, irisPending.size(), "one step left, and it is the one that settles");
            assertTrue(thePreview().sweeping(), "still sweeping until it runs");
            sweepingWhenDrawn.clear();
            drawsMade = 0;
            countingDraws = true;
            stepIrisSweep(1);
            countingDraws = false;

            assertTrue(drawsMade > 0, "the settle drew the preview, or the line below proves nothing");
            assertTrue(sweepingWhenDrawn.stream().noneMatch(sweeping -> sweeping),
                "and it was no longer sweeping when it did (closing: " + closing + "): " + sweepingWhenDrawn);
            assertFalse(thePreview().sweeping(), "and it stays unregistered");
            PreviewIrisSweep.cancelIrisSweep(thePreview());
            // Only the last: the step that settled must not be the one cancelled in its place.
            verify(irisTasks.get(irisTasks.size() - 1), never()).cancel();
            irisDelays.clear();
        }
    }

    /**
     * Calling a preview's sweep off does not settle it, and leaves no step booked behind it.
     *
     * <p>The settle draws the preview as the iris now stands. A toggle that calls the sweep off has
     * already started the next one, and a settle arriving on top of it would draw over that.
     *
     * <p>A step does not ask whether its sweep was called off: one run after the call-off still
     * draws and books the next. Cancelling the booked task is the whole of the guard, so that is
     * what is pinned here, not what a stale step would do.
     */
    @Test
    void callingAPreviewsSweepOffSettlesNothingAndLeavesNothingBooked()
    {
        watchTheSweep();
        GatePreviews.show(owner, standard, null);
        GatePreviews.iris(owner);
        stepIrisSweep(1);
        assertEquals(1, irisPending.size(), "waiting on its next step");
        assertTrue(thePreview().sweeping(), "and sweeping");
        final BukkitTask booked = irisTasks.get(irisTasks.size() - 1);

        PreviewIrisSweep.cancelIrisSweep(thePreview());

        verify(booked).cancel();
        assertTrue(irisPending.isEmpty(), "the booked step is dropped, not left to run: " + irisPending.keySet());
        assertFalse(thePreview().sweeping(), "and it is not sweeping any more");
    }

    /**
     * A sweep step that fires for a preview nobody holds any more stops, and draws nothing.
     *
     * <p>A step that fired after its preview was cleared would spawn fresh displays for one nobody
     * is holding, and nothing left would ever take them away. Tried on a step part way through and
     * on the one that would have settled, which are different branches of the same check.
     */
    @Test
    void aSweepWhosePreviewIsNoLongerHeldStopsWithoutSettling()
    {
        watchTheSweep();
        GatePreviews.show(owner, standard, null);
        final int rings = ringsAsAsked(true, previewsIrisStyle()).size();
        GatePreviews.clearAll(owner);
        for (final int stepsFirst : new int[] {1, rings - 1})
        {
            GatePreviews.show(owner, standard, null);
            GatePreviews.iris(owner);
            stepIrisSweep(stepsFirst);
            assertEquals(1, irisPending.size(), "one step is waiting (steps run first: " + stepsFirst + ")");
            final Runnable stale = irisPending.values().iterator().next();
            GatePreviews.clearAll(owner);
            irisPending.clear();
            final int spawnedBefore = spawned.size();
            drawsMade = 0;
            countingDraws = true;

            stale.run();
            countingDraws = false;

            assertEquals(spawnedBefore, spawned.size(), "no display is spawned for a preview nobody holds");
            assertEquals(0, drawsMade, "nor is it drawn at all");
            assertTrue(irisPending.isEmpty(), "and nothing more is booked");
        }
    }

    /**
     * A preview's spiral turns clockwise for a player at its switch, whichever way it faces.
     *
     * <p>The preview's facing has to reach the sweep. Dropped, the sweep guesses from the opening:
     * south for an opening across x, east for one across z, so a preview facing north or west
     * would wind the mirror image. Each step is read off the displays and named by its cell in the
     * shape (x as the shape layer counts columns, y from the bottom), hard-coded from
     * {@code iris/spiral-golden.txt}, so both facings must show the same steps.
     */
    @Test
    void aPreviewsSpiralTurnsClockwiseFromItsSwitchFacingNorthOrWest()
    {
        final List<List<String>> expected = List.of(
            List.of("4,1", "5,2", "5,3", "5,4", "4,5"),
            List.of("1,3", "1,4", "2,5", "3,5"),
            List.of("2,1", "3,1", "1,2", "2,2"),
            List.of("4,2", "4,3", "3,4", "4,4"),
            List.of("3,2", "2,3", "3,3", "2,4"));
        ConfigTestSupport.set(ConfigKeys.GATE_IRIS_ANIMATION, "spiral");
        // Looking south, the preview faces north; looking east, it faces west.
        for (final float yaw : new float[] { 0f, -90f })
        {
            standAt(0.5, 0.5, yaw);
            GatePreviews.show(owner, standard, null);
            final BlockFace looking = GateBlueprint.facingOf(yaw);
            final GateGrid grid = GateBlueprint.inFrontOf(standard, 0, 64, 0, looking);
            assertEquals((yaw == 0f) ? BlockFace.NORTH : BlockFace.WEST, thePreview().grid().facing(),
                "the preview faces back at its owner");

            final List<List<String>> closing = inTheShape(ringsSeen(true), grid);
            final List<List<String>> opening = inTheShape(ringsSeen(false), grid);

            assertEquals(expected, closing, "closing, facing " + grid.facing());
            final List<List<String>> reversed = new ArrayList<>(expected);
            Collections.reverse(reversed);
            assertEquals(reversed, opening, "opening, facing " + grid.facing());
            GatePreviews.clearAll(owner);
        }
    }

    /** Each step's opening indexes as their shape cells, "x,y", ordered by y then x. */
    private List<List<String>> inTheShape(final List<List<Integer>> steps, final GateGrid grid)
    {
        final Map<String, int[]> shapeAt = new HashMap<>();
        final List<StargateShapeLayer> layers = standard.getShapeLayers();
        for (int layerIdx = 1; layerIdx < layers.size(); layerIdx++)
        {
            if (layers.get(layerIdx) == null)
            {
                continue;
            }
            for (final Integer[] pos : layers.get(layerIdx).getLayerPortalPositions())
            {
                shapeAt.put(grid.x(layerIdx, pos[2]) + "," + grid.y(pos[1]) + "," + grid.z(layerIdx, pos[2]),
                    new int[] { pos[2], pos[1] });
            }
        }
        final List<Cell> cells = GateBlueprint.openingOf(standard, grid);
        final List<List<String>> out = new ArrayList<>();
        for (final List<Integer> step : steps)
        {
            final List<int[]> at = new ArrayList<>();
            for (final int i : step)
            {
                at.add(shapeAt.get(cells.get(i).x() + "," + cells.get(i).y() + "," + cells.get(i).z()));
            }
            at.sort((a, b) -> (a[1] == b[1]) ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
            out.add(at.stream().map(p -> p[0] + "," + p[1]).toList());
        }
        return out;
    }

    /**
     * Closing and opening show and hide the rings in opposite orders, each the order asked for.
     *
     * <p>Read off which cells of the opening have an iris display after each step, not off the
     * ordering function: a loop that walked the rings by index rather than as it was handed them
     * would pass every arithmetic test and play both directions the same way.
     */
    @Test
    void aPreviewShowsAndHidesTheRingsInOppositeOrders()
    {
        GatePreviews.show(owner, standard, null);
        final List<List<Integer>> closing = ringsSeen(true);
        final List<List<Integer>> opening = ringsSeen(false);

        assertEquals(ringsAsAsked(true, previewsIrisStyle()), closing, "closing: the rings, rim first");
        assertEquals(ringsAsAsked(false, previewsIrisStyle()), opening, "opening: the rings in the order asked for");
        final List<List<Integer>> reversed = new ArrayList<>(closing);
        Collections.reverse(reversed);
        assertEquals(reversed, opening, "and that is the closing order reversed");
        assertNotEquals(closing, opening, "which is a different order, or the line above proves nothing");
    }

    /**
     * A preview's far layer arrives with the ring that covers it and leaves with the one that
     * uncovers it.
     *
     * <p>Two viewers, one in front of the plane and one behind. Only the one in front has a far
     * layer to move; for the one behind the wormhole stays in the ring. The layer must follow the
     * sweep ring by ring, or a see-through iris spends its whole animation showing the landscape
     * through the glass. Read as what the viewer in front is left looking at after each step, so a
     * driver that sends the same layer in other packets still passes, and one that brings it a ring
     * early or late does not.
     *
     * <p>Not asserted here: what is sent into the ring cells themselves, which the preview resends
     * on every step, and what a viewer who walks across the plane mid-sweep is left with (both #432).
     */
    @Test
    void aPreviewsFarLayerArrivesWithTheRingThatCoversItAndLeavesWithTheOneThatUncoversIt()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        final Player rear = viewerAlong("Bea", -4);
        final BlockData ice = GatePreviews.blockData.apply(Material.BLUE_ICE);
        final BlockData packed = GatePreviews.blockData.apply(Material.PACKED_ICE);
        final Predicate<BlockData> standIn = d -> (d == ice) || (d == packed);
        clearInvocations(front, rear);

        final Map<Integer, BlockData> frontSees = new HashMap<>();
        final List<List<Integer>> arrived = new ArrayList<>();
        final List<List<Integer>> iceBehind = new ArrayList<>();
        GatePreviews.iris(owner);
        walkIrisSweep(() ->
        {
            foldSentAlong(front, -1, frontSees);
            arrived.add(showing(frontSees, standIn));
            // One block behind the ring is the near side for the viewer behind; their far side is not read.
            iceBehind.add(cellsSentAlong(rear, -1, standIn));
            clearInvocations(front, rear);
        });

        final List<List<Integer>> closingRings = ringsAsAsked(true, previewsIrisStyle());
        assertTrue(closingRings.size() > 1, "more than one ring, or arriving with its ring is arriving at once");
        assertEquals(soFar(closingRings), arrived.subList(0, closingRings.size()),
            "in front, after each step the far layer stands behind that ring and every one before it, "
                + "and no other: each ring's far cells arrive with it, none earlier or later");
        assertTrue(iceBehind.stream().allMatch(List::isEmpty),
            "and the viewer behind is given no stand-in on their near side, the wormhole staying in the ring for them");

        final BlockData hidden = GatePreviews.blockData.apply(Material.AIR);
        final Map<Integer, BlockData> frontSeesOpening = new HashMap<>();
        final List<List<Integer>> left = new ArrayList<>();
        clearInvocations(front, rear);
        GatePreviews.iris(owner);
        walkIrisSweep(() ->
        {
            foldSentAlong(front, -1, frontSeesOpening);
            left.add(showing(frontSeesOpening, d -> d == hidden));
            clearInvocations(front, rear);
        });
        final List<List<Integer>> openingRings = ringsAsAsked(false, previewsIrisStyle());
        assertEquals(soFar(openingRings), left.subList(0, openingRings.size()),
            "opening, after each step the far cells of that ring and every one before it are handed back, "
                + "and no others");
    }

    /**
     * Folds what a viewer has been sent, in the cells this many blocks along the preview's facing,
     * into what each of those cells was last sent, by cell index.
     */
    private void foldSentAlong(final Player viewer, final int steps, final Map<Integer, BlockData> last)
    {
        final BlockFace facing = previewFacing();
        final List<Cell> cells = openingCells();
        final ArgumentCaptor<Location> where = ArgumentCaptor.forClass(Location.class);
        final ArgumentCaptor<BlockData> what = ArgumentCaptor.forClass(BlockData.class);
        verify(viewer, atLeast(0)).sendBlockChange(where.capture(), what.capture());
        for (int i = 0; i < where.getAllValues().size(); i++)
        {
            final Location at = where.getAllValues().get(i);
            for (int c = 0; c < cells.size(); c++)
            {
                if ((at.getBlockX() == (cells.get(c).x() + (steps * facing.getModX())))
                    && (at.getBlockY() == (cells.get(c).y() + (steps * facing.getModY())))
                    && (at.getBlockZ() == (cells.get(c).z() + (steps * facing.getModZ()))))
                {
                    last.put(c, what.getAllValues().get(i));
                }
            }
        }
    }

    /** The keys, sorted, whose last block sent is one the test recognises. */
    private static <K extends Comparable<K>> List<K> showing(final Map<K, BlockData> last,
        final Predicate<BlockData> wanted)
    {
        final List<K> out = new ArrayList<>();
        last.forEach((key, data) ->
        {
            if (wanted.test(data))
            {
                out.add(key);
            }
        });
        out.sort(null);
        return out;
    }

    /** Each ring together with every ring before it, sorted: what should be showing after each step. */
    private static <K extends Comparable<K>> List<List<K>> soFar(final List<List<K>> rings)
    {
        final List<List<K>> out = new ArrayList<>();
        final List<K> union = new ArrayList<>();
        for (final List<K> ring : rings)
        {
            union.addAll(ring);
            final List<K> sorted = new ArrayList<>(union);
            sorted.sort(null);
            out.add(sorted);
        }
        return out;
    }

    /** The steps a scheduler mock was asked to book for a real gate. */
    private final Map<Integer, Runnable> gateSteps = new LinkedHashMap<>();
    /** The delay each of them asked for. */
    private final List<Long> gateDelays = new ArrayList<>();
    /**
     * The pace the parity test sets, which is how a gate's sweep step is told from anything else
     * the toggle books: two is the default, and the likeliest delay for an unrelated task.
     */
    private static final int PARITY_STEP_TICKS = 3;

    /** A gate whose opening is exactly the fixture preview's, in a world of its own. */
    private Stargate aGateOverThePreviewsOpening(final World gateWorld, final BlockData real)
    {
        final Stargate gate = new Stargate();
        gate.setGateName("ParityGate");
        gate.setGateWorld(gateWorld);
        for (final Cell cell : openingCells())
        {
            final Location at = new Location(gateWorld, cell.x(), cell.y(), cell.z());
            gate.getGatePortalBlocks().add(at);
            final Block block = mock(Block.class);
            when(block.getLocation()).thenReturn(at);
            when(block.getBlockData()).thenReturn(real);
            when(gateWorld.getBlockAt(cell.x(), cell.y(), cell.z())).thenReturn(block);
        }
        return gate;
    }

    /**
     * Toggles the gate's iris and returns the cells each step brought into view as the marker, as
     * sorted keys.
     *
     * <p>Read off what the watcher is left looking at, not off the packets: each cell's last block
     * sent is carried from one step to the next, and a step's ring is the cells whose last block
     * became the marker during it. The toggle resends the whole opening before the sweep starts,
     * as the real blocks, and then hides it again; how many times it does that, or whether at all,
     * changes nothing here. So does a step that resends cells already showing the marker.
     */
    private List<List<String>> ringsTheGateSent(final Stargate gate, final Player watcher, final BlockData marker)
    {
        final Map<String, BlockData> last = new HashMap<>();
        final Set<String> before = new TreeSet<>();
        final List<List<String>> rings = new ArrayList<>();
        final Runnable capture = () ->
        {
            final ArgumentCaptor<Location> where = ArgumentCaptor.forClass(Location.class);
            final ArgumentCaptor<BlockData> what = ArgumentCaptor.forClass(BlockData.class);
            verify(watcher, atLeast(0)).sendBlockChange(where.capture(), what.capture());
            for (int i = 0; i < where.getAllValues().size(); i++)
            {
                final Location at = where.getAllValues().get(i);
                last.put(at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ(), what.getAllValues().get(i));
            }
            final Set<String> nowShowing = new TreeSet<>(showing(last, sent -> sent == marker));
            final List<String> became = new ArrayList<>(nowShowing);
            became.removeAll(before);
            if (!became.isEmpty())
            {
                rings.add(became);
            }
            before.clear();
            before.addAll(nowShowing);
            clearInvocations(watcher);
        };
        gate.toggleIrisActive(false);
        capture.run();
        for (int guard = 0; !gateSteps.isEmpty() && (guard < 60); guard++)
        {
            final Integer id = gateSteps.keySet().iterator().next();
            gateSteps.remove(id).run();
            capture.run();
        }
        return rings;
    }

    /** What a gate's sweep showed, closing then opening, and how many sweep steps each booked. */
    private record GateSweep(List<List<String>> closing, int closingBookings, List<List<String>> opening,
        int openingBookings)
    {
    }

    /**
     * Sweeps a gate over the fixture preview's opening shut and open again, watched from in front.
     *
     * @param facing
     *            null for a gate whose iris is real blocks, or a side for one whose iris is drawn
     */
    private GateSweep sweepAGateOverThePreviewsOpening(final BlockFace facing)
        throws ReflectiveOperationException
    {
        final World gateWorld = mock(World.class);
        final BlockData real = mock(BlockData.class);
        final BlockData bare = mock(BlockData.class);
        final BlockData drawnIris = mock(BlockData.class);
        final Player watcher = mock(Player.class);
        when(watcher.getUniqueId()).thenReturn(UUID.randomUUID());
        final Cell first = openingCells().get(0);
        // In front, three blocks along the facing a drawn iris is given.
        final BlockFace front = previewFacing();
        when(watcher.getLocation()).thenReturn(new Location(gateWorld, first.x() + (3 * front.getModX()),
            first.y() + (3 * front.getModY()), first.z() + (3 * front.getModZ())));
        when(gateWorld.getPlayers()).thenReturn(List.of(watcher));
        final Stargate gate = aGateOverThePreviewsOpening(gateWorld, real);
        if (facing != null)
        {
            gate.setGateFacing(facing);
            // A drawn iris takes back the layers either side of the ring, which asks after the
            // cells there: empty, and holding something that is neither marker.
            final BlockData beside = mock(BlockData.class);
            for (final Cell cell : openingCells())
            {
                for (final int side : new int[] {-1, 1})
                {
                    final int x = cell.x() + (side * facing.getModX());
                    final int y = cell.y() + (side * facing.getModY());
                    final int z = cell.z() + (side * facing.getModZ());
                    final Block block = mock(Block.class);
                    when(block.getType()).thenReturn(Material.AIR);
                    when(block.getBlockData()).thenReturn(beside);
                    when(block.getLocation()).thenReturn(new Location(gateWorld, x, y, z));
                    when(gateWorld.getBlockAt(x, y, z)).thenReturn(block);
                }
            }
        }
        final Material irisMaterial = gate.getEffectiveIrisMaterial();
        final BukkitScheduler scheduler = mock(BukkitScheduler.class);
        final int[] nextId = {1};
        when(scheduler.scheduleSyncDelayedTask(any(), any(Runnable.class), Mockito.anyLong()))
            .thenAnswer(invocation ->
            {
                final int id = nextId[0]++;
                gateSteps.put(id, invocation.getArgument(1));
                gateDelays.add(invocation.<Long>getArgument(2));
                return id;
            });
        doAnswer(invocation ->
        {
            gateSteps.remove(invocation.<Integer>getArgument(0));
            return null;
        }).when(scheduler).cancelTask(anyInt());
        PluginTestSupport.scheduler(scheduler);
        gateSteps.clear();
        gateDelays.clear();
        try (MockedStatic<MaterialUtils> materials = Mockito.mockStatic(MaterialUtils.class))
        {
            materials.when(() -> MaterialUtils.drawnAcross(any(Material.class), any())).thenAnswer(i ->
            {
                final Material asked = i.getArgument(0);
                if (asked == Material.AIR)
                {
                    return bare;
                }
                return (asked == irisMaterial) ? drawnIris : mock(BlockData.class);
            });
            // Closing reveals the iris: the real blocks where it is built, its drawing where it is drawn.
            final List<List<String>> closing = ringsTheGateSent(gate, watcher, (facing == null) ? real : drawnIris);
            final int closingBookings = sweepBookings();
            gateDelays.clear();
            final List<List<String>> opening = ringsTheGateSent(gate, watcher, bare);
            return new GateSweep(closing, closingBookings, opening, sweepBookings());
        }
        finally
        {
            StargateIrisAnimator.cancelAll();
            PluginTestSupport.scheduler(null);
            PluginTestSupport.forgetAllGates();
        }
    }

    /**
     * How many of the gate's bookings were sweep steps, told by their pace: anything else the
     * toggle books is not the sweep's, and counting it would fail the parity for no sweep reason.
     */
    private int sweepBookings()
    {
        return (int) gateDelays.stream().filter(ticks -> ticks == PARITY_STEP_TICKS).count();
    }

    /**
     * A gate and a preview of the same opening sweep the same rings in the same order, in the same
     * number of steps.
     *
     * <p>This is the stopgap for #429: the two loops are written twice, and a ring or a booking one
     * gains and the other lacks would drift them apart without failing anything else. Every style,
     * with the sweep uncapped and capped to three steps, closing and opening, and on a gate whose
     * iris is real blocks as well as one whose iris is drawn, which reveal different things.
     */
    @Test
    void aGateAndAPreviewOfTheSameOpeningSweepTheSameRingsInTheSameNumberOfSteps() throws Exception
    {
        watchTheSweep();
        when(plugin.isEnabled()).thenReturn(true);
        for (final String style : new String[] {"sweep", "spiral", "rows", "columns"})
        {
            for (final int maxTicks : new int[] {0, 3 * PARITY_STEP_TICKS})
            {
                ConfigTestSupport.set(ConfigKeys.GATE_IRIS_ANIMATION, style);
                IrisSweepDriver.setPaceForTest(PARITY_STEP_TICKS, maxTicks);
                final String label = style + " capped at " + maxTicks + " ticks";

                GatePreviews.show(owner, standard, null);
                irisDelays.clear();
                final List<List<Integer>> previewClosing = ringsSeen(true);
                final int previewClosingBookings = irisDelays.size();
                irisDelays.clear();
                final List<List<Integer>> previewOpening = ringsSeen(false);
                final int previewOpeningBookings = irisDelays.size();
                GatePreviews.clearAll(owner);
                final List<List<String>> previewClosingKeys = keysOf(previewClosing);
                final List<List<String>> previewOpeningKeys = keysOf(previewOpening);

                assertTrue(previewClosingKeys.size() > 1, "more than one ring (" + label + ")");
                assertTrue(previewClosingKeys.size() <= ((maxTicks == 0) ? Integer.MAX_VALUE : 3),
                    "and a capped sweep keeps to its cap (" + label + "): " + previewClosingKeys.size());
                assertEquals(previewClosingKeys.size(), previewClosingBookings,
                    "one booking per ring, so the parity below is of something (" + label + ")");

                for (final BlockFace facing : new BlockFace[] {null, previewFacing()})
                {
                    final String what = label + ", " + ((facing == null) ? "a built iris" : "a drawn iris");
                    final GateSweep gate = sweepAGateOverThePreviewsOpening(facing);

                    assertEquals(previewClosingKeys, gate.closing(), "closing rings, in order (" + what + ")");
                    // The gate's settle clears the whole opening, which is already showing it
                    // clear by then, so it brings nothing new into view and is no ring.
                    assertEquals(previewOpeningKeys, gate.opening(),
                        "opening rings, in order, and nothing after them (" + what + ")");
                    assertEquals(previewClosingBookings, gate.closingBookings(), "closing bookings (" + what + ")");
                    assertEquals(previewOpeningBookings, gate.openingBookings(), "opening bookings (" + what + ")");
                }
            }
        }
    }

    /** The opening cells each ring covers, as sorted "x,y,z" keys. */
    private List<List<String>> keysOf(final List<List<Integer>> rings)
    {
        final List<List<String>> out = new ArrayList<>();
        for (final List<Integer> ring : rings)
        {
            final List<String> keys = new ArrayList<>();
            for (final int index : ring)
            {
                final Cell cell = openingCells().get(index);
                keys.add(cell.x() + "," + cell.y() + "," + cell.z());
            }
            keys.sort(null);
            out.add(keys);
        }
        return out;
    }

    // -----------------------------------------------------------------------
    // How the frame is drawn and the guide styled, pinned before it moves (#734)
    // -----------------------------------------------------------------------

    /** With the guide off, whatever stands in the opening is not marked: the mark is part of the guide. */
    @Test
    void withTheGuideOffABlockInTheOpeningIsNotMarked()
    {
        final Cell inTheWay = GateBlueprint.openingOf(standard,
            GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH)).get(0);
        place(inTheWay, Material.COBBLESTONE);

        GatePreviews.show(owner, standard, null);
        GatePreviews.tick();

        assertEquals(STANDARD_BLOCKS, spawned.size(), "only the gate itself is drawn");
        assertFalse(data.containsKey(Material.RED_STAINED_GLASS), "and no red glass was asked for");
    }

    /** Every display is lit to the full, or the preview goes dark in a shadow and in a cave. */
    @Test
    void everyDisplayIsDrawnAtFullBrightness()
    {
        GatePreviews.show(owner, standard, null);

        assertEquals(STANDARD_BLOCKS, spawned.size());
        for (final BlockDisplay display : spawned)
        {
            verify(display).setBrightness(argThat(b -> (b.getBlockLight() == 15) && (b.getSkyLight() == 15)));
        }
    }

    /** The box over the button is a responsive six-tenths of a block, centred on the cell. */
    @Test
    void theButtonsBoxIsAResponsiveSixTenthsOfABlockCentredOnItsCell()
    {
        final Cell button = standardLookingNorth().stream().filter(c -> c.part() == Part.BUTTON).findFirst()
            .orElseThrow();

        GatePreviews.show(owner, standard, null);

        final Interaction box = buttons.get(0);
        verify(box).setInteractionWidth(0.6f);
        verify(box).setInteractionHeight(0.6f);
        verify(box).setResponsive(true);
        final Location at = creation.places.get(creation.places.size() - 1);
        assertEquals(button.x() + 0.5, at.getX(), 1e-9);
        assertEquals(button.y() + 0.2, at.getY(), 1e-6, "a fifth of a block up, so a six-tenths box sits in the middle");
        assertEquals(button.z() + 0.5, at.getZ(), 1e-9);
    }

    /** A small display is centred in its cell and a wrong one grown evenly about it, not pushed to a corner. */
    @Test
    void aSmallDisplayIsCentredInItsCellAndAWrongOneGrownEvenlyAboutIt()
    {
        final List<Cell> cells = standardLookingNorth();
        GatePreviews.show(owner, standard, null);
        final BlockDisplay wrong = spawned.get(1);
        final BlockDisplay left = spawned.get(2);
        place(cells.get(1), Material.DIRT);

        GatePreviews.guide(owner);

        assertEquals(0.25f, translationOf(left), 1e-6f, "(1 - 0.5) / 2");
        assertEquals(-0.01f, translationOf(wrong), 1e-6f, "(1 - 1.02) / 2");
    }

    private static float translationOf(final BlockDisplay display)
    {
        final ArgumentCaptor<Transformation> drawn = ArgumentCaptor.forClass(Transformation.class);
        verify(display, Mockito.atLeastOnce()).setTransformation(drawn.capture());
        return drawn.getValue().getTranslation().x();
    }

    /**
     * A cell whose chunk is not loaded is not read, so the guide has nothing to say about it and
     * its display stands whole, where reading it as air would shrink it to a block still to place.
     */
    @Test
    void aChunkThatIsNotLoadedIsNotReadAndItsDisplaysAreDrawnWhole()
    {
        GatePreviews.show(owner, standard, null);
        final BlockDisplay left = spawned.get(2);
        GatePreviews.guide(owner);
        assertEquals(0.5f, scaleOf(left), 1e-6f);

        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        GatePreviews.tick();

        assertEquals(1.0f, scaleOf(left), 1e-6f);
    }

    /** A lit chevron of a gate with chevron blocks is that block switched on, not the light material. */
    @Test
    void aLitChevronBlockIsSwitchedOnRatherThanReplacedByTheLight()
    {
        final Lightable lamp = mock(Lightable.class);
        data.put(Material.REDSTONE_LAMP, lamp);
        final MaterialGroup atlantis = new MaterialGroup(
            "Atlantis", Material.OBSIDIAN, Material.WATER, Material.STONE, Material.GLOWSTONE, Material.OAK_WALL_SIGN,
            Material.REDSTONE_LAMP);
        GatePreviews.show(owner, standard, atlantis);
        final BlockDisplay chevron = ringDisplaysOfWave(1).get(0);

        GatePreviews.activate(owner);
        dialStep.run();

        verify(lamp).setLit(true);
        verify(chevron, times(2)).setBlock(lamp);
        verify(chevron, never()).setBlock(data.get(Material.GLOWSTONE));
    }

    /** The dial sign is turned to face the builder as the button is, when the sign can face that way. */
    @Test
    void theDialSignIsTurnedToFaceTheBuilderToo() throws Exception
    {
        final Stargate3DShape signDial = new Stargate3DShape(Files.readAllLines(
            Paths.get("src/test/resources/shapes/legacy/StandardSignDial.shape")).toArray(new String[0]));
        final Directional sign = mock(Directional.class);
        when(sign.getFaces()).thenReturn(Set.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST));
        GatePreviews.blockData = material -> (material == Material.OAK_WALL_SIGN) ? sign : mock(BlockData.class);

        GatePreviews.show(owner, signDial, null);

        verify(sign).setFacing(BlockFace.SOUTH);
    }

    /** A button that cannot face the builder's way is left as it is, rather than given a face it cannot hang on. */
    @Test
    void aButtonThatCannotFaceTheBuilderIsLeftAsItIs()
    {
        final Directional button = mock(Directional.class);
        when(button.getFaces()).thenReturn(Set.of(BlockFace.UP));
        GatePreviews.blockData = material -> (material == Material.STONE_BUTTON) ? button : mock(BlockData.class);

        GatePreviews.show(owner, standard, null);

        verify(button, never()).setFacing(any(BlockFace.class));
    }

    /** The last block a display was set to, or null if it never was. */
    private static BlockData lastShown(final BlockDisplay display)
    {
        final List<BlockData> shown = mockingDetails(display).getInvocations().stream()
            .filter(i -> i.getMethod().getName().equals("setBlock")).map(i -> i.<BlockData>getArgument(0)).toList();
        return shown.isEmpty() ? null : shown.get(shown.size() - 1);
    }

    /** Standard with some of its lines changed, as a shape. */
    private static Stargate3DShape standardWith(final UnaryOperator<String> change) throws Exception
    {
        return new Stargate3DShape(Files.readAllLines(Paths.get("src/test/resources/shapes/legacy/Standard.shape"))
            .stream().map(change).toList().toArray(new String[0]));
    }

    /**
     * A dial's sounds, in order: the activation, a chevron for each lock with its pitch climbing
     * through the sequence, the lock sound once with the last, and the kawoosh once as the wormhole
     * forms, as a real gate plays them.
     */
    @Test
    void aDialPlaysTheChevronsClimbingThenTheLockThenTheKawoosh()
    {
        GatePreviews.show(owner, standard, null);
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }

        final List<Invocation> played = mockingDetails(owner).getInvocations().stream()
            .filter(i -> i.getMethod().getName().equals("playSound") && (i.getArguments().length == 5)).toList();
        final int chevrons = preview.lastWave();
        final List<String> expected = new ArrayList<>();
        expected.add(ConfigManager.getGateSoundActivate());
        for (int n = 1; n <= chevrons; n++)
        {
            expected.add(ConfigManager.getGateSoundChevron());
        }
        expected.add(ConfigManager.getGateSoundLock());
        expected.add(ConfigManager.getGateSoundKawoosh());
        assertEquals(expected, played.stream().map(i -> i.<String>getArgument(1)).toList());

        final float size = GateSounds.sizePitch(GateSounds.scaleOf(standard));
        for (int n = 1; n <= chevrons; n++)
        {
            assertEquals(Sounds.clamp(GateSounds.chevronPitch(n, chevrons) * size), played.get(n).<Float>getArgument(4),
                1.0e-6f, "chevron " + n + " at its place in the climb");
        }
        assertEquals(Sounds.clamp(GateSounds.LOCK_PITCH * size), played.get(chevrons + 1).<Float>getArgument(4),
            1.0e-6f, "the lock");
        assertEquals(Sounds.clamp(GateSounds.KAWOOSH_PITCH * size), played.get(chevrons + 2).<Float>getArgument(4),
            1.0e-6f, "the kawoosh");
    }

    /**
     * A finished dial books nothing and has no task to cancel, and its woosh stage stands past
     * the last stage it played; each step has dropped the booking that ran it.
     */
    @Test
    void aFinishedDialHasNothingBookedAndItsWooshStagePastTheEnd()
    {
        GatePreviews.show(owner, standard, null);
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }

        assertNull(preview.dialling(), "the last step booked no more, and the one that ran it was dropped");
        assertEquals(6, preview.wooshStage(), "three steps out and three back, the stage one past the last");
        assertTrue(preview.open());
    }

    /**
     * With the ring turning, a chevron that has locked is followed a tick later by the next turn
     * rather than the chevron's interval: the turn is itself the wait.
     */
    @Test
    void aSpinningDialStartsTheNextTurnATickAfterALock()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, "PEGASUS");
        GatePreviews.show(owner, standard, null);
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        GatePreviews.activate(owner);
        final int ticks = standard.getShapeLightTicks();
        for (int step = 0; step <= ticks; step++)
        {
            dialStep.run();
        }

        assertEquals(1, preview.litWaves(), "the first chevron locked on this step");
        assertEquals(1L, dialDelays.get(ticks + 1), "the next turn follows a tick later, not " + ticks);
        assertNotEquals(1L, (long) ticks, "so the two readings differ");
    }

    /**
     * A shape with no top chevron has no ring to turn, so a server set to turn rings dials it like
     * any other: each step locks a chevron.
     */
    @Test
    void aShapeWithNoTopChevronDialsWithoutTurningWhateverTheServerIsSetTo() throws Exception
    {
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, "PEGASUS");
        final Stargate3DShape flat = standardWith(line -> line.replace("[S:L#7]", "[S]"));
        GatePreviews.show(owner, flat, null);
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        assertNull(preview.spin(), "nothing to turn");
        GatePreviews.activate(owner);

        dialStep.run();
        assertEquals(1, preview.litWaves());
        dialStep.run();
        assertEquals(2, preview.litWaves());
    }

    /**
     * A preview recoloured into a group that turns no ring part-way round a turn puts back what the
     * turn had lit, and the next chevron locks at once.
     */
    @Test
    void recolouringIntoAGroupThatTurnsNoneMidTurnPutsBackWhatTheTurnLit()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, "PEGASUS");
        GatePreviews.show(owner, standard, null);
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        GatePreviews.activate(owner);
        for (int step = 0; step < 3; step++)
        {
            dialStep.run();
        }
        final Set<Cell> lit = Set.copyOf(preview.spinCells());
        assertFalse(lit.isEmpty(), "the light is travelling");
        assertTrue(preview.spinTick() > 0);
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, false);

        dialStep.run();

        assertEquals(1, preview.litWaves(), "locked with no more turning");
        assertTrue(preview.spinCells().isEmpty());
        assertEquals(0, preview.spinTick(), "so a later turn would start from the start");
        for (final Cell cell : lit)
        {
            assertNotEquals(data.get(Material.GLOWSTONE), lastShown(spawned.get(standardLookingNorth().indexOf(cell))),
                "the cell the turn had lit is dark again");
        }
    }

    /** As the light moves on it leaves the cell it was in dark. */
    @Test
    void theRingsLightLeavesTheCellItHasMovedOffDark()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, "PEGASUS");
        final List<Cell> cells = standardLookingNorth();
        final DialSpin spin = DialSpin.of(cells, GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH));
        final Cell start = spin.path(1).get(0);
        GatePreviews.show(owner, standard, null);
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        GatePreviews.activate(owner);

        dialStep.run();
        assertEquals(data.get(Material.GLOWSTONE), lastShown(spawned.get(cells.indexOf(start))), "it starts lit");
        int moved = 0;
        while (preview.spinCells().contains(start) && (moved++ < standard.getShapeLightTicks()))
        {
            dialStep.run();
        }

        assertFalse(preview.spinCells().contains(start), "the light has moved on");
        assertNotEquals(data.get(Material.GLOWSTONE), lastShown(spawned.get(cells.indexOf(start))),
            "and left its first cell dark");
    }

    /**
     * Under TOP the top chevron rests lit after each lock but the last, so the one before the last
     * is still resting lit once it has locked.
     */
    @Test
    void theTopStaysLitAfterTheLockBeforeTheLast()
    {
        ConfigTestSupport.set(ConfigKeys.GATE_DIAL_SPIN, "TOP");
        final List<Cell> cells = standardLookingNorth();
        final DialSpin spin = DialSpin.of(cells, GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.NORTH));
        final List<Cell> path = spin.path(DialSpinPattern.TOP, 1);
        GatePreviews.show(owner, standard, null);
        final BlockDisplay top = spawned.get(cells.indexOf(path.get(path.size() - 1)));
        final GatePreview preview = GatePreviews.of(owner.getUniqueId()).get(0);
        GatePreviews.activate(owner);
        final int beforeLast = preview.lastWave() - 1;
        for (int step = 0; (step < 2000) && (preview.litWaves() < beforeLast); step++)
        {
            dialStep.run();
        }
        assertEquals(beforeLast, preview.litWaves());

        assertEquals(data.get(Material.GLOWSTONE), lastShown(top), "resting lit, not dark until the next turn");
    }

    /** A shape whose ticks are zero is booked a tick at a time, never at zero. */
    @Test
    void aShapeWithZeroTicksIsBookedATickAtATime() throws Exception
    {
        final Stargate3DShape quick = standardWith(line -> line.replace("LIGHT_TICKS = 10;", "LIGHT_TICKS = 0;")
            .replace("WOOSH_TICKS = 3;", "WOOSH_TICKS = 0;"));
        GatePreviews.show(owner, quick, null);
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }

        assertEquals(13, dialDelays.size());
        final long hold = Stargate.LAST_CHEVRON_PAUSE_TICKS;
        assertEquals(List.of(1L, 1L, 1L, 1L, 1L, 1L, 1L, hold, 1L, 1L, 1L, 1L, 1L), dialDelays,
            "every booking a tick at least, the hold after the last chevron as ever");
    }

    /** Whether a block change is the ice a see-through iris's sweep stands the wormhole in. */
    private boolean isIce(final BlockData sent)
    {
        return (sent == data.get(Material.BLUE_ICE)) || (sent == data.get(Material.PACKED_ICE));
    }

    /** Every block a viewer was sent since the invocations were last cleared, by position. */
    private static Map<List<Integer>, List<BlockData>> sentSince(final Player viewer)
    {
        final Map<List<Integer>, List<BlockData>> sent = new HashMap<>();
        mockingDetails(viewer).getInvocations().stream()
            .filter(i -> i.getMethod().getName().equals("sendBlockChange"))
            .filter(i -> i.getArguments().length == 2)
            .forEach(i ->
            {
                final Location at = i.getArgument(0);
                sent.computeIfAbsent(List.of(at.getBlockX(), at.getBlockY(), at.getBlockZ()), k -> new ArrayList<>())
                    .add(i.getArgument(1));
            });
        return sent;
    }

    /** Standard with its opening cut down to some cells of its middle row, the rest frame. */
    private static Stargate3DShape standardOpeningOf(final int cells) throws Exception
    {
        return standardWith(line ->
        {
            if (!line.contains("[P]"))
            {
                return line;
            }
            if (!line.startsWith("[S:L#5]"))
            {
                return line.replace("[P]", "[S]");
            }
            int kept = 0;
            String out = line;
            for (int at = out.indexOf("[P]"); at >= 0; at = out.indexOf("[P]", at + 3))
            {
                if (++kept > cells)
                {
                    out = out.substring(0, at) + "[S]" + out.substring(at + 3);
                }
            }
            return out;
        });
    }

    /**
     * An iris over a one-cell opening is instant, and over two cells it sweeps.
     *
     * <p>A sweep is a ring at a time; one cell has no rings to speak of, and the line is drawn at two.
     */
    @Test
    void anIrisOverAOneCellOpeningIsInstantAndOverATwoCellOneSweeps() throws Exception
    {
        GatePreviews.show(owner, standardOpeningOf(1), null);
        assertEquals(1, thePreview().opening().size(), "the fixture has one cell to sweep");
        GatePreviews.iris(owner);
        assertTrue(irisPending.isEmpty(), "one cell: nothing booked, the iris is shut at once");
        assertFalse(thePreview().sweeping());
        GatePreviews.clearAll(owner);

        GatePreviews.show(owner, standardOpeningOf(2), null);
        assertEquals(2, thePreview().opening().size(), "the fixture has two cells to sweep");
        GatePreviews.iris(owner);
        assertEquals(1, irisPending.size(), "two cells: a sweep, with its next step booked");
        assertTrue(thePreview().sweeping());
    }

    /**
     * An instant iris draws every ring of itself at once and takes them all away at once.
     *
     * <p>The sweep starts from what the iris was; the instant path has to set the set itself, or the
     * draw that follows draws what the iris was.
     */
    @Test
    void anInstantIrisDrawsAndTakesAwayTheWholeIrisAtOnce()
    {
        MaterialGroupRegistry.load(Map.of("Snap",
            Map.of("structure", "OBSIDIAN", "iris-animation", "instant")));
        GatePreviews.show(owner, standard, null);

        GatePreviews.iris(owner);

        assertTrue(irisPending.isEmpty(), "no sweep is booked");
        assertEquals(STANDARD_BLOCKS + STANDARD_OPENING, spawned.size(), "the whole iris is drawn");
        assertEquals(STANDARD_OPENING, countStanding(), "and stands");

        GatePreviews.iris(owner);

        assertTrue(irisPending.isEmpty());
        assertEquals(0, countStanding(), "opening it takes the whole iris away at once");
    }

    /**
     * Toggling the iris sets every standing display to what it should show now, sweep or instant.
     *
     * <p>A display's block is set once on spawning and again only when something restyles; a toggle
     * that skipped it would leave a display showing whatever it was last given.
     */
    @Test
    void togglingTheIrisRestylesTheStandingDisplaysWhicheverWayItCrosses()
    {
        GatePreviews.show(owner, standard, null);
        final BlockDisplay ring = spawned.get(0);

        clearInvocations(ring);
        GatePreviews.iris(owner);
        assertFalse(irisPending.isEmpty(), "the first toggle sweeps");
        verify(ring, atLeastOnce()).setBlock(any(BlockData.class));
        finishIrisSweep();

        MaterialGroupRegistry.load(Map.of("Snap",
            Map.of("structure", "OBSIDIAN", "iris-animation", "instant")));
        clearInvocations(ring);
        GatePreviews.iris(owner);
        assertTrue(irisPending.isEmpty(), "this one is instant");
        verify(ring, atLeastOnce()).setBlock(any(BlockData.class));
    }

    /**
     * A sweep called off leaves its own record of what each viewer holds, and the next sweep goes by it.
     *
     * <p>The ice a closing sweep stood behind the covered rings is only taken back by a sweep that
     * knows where it is. Replacing the record with what the viewer was last settled on lost it, and
     * the ice stayed on them for good.
     */
    @Test
    void aSweepCalledOffMidWayIsTakenBackFromByTheNext()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        stepIrisSweep(2);
        assertTrue(lastSentPerCellAlong(front, -1).values().stream().anyMatch(this::isIce),
            "ice stands behind the covered rings: the fixture is part way through");
        clearInvocations(front);

        GatePreviews.iris(owner);
        final Set<List<Integer>> ringKeys = new HashSet<>();
        openingCells().forEach(cell -> ringKeys.add(List.of(cell.x(), cell.y(), cell.z())));
        final long ringCellsResent = sentSince(front).keySet().stream().filter(ringKeys::contains).count();
        assertTrue(ringCellsResent < (ringKeys.size() / 2),
            "the first step goes by what the closing sweep drew, so it restores few of the ring cells: "
                + ringCellsResent + " of " + ringKeys.size());
        finishIrisSweep();

        final Map<List<Integer>, BlockData> behindTheRing = lastSentPerCellAlong(front, -1);
        assertFalse(behindTheRing.isEmpty(), "the opening sweep sent the cells the closing one stood the wormhole in");
        assertTrue(behindTheRing.values().stream().noneMatch(this::isIce),
            "and took the ice the closing one left");
    }

    /** What a sweep drew for a viewer is forgotten once it has settled, so the next starts from the layers. */
    @Test
    void aSweepThatSettlesForgetsWhatItDrewForTheViewer()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        stepIrisSweep(2);
        assertFalse(thePreview().sweepDrawn().isEmpty(), "part way through, it holds a record for the viewer");

        finishIrisSweep();

        assertFalse(thePreview().sweeping());
        assertTrue(thePreview().sweepDrawn().isEmpty(), "and none once it has settled");
    }

    /**
     * A viewer who walks round a preview and back mid-sweep has the wormhole behind the ring again.
     *
     * <p>The crossing is told apart from the last by the side it recorded. A move that did not record
     * the side it moved to compared the walk back against the side before the walk, found nothing
     * changed, and left the viewer with the wormhole where it was on the far side.
     */
    @Test
    void aViewerWhoWalksRoundMidSweepAndBackHasTheWormholeBehindAgain()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player walker = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        stepIrisSweep(2);
        assertFalse(irisPending.isEmpty(), "still sweeping");

        walkTo(walker, -4);
        assertTrue(lastSentPerCellAlong(walker, -1).values().stream().noneMatch(this::isIce),
            "from behind the wormhole keeps the ring");
        walkTo(walker, 4);

        assertTrue(lastSentPerCellAlong(walker, -1).values().stream().anyMatch(this::isIce),
            "and back in front the covered rings' wormhole is behind the gate again");
    }

    /** A sweep over a preview with no wormhole showing draws none for a viewer who walks round it. */
    @Test
    void aViewerWalkingRoundAClosedPreviewMidSweepIsSentNothing()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player walker = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        stepIrisSweep(2);
        assertFalse(irisPending.isEmpty(), "still sweeping");
        assertTrue(thePreview().sweeping());
        assertFalse(thePreview().open(), "with no wormhole showing");
        assertTrue(PreviewAudience.watching(owner, thePreview()).contains(walker), "and Fran watching it");
        clearInvocations(walker);

        walkTo(walker, -4);

        verify(walker, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /**
     * A wormhole first sent by a sweep is taken back when the gate is shut down.
     *
     * <p>Taking back only reaches cells recorded as sent. A dial that finished while the iris was
     * still sweeping sends its wormhole through the sweep, which has to record it as it does the
     * plain draw's.
     */
    @Test
    void aWormholeFirstSentMidSweepIsTakenBackWhenTheGateShutsDown()
    {
        GatePreviews.show(owner, standard, null);
        GatePreviews.iris(owner);
        assertFalse(irisPending.isEmpty(), "the iris is part way across");
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }
        assertTrue(thePreview().open(), "the dial opened it with the sweep still going");
        assertFalse(irisPending.isEmpty());
        assertTrue(lastSentPerCellAlong(owner, 0).values().stream().allMatch(d -> d == portalData()),
            "the wormhole was sent to the owner by the sweep");

        GatePreviews.activate(owner);

        assertFalse(thePreview().open());
        assertTrue(lastSentPerCellAlong(owner, 0).values().stream().noneMatch(d -> d == portalData()),
            "and the owner is shown what really stands there once it is shut");
    }

    /**
     * Shutting a gate down mid-sweep hands the viewer back what the sweep stood off the ring, and
     * the ring cells only once.
     */
    @Test
    void shuttingDownMidSweepHandsBackTheIceAndForgetsWhatTheSweepDrew()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        final Player behind = viewerAlong("Bea", -4);
        GatePreviews.iris(owner);
        stepIrisSweep(2);
        assertTrue(lastSentPerCellAlong(front, -1).values().stream().anyMatch(this::isIce), "ice stands for Fran");
        clearInvocations(behind);

        GatePreviews.activate(owner);

        assertFalse(thePreview().open(), "shut down");
        assertTrue(lastSentPerCellAlong(front, -1).values().stream().noneMatch(this::isIce),
            "Fran has the ice taken back");
        assertTrue(thePreview().sweepDrawn().isEmpty(), "and the sweep's record is gone");
        final Map<List<Integer>, List<BlockData>> sent = sentSince(behind);
        final BlockFace facing = previewFacing();
        for (final Cell cell : openingCells())
        {
            final List<Integer> key = List.of(cell.x(), cell.y(), cell.z());
            assertEquals(1, sent.getOrDefault(key, List.of()).size(),
                "Bea, whose wormhole never left the ring, has it restored once: " + key + " facing " + facing);
        }
    }

    /**
     * A palette change mid-sweep is sent again to the viewer in front, wormhole and all.
     *
     * <p>A step sends only what moved, so the redraw that follows a change has to put the whole
     * picture right: here the covered rings' wormholes behind the gate, which a client that lost
     * them would otherwise never be sent again.
     */
    @Test
    void aChangeMidSweepSendsTheViewerInFrontTheSweepsWholePictureAgain()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        stepIrisSweep(2);
        assertTrue(lastSentPerCellAlong(front, -1).values().stream().anyMatch(this::isIce), "the fixture is part way");
        clearInvocations(front);

        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.RED_STAINED_GLASS);

        assertTrue(lastSentPerCellAlong(front, -1).values().stream().anyMatch(this::isIce),
            "the covered rings' wormhole is sent again, behind the gate");
    }

    /**
     * A sweep that starts on an iris settled with nowhere beyond the ring for the wormhole starts
     * cleanly: those cells hold nothing off the ring, and the record of them is not asked for a block.
     */
    @Test
    void aSweepStartingOnAnIrisSettledWithNowhereBehindTheRingRunsToItsEnd()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final BlockFace facing = previewFacing();
        for (final Cell cell : openingCells())
        {
            standing.put(List.of(cell.x() - facing.getModX(), cell.y() - facing.getModY(), cell.z() - facing.getModZ()),
                Material.STONE);
        }
        final Player fran = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        assertFalse(thePreview().sweeping(), "settled shut");
        assertTrue(thePreview().sides().get(fran.getUniqueId()).stream().anyMatch(layer -> layer.horizon() == null),
            "and some cell has nowhere to stand its wormhole for Fran, or the test proves nothing");

        GatePreviews.iris(owner);
        finishIrisSweep();

        assertFalse(thePreview().sweeping(), "and the opening sweep ran to its end");
        assertTrue(thePreview().sweepDrawn().isEmpty());
    }

    /** Calling a sweep off twice drops its booking once: the first took it out of the register. */
    @Test
    void callingASweepOffTwiceCancelsItsBookingOnce()
    {
        watchTheSweep();
        GatePreviews.show(owner, standard, null);
        GatePreviews.iris(owner);
        stepIrisSweep(1);
        final BukkitTask booked = irisTasks.get(irisTasks.size() - 1);

        PreviewIrisSweep.cancelIrisSweep(thePreview());
        PreviewIrisSweep.cancelIrisSweep(thePreview());

        verify(booked, times(1)).cancel();
    }

    /** Puts the owner on the server's list of players, which is where the horizon tick looks. */
    private void ownerIsOnTheServer()
    {
        final Server server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPlayer(owner.getUniqueId())).thenReturn(owner);
    }

    /** Where the given number of blocks along the facing from the opening is, for a step to end at. */
    private Location alongTheFacing(final int steps)
    {
        final Cell cell = openingCells().get(0);
        final BlockFace facing = previewFacing();
        return new Location(world, cell.x() + (steps * facing.getModX()) + 0.5,
            cell.y() + (steps * facing.getModY()), cell.z() + (steps * facing.getModZ()) + 0.5);
    }

    /**
     * The horizon tick moves a see-through iris's stand-in wormhole for the viewer in front.
     *
     * <p>Nothing else redraws it between the sweep and the next full draw, so a viewer in front
     * of a glass iris was sent the ice once and then left to whatever the client made of it.
     */
    @Test
    void theHorizonTickRedrawsTheStandInWormholeForAViewerInFront()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        ownerIsOnTheServer();
        clearInvocations(front);

        GatePreviews.tickHorizon();

        assertTrue(isIce(lastSentAlong(front, -1)), "the ice is sent again, a block behind the ring");
    }

    /**
     * ...and a viewer behind has the wormhole in the ring, which the iris does not hide for them.
     */
    @Test
    void theHorizonTickSendsAViewerBehindNothing()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player behind = viewerAlong("Bea", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        ownerIsOnTheServer();
        clearInvocations(behind);

        GatePreviews.tickHorizon();

        verify(behind, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /** An opaque iris hides the liquid without help, so there is nothing for the tick to move. */
    @Test
    void theHorizonTickLeavesAnOpaqueIrisAlone()
    {
        openThePreview();
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        ownerIsOnTheServer();
        clearInvocations(front);

        GatePreviews.tickHorizon();

        verify(front, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /**
     * A preview that has stopped being stacked is left alone, though a viewer still has a side.
     *
     * <p>An opening sweep keeps each viewer's recorded side until it settles, so the tick would
     * find layers to redraw. The sweep is painting the wormhole itself by then.
     */
    @Test
    void theHorizonTickLeavesAPreviewAloneWhileItsIrisIsSweepingOpen()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        GatePreviews.iris(owner);
        assertTrue(thePreview().sweeping(), "the opening sweep is still running");
        assertNotNull(thePreview().sides().get(front.getUniqueId()), "and Fran still has a side");
        ownerIsOnTheServer();
        clearInvocations(front);

        GatePreviews.tickHorizon();

        verify(front, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /** An owner who is off the server has nothing to redraw for, and the tick does not trip on it. */
    @Test
    void theHorizonTickSkipsAnOwnerWhoIsOffline()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        final Server server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        clearInvocations(front);

        GatePreviews.tickHorizon();

        verify(front, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /** A preview faces a way, and only one standing upright has an in front and a behind. */
    @Test
    void onlyAnUprightPreviewHasAnInFrontAndABehind()
    {
        assertTrue(uprightFacing(BlockFace.NORTH));
        assertFalse(uprightFacing(BlockFace.UP), "a flat one faces up");
        assertFalse(uprightFacing(BlockFace.DOWN), "or down");
        assertFalse(uprightFacing(null), "or nowhere");
    }

    private static boolean uprightFacing(final BlockFace facing)
    {
        final GatePreview preview = mock(GatePreview.class);
        final GateGrid grid = mock(GateGrid.class);
        when(preview.grid()).thenReturn(grid);
        when(grid.facing()).thenReturn(facing);
        return PreviewLayers.upright(preview);
    }

    /** The viewer in front is shown the ring's iris and not the one beyond it. */
    @Test
    void aViewerInFrontIsShownTheIrisInTheRingAndNotTheOneBeyondIt()
    {
        openThePreview();
        final Player front = viewerAlong("Fran", 4);

        GatePreviews.iris(owner);
        finishIrisSweep();
        clearInvocations(front);

        GatePreviews.draw(owner, thePreview());

        final Cell cell = openingCells().get(0);
        verify(front, atLeastOnce()).showEntity(plugin, displayAt(cell, 0));
        verify(front, atLeastOnce()).hideEntity(plugin, displayAt(cell, 1));
    }

    /** A stacked draw says nothing in the log while the log is not asking for it. */
    @Test
    void aStackedDrawSaysNothingInTheLogWhileTheLogIsNotAskingForIt()
    {
        openThePreview();

        GatePreviews.iris(owner);
        finishIrisSweep();

        verify(plugin, never()).prettyLog(any(Level.class), contains("Preview layers:"));
    }

    /** Closing the wormhole under an iris that stays shut puts the viewer behind back on the ring's set. */
    @Test
    void closingTheWormholeUnderAShutIrisGivesAViewerBehindTheRingsIrisAgain()
    {
        openThePreview();
        final Player behind = viewerAlong("Bea", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        assertNotNull(thePreview().sides().get(behind.getUniqueId()), "stacked, so Bea has a side");
        clearInvocations(behind);

        GatePreviews.activate(owner);

        assertFalse(thePreview().open(), "the wormhole is closed");
        assertNull(thePreview().sides().get(behind.getUniqueId()), "and nobody's side is kept");
        final Cell cell = openingCells().get(0);
        verify(behind, atLeastOnce()).showEntity(plugin, displayAt(cell, 0));
        assertTrue(handBacksAlong(behind, 1) > 0, "and the cells either side of the ring go back");
    }

    /** ...and the one in front has the cell behind the ring handed back, where their wormhole was. */
    @Test
    void closingTheWormholeUnderAShutIrisHandsBackWhereTheViewerInFrontHadIt()
    {
        openThePreview();
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        clearInvocations(front);

        GatePreviews.activate(owner);

        assertTrue(handBacksAlong(front, -1) > 0);
    }

    /** Clearing a preview with nothing loaded does not read the world to hand anything back. */
    @Test
    void clearingAStackedPreviewInAnUnloadedChunkReadsNothingBack()
    {
        openThePreview();
        final Player behind = viewerAlong("Bea", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        clearInvocations(behind);

        GatePreviews.clearAll(owner);

        verify(behind, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /** With the chunk gone, nothing is free to stand a layer in, so every wormhole keeps its ring. */
    @Test
    void aViewerWhoStepsWhileTheChunkIsUnloadedHasNowhereToStandALayer()
    {
        openThePreview();
        final Player front = viewerAlong("Fran", 4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);

        GatePreviews.moved(front, alongTheFacing(5));

        final List<Cell> opening = thePreview().opening();
        final List<IrisLayering.Placement> layers = thePreview().sides().get(front.getUniqueId());
        for (int i = 0; i < opening.size(); i++)
        {
            assertTrue((layers.get(i).horizon() == null) || layers.get(i).horizon().equals(PreviewLayers.at(opening.get(i))),
                "cell " + i + " has no layer beyond the ring");
        }
    }

    /** The far iris is taken down where something now stands in its cell. */
    @Test
    void aFarIrisThatCanNoLongerStandIsTakenDown()
    {
        openThePreview();
        GatePreviews.iris(owner);
        finishIrisSweep();
        final GatePreview preview = thePreview();
        assertNotNull(preview.beyondDisplays().get(0), "stacked, so the far iris stands");
        final Cell cell = preview.opening().get(0);
        final IrisLayering.At beyond = PreviewLayers.at(cell).moved(previewFacing(), 1);
        standing.put(List.of(beyond.x(), beyond.y(), beyond.z()), Material.STONE);

        GatePreviews.draw(owner, preview);

        assertNull(preview.beyondDisplays().get(0), "the cell beyond is taken");
    }

    /** A step that ends where the viewer already is changes nothing for them. */
    @Test
    void aStepThatLeavesTheSameSideSendsTheViewerNothingMore()
    {
        openThePreview();
        final Player walker = viewerAlong("Wes", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        GatePreviews.moved(walker, alongTheFacing(4));
        clearInvocations(walker);

        GatePreviews.moved(walker, alongTheFacing(4));

        verify(walker, never()).sendBlockChange(any(Location.class), any(BlockData.class));
        verify(walker, never()).showEntity(eq(plugin), any(BlockDisplay.class));
    }

    /** Walking round to the front swaps which iris the viewer is shown. */
    @Test
    void walkingRoundToTheFrontSwapsWhichIrisTheViewerIsShown()
    {
        openThePreview();
        final Player walker = viewerAlong("Wes", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        clearInvocations(walker);

        GatePreviews.moved(walker, alongTheFacing(4));

        final Cell cell = openingCells().get(0);
        verify(walker, atLeastOnce()).showEntity(plugin, displayAt(cell, 0));
        verify(walker, atLeastOnce()).hideEntity(plugin, displayAt(cell, 1));
    }

    /** A preview that is not stacked has no sides to restack, whatever way somebody walks. */
    @Test
    void walkingRoundAPreviewThatIsNotStackedSendsNothing()
    {
        openThePreview();
        final Player walker = viewerAlong("Wes", -4);
        clearInvocations(walker);

        GatePreviews.moved(walker, alongTheFacing(4));

        verify(walker, never()).sendBlockChange(any(Location.class), any(BlockData.class));
        verify(walker, never()).showEntity(eq(plugin), any(BlockDisplay.class));
    }

    /** A viewer in another world is not redrawn for a step the preview's world did not see. */
    @Test
    void aViewerInAnotherWorldIsNotRestackedByAStep()
    {
        openThePreview();
        final Player walker = viewerAlong("Wes", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        final World elsewhere = mock(World.class);
        when(walker.getWorld()).thenReturn(elsewhere);
        clearInvocations(walker);

        GatePreviews.moved(walker, alongTheFacing(4));

        verify(walker, never()).sendBlockChange(any(Location.class), any(BlockData.class));
        verify(walker, never()).showEntity(eq(plugin), any(BlockDisplay.class));
    }

    /**
     * ...nor is one mid-sweep.
     *
     * <p>A see-through iris, because an opaque one has nothing to redraw for a step and the guard
     * would never be reached. The control walker in the preview's own world is sent the swept
     * picture for the same step, so the silence is the world and not a quiet fixture.
     */
    @Test
    void aViewerInAnotherWorldIsNotResweptByAStep()
    {
        openThePreview();
        GatePreviews.material(owner, GateBlueprint.Role.IRIS, Material.YELLOW_STAINED_GLASS);
        final Player away = viewerAlong("Ava", 4);
        final Player here = viewerAlong("Hal", 4);
        GatePreviews.iris(owner);
        for (int step = 0; (step < 2) && !irisPending.isEmpty(); step++)
        {
            final Integer id = irisPending.keySet().iterator().next();
            irisPending.remove(id).run();
        }
        assertTrue(thePreview().sweeping(), "still sweeping");
        final World elsewhere = mock(World.class);
        when(away.getWorld()).thenReturn(elsewhere);
        clearInvocations(away, here);

        GatePreviews.moved(here, alongTheFacing(-4));
        GatePreviews.moved(away, alongTheFacing(-4));

        verify(here, atLeastOnce()).sendBlockChange(any(Location.class), any(BlockData.class));
        verify(away, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /**
     * A wormhole dialled open behind a shut iris is taken back from a viewer behind on shutdown.
     *
     * <p>The draw that opens it is stacked from the start, so the ring send that normally records
     * the opening's cells as sent never runs, and the stacked draw's own record is the only one.
     * Without it the shutdown skips every ring cell and leaves the viewer behind the gate with
     * water in the ring.
     */
    @Test
    void aWormholeDialledOpenBehindAShutIrisIsTakenBackFromAViewerBehindOnShutdown()
    {
        GatePreviews.show(owner, standard, null);
        final Player behind = viewerAlong("Bea", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        GatePreviews.activate(owner);
        for (int step = 0; step < 13; step++)
        {
            dialStep.run();
        }
        assertTrue(thePreview().open(), "dialled open");
        assertTrue(wormholeSendsAlong(behind, 0) > 0, "and the wormhole is in the ring for Bea");
        clearInvocations(behind);

        GatePreviews.activate(owner);

        assertTrue(handBacksAlong(behind, 0) > 0, "the ring is handed back, not left holding water");
    }

    /** A player who has gone offline is not redrawn for. */
    @Test
    void aStepByAPlayerWhoIsOfflineRedrawsNothing()
    {
        openThePreview();
        final Player walker = viewerAlong("Wes", -4);
        GatePreviews.iris(owner);
        finishIrisSweep();
        when(walker.isOnline()).thenReturn(false);
        clearInvocations(walker);

        GatePreviews.moved(walker, alongTheFacing(4));

        verify(walker, never()).sendBlockChange(any(Location.class), any(BlockData.class));
    }

    /**
     * A viewer off to one side, looking past the blocks round the ring, still has the layers.
     *
     * <p>The frame counts as cover, not just the opening: counting only the opening took the
     * layers away from anyone not square in front of a big gate. From four blocks out and six
     * across, the sight line to the far layer crosses the plane on the frame.
     */
    @Test
    void aViewerOffToTheSideStillLooksPastTheFrameAndHasTheirLayers()
    {
        openThePreview();
        final Player aside = viewerAside("Ana", 4, 6);

        GatePreviews.iris(owner);
        finishIrisSweep();

        assertTrue(wormholeSendsAlong(aside, -1) > 0, "the wormhole is a block behind the ring for them");
    }

    /**
     * A version 3 ring and its DHD are built as one: the ring's frame, the DHD's frame and then the button,
     * the opening left empty, and the gate found from the button, with the ring as the shape asked.
     */
    @Test
    void placingARingBuildsItsFrameAndItsDhdAndFindsTheGateFromTheButton()
    {
        obsidianFramesAreFindable();
        final Stargate gate = mock(Stargate.class);
        final List<Object[]> ringSearches = new ArrayList<>();
        GatePreviews.ringDetector = (button, facing, ringShape, frame, dhdType, ringFacing) ->
        {
            ringSearches.add(new Object[] { button, facing, ringShape, frame, dhdType, ringFacing });
            return new com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.Outcome(gate, null);
        };
        final com.wormhole_xtreme.wormhole.model.RingShape ring = new com.wormhole_xtreme.wormhole.model.RingShape(new String[] {
            "Name=Ring5", "Version=3", "GateShape=", "",
            "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""});
        final com.wormhole_xtreme.wormhole.model.DhdShape dhd = new com.wormhole_xtreme.wormhole.model.DhdShape(new String[] {
            "Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"});
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.NORTH, 4).orElseThrow();
        final List<Cell> cells = GateBlueprint.of(ring, at.ring(), dhd, at.dhd());

        final GatePreviews.Placed placed = GatePreviews.placeRingAt(world, ring, dhd, null, at);

        assertEquals(GatePreviews.Outcome.PLACED, placed.outcome());
        assertEquals(gate, placed.gate());
        assertEquals(cells.stream().map(c -> List.of(c.x(), c.y(), c.z())).toList(), written,
            "the ring's frame, the DHD's holder and then the button");
        for (final Cell cell : cells)
        {
            assertEquals((cell.part() == Part.BUTTON) ? Material.STONE_BUTTON : Material.OBSIDIAN,
                standing.get(List.of(cell.x(), cell.y(), cell.z())), cell.toString());
        }
        assertEquals(0, detected.size(), "a ring is not looked for by the version 2 detector");
        assertEquals(1, ringSearches.size());
        assertEquals("Plain", ringSearches.get(0)[4], "the DHD type that was placed is the one looked for");
        assertEquals(at.ring().facing(), ringSearches.get(0)[5], "and the facing it was placed with decides");
        assertEquals(placed.button(), ringSearches.get(0)[0]);
        assertEquals(at.ring().facing(), ringSearches.get(0)[1], "the button faces the way the ring does");
        assertEquals(ring, ringSearches.get(0)[2]);
        assertEquals(cells.stream().filter(c -> !c.dhd() && c.part() == Part.FRAME)
            .map(c -> c.x() + "," + c.y() + "," + c.z()).collect(java.util.stream.Collectors.toSet()), ringSearches.get(0)[3],
            "asked for exactly the frame that was placed");
        assertTrue(spawned.isEmpty(), "nothing drawn");
    }

    private static final String[] E2E_RING = {
        "Name=Ring5", "Version=3", "GateShape=", "",
        "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", "",
        "Layer#2=", "[I][I][I][I][I]", "[I][I:W#1][I:W#1][I:W#1][I]", "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I:W#1][I:W#1][I:W#1][I]", "[I][I][I][I][I]", ""};

    /** A ring three layers deep, the third a frame-only layer, which no DHD guess may take for its own. */
    private static final String[] E2E_DEEP = {
        "Name=Deep", "Version=3", "GateShape=", "",
        "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", "",
        "Layer#2=", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "",
        "Layer#3=", "[S][S][S][S][S]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", ""};

    /** Lit cells ([S:L#n]) built in the chevron material the ring pins. */
    private static final String[] E2E_LIT = {
        "Name=Lit", "Version=3", "CHEVRON_MATERIAL=REDSTONE_LAMP", "GateShape=", "",
        "Layer#1=", "[S][S:L#1][S][S:L#2][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""};

    /** A ring that says its DHD stands at a corner of its own plane, so either facing sees the DHD beside it. */
    private static final String[] E2E_ROUND = {
        "Name=Round", "Version=3", "GateShape=", "",
        "Layer#1=", "[I:DHD][S][S][S][I]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[I][S][S:EP][S][I]", ""};

    private static final String[] E2E_PLAIN = {"Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"};

    private static final String[] E2E_SIGN = {"Name=Sign", "Version=3", "Type=DHD", "Layer#1=", "[S:D]", "[S:A]"};

    private void loadVersionThree() throws Exception
    {
        final java.io.File dir = java.nio.file.Files.createTempDirectory("v3place").toFile();
        final java.io.File rings = new java.io.File(dir, "gate");
        final java.io.File dhds = new java.io.File(dir, "dhd");
        org.junit.jupiter.api.Assertions.assertTrue(rings.mkdirs() && dhds.mkdirs());
        java.nio.file.Files.write(new java.io.File(rings, "Ring5.shape").toPath(), List.of(E2E_RING));
        java.nio.file.Files.write(new java.io.File(rings, "Deep.shape").toPath(), List.of(E2E_DEEP));
        java.nio.file.Files.write(new java.io.File(rings, "Lit.shape").toPath(), List.of(E2E_LIT));
        java.nio.file.Files.write(new java.io.File(rings, "Round.shape").toPath(), List.of(E2E_ROUND));
        java.nio.file.Files.write(new java.io.File(dhds, "Plain.shape").toPath(), List.of(E2E_PLAIN));
        java.nio.file.Files.write(new java.io.File(dhds, "Sign.shape").toPath(), List.of(E2E_SIGN));
        com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.load(rings, dhds);
        final Switch wall = mock(Switch.class);
        when(wall.getAttachedFace()).thenReturn(FaceAttachable.AttachedFace.WALL);
        when(wall.getFaces()).thenReturn(Set.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST));
        data.put(Material.STONE_BUTTON, wall);
        // A search reads tens of thousands of blocks, and a Mockito mock for each is far too slow: these tests
        // read the world through light blocks that answer from the same map.
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv ->
            lightBlock(world, inv.getArgument(0, Integer.class), inv.getArgument(1, Integer.class), inv.getArgument(2, Integer.class)));
    }

    /**
     * A world that answers from the same map without recording: a plain mock records every call it takes, and a search
     * makes hundreds of thousands, which a static seam then keeps alive for the rest of the run.
     */
    private World lightWorld()
    {
        final WorldBorder border = mock(WorldBorder.class);
        when(border.isInside(any(Location.class))).thenReturn(true);
        // stubOnly: nothing is recorded, so a search's hundreds of thousands of calls are not kept alive.
        return mock(World.class, org.mockito.Mockito.withSettings().stubOnly().defaultAnswer(call ->
        {
            final Object[] args = call.getArguments();
            return switch (call.getMethod().getName())
            {
                case "getBlockAt" -> lightBlock((World) call.getMock(), (Integer) args[0], (Integer) args[1], (Integer) args[2]);
                case "isChunkLoaded" -> true;
                case "getMinHeight" -> -64;
                case "getMaxHeight" -> 320;
                case "getWorldBorder" -> border;
                case "getName" -> "light";
                default -> null;
            };
        }));
    }

    private Block lightBlock(final World in, final int x, final int y, final int z)
    {
        final List<Integer> at = List.of(x, y, z);
        return (Block) java.lang.reflect.Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[] {Block.class},
            (proxy, method, args) -> switch (method.getName())
            {
                case "getX" -> x;
                case "getY" -> y;
                case "getZ" -> z;
                case "getWorld" -> in;
                case "getLocation" -> new Location(in, x, y, z);
                case "getType" -> standing.getOrDefault(at, Material.AIR);
                case "getBlockData" -> GatePreviews.blockData.apply(standing.getOrDefault(at, Material.AIR));
                case "setBlockData" ->
                {
                    if (failWrites.contains(written.size() + 1))
                    {
                        written.add(at);
                        throw failWriteWith;
                    }
                    data.forEach((material, shown) ->
                    {
                        if (shown == args[0])
                        {
                            standing.put(at, material);
                        }
                    });
                    written.add(at);
                    yield null;
                }
                case "getRelative" ->
                {
                    final BlockFace face = (BlockFace) args[0];
                    yield in.getBlockAt(x + face.getModX(), y + face.getModY(), z + face.getModZ());
                }
                case "hashCode" -> at.hashCode();
                case "equals" -> args[0] instanceof Block other && other.getX() == x && other.getY() == y && other.getZ() == z;
                case "toString" -> "Block" + at;
                default -> null;
            });
    }

    /**
     * Each ring, with each DHD type, facing each way, is placed for real and found again by the real detector:
     * the frame (every layer of it), the DHD's holder, the button and, for a sign type, the sign.
     */
    @Test
    void everyRingWithEveryDhdTypeFacingEveryWayIsPlacedAndFoundByTheRealDetector() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        final World light = lightWorld();
        final Switch wall = (Switch) data.get(Material.STONE_BUTTON);
        final org.bukkit.block.data.type.WallSign signData = mock(org.bukkit.block.data.type.WallSign.class);
        when(signData.getFaces()).thenReturn(Set.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST));
        data.put(GateBlueprint.Palette.of(com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5"), null).sign(),
            signData);
        for (final String ringName : new String[] {"Ring5", "Deep", "Lit"})
        {
            for (final String dhdName : new String[] {"Plain", "Sign"})
            {
                for (final BlockFace looking : new BlockFace[] {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST})
                {
                    standing.clear();
                    written.clear();
                    final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get(ringName);
                    final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get(dhdName);
                    final String what = ringName + " + " + dhdName + " looking " + looking;
                    final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, looking, 4).orElseThrow();

                    final GatePreviews.Placed placed = GatePreviews.placeRingAt(light, ring, dhd, null, at);

                    assertEquals(GatePreviews.Outcome.PLACED, placed.outcome(), what);
                    assertEquals(dhdName, placed.gate().getDhdType(), what);
                    assertEquals(ringName, placed.gate().getGateShapeName(), what);
                    assertEquals(GateBlueprint.of(ring, at.ring()).stream().filter(c -> c.part() == Part.FRAME || c.part() == Part.CHEVRON).count(),
                        placed.gate().getGateStructureBlocks().size(), what + ": the whole frame, every layer");
                    // The button, and a sign DHD's sign, are turned to face the way the ring does: the proxy world does
                    // not read facing back, so the data they were given is checked.
                    verify(wall, Mockito.atLeastOnce()).setFacing(at.ring().facing());
                    if ("Sign".equals(dhdName))
                    {
                        verify(signData, Mockito.atLeastOnce()).setFacing(at.ring().facing());
                    }
                    if ("Lit".equals(ringName))
                    {
                        assertTrue(standing.containsValue(Material.REDSTONE_LAMP), what + ": the lit cells were built as chevrons");
                    }
                }
            }
        }
    }

    /** A ring whose DHD stands in its own plane faces the way it was placed, which no frame can tell. */
    @Test
    void aDhdInTheRingsOwnPlaneFindsTheFacingTheRingWasPlacedWith() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Round");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final World light = lightWorld();
        for (final BlockFace looking : new BlockFace[] {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST})
        {
            standing.clear();
            final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, looking, 4).orElseThrow();
            final GatePreviews.Placed placed = GatePreviews.placeRingAt(light, ring, dhd, null, at);
            assertEquals(GatePreviews.Outcome.PLACED, placed.outcome(), looking.toString());
            assertEquals(at.ring().facing(), placed.gate().getGateFacing(), looking.toString());
        }
    }

    /** A detector that throws leaves nothing behind. */
    @Test
    void aSearchThatThrowsStillPutsTheRingBack() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        GatePreviews.ringDetector = (button, facing, ringShape, frame, dhdType, ringFacing) ->
        {
            throw new IllegalStateException("the search broke");
        };
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> GatePreviews.placeRingAt(world, ring, dhd, null, at));

        assertFalse(written.isEmpty());
        assertTrue(standing.values().stream().allMatch(m -> m == Material.AIR), "every block is air again: " + standing);
    }

    /** The numbers of the block writes that throw, counting every write, and what each throws. */
    private final Set<Integer> failWrites = new java.util.HashSet<>();
    private Throwable failWriteWith = new IllegalStateException("this block could not be written");

    /** Something that throws while the ring is being built, not only while it is searched for, leaves nothing standing. */
    @Test
    void aFailureWhileBuildingTheRingPutsBackWhatWasAlreadyPlaced() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        final World light = lightWorld();
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();
        failWrites.add(5);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> GatePreviews.placeRingAt(light, ring, dhd, null, at));

        assertTrue(written.size() > 5, "blocks were placed before it failed, and taken back after");
        assertTrue(standing.values().stream().allMatch(m -> m == Material.AIR), "and all are air again: " + standing);
    }

    /** An undo step that throws does not stop the steps after it from running, and is reported once they have. */
    @Test
    void anUndoStepThatThrowsDoesNotStopTheOthers() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        GatePreviews.ringDetector = (button, facing, ringShape, frame, dhdType, ringFacing) ->
            new com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.Outcome(null, null);
        final World light = lightWorld();
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();
        // The placing writes every block once; the second write after that is the second undo step's.
        failWrites.add(GateBlueprint.of(ring, at.ring(), dhd, at.dhd()).size() + 2);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> GatePreviews.placeRingAt(light, ring, dhd, null, at));

        assertEquals(1, standing.values().stream().filter(m -> m != Material.AIR).count(),
            "only the block whose own step failed is left: " + standing);
    }

    /** A great many undo steps are run by a loop, not a recursion that could overflow the stack with blocks still standing. */
    @Test
    void aGreatManyUndoStepsAreAllRunWithoutDeepRecursion()
    {
        final int steps = 200_000;
        final int[] ran = {0};
        final List<Runnable> undo = new ArrayList<>();
        for (int i = 0; i < steps; i++)
        {
            final int n = i;
            undo.add(() ->
            {
                ran[0]++;
                if (n == 1_000 || n == 150_000)
                {
                    throw new IllegalStateException("step " + n);
                }
            });
        }

        final IllegalStateException thrown = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> PreviewPlacer.takeBack(undo, null, true));

        assertEquals(steps, ran[0], "every step ran");
        assertEquals("step 150000", thrown.getMessage(), "the first failure (steps run last first) is the one thrown");
        assertEquals(1, thrown.getSuppressed().length);
    }

    /** An Error from an undo step is not swallowed, and the steps after it still run. */
    @Test
    void anErrorFromAnUndoStepStillPropagatesAfterTheOtherStepsRun() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        GatePreviews.ringDetector = (button, facing, ringShape, frame, dhdType, ringFacing) ->
            new com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.Outcome(null, null);
        final World light = lightWorld();
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();
        failWriteWith = new AssertionError("an undo step failed hard");
        failWrites.add(GateBlueprint.of(ring, at.ring(), dhd, at.dhd()).size() + 2);

        final AssertionError thrown = org.junit.jupiter.api.Assertions.assertThrows(AssertionError.class,
            () -> GatePreviews.placeRingAt(light, ring, dhd, null, at));

        assertSame(failWriteWith, thrown);
        assertEquals(1, standing.values().stream().filter(m -> m != Material.AIR).count(),
            "the steps after the one that failed still ran: " + standing);
    }

    /** An undo step that throws the very exception already in flight does not stop the loop. */
    @Test
    void anUndoStepThrowingTheExceptionAlreadyInFlightDoesNotStopTheLoop() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        final World light = lightWorld();
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();
        // The fifth write fails and so does the seventh, which is an undo step: with the same exception.
        failWrites.add(5);
        failWrites.add(7);

        final IllegalStateException thrown = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> GatePreviews.placeRingAt(light, ring, dhd, null, at));

        assertSame(failWriteWith, thrown);
        assertEquals(1, standing.values().stream().filter(m -> m != Material.AIR).count(),
            "all the other steps ran: " + standing);
    }

    /** A ring over a gate with no button is taken back, not left standing as stray blocks. */
    @Test
    void aRingOverAGateWithNoButtonIsTakenBack() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        final World light = lightWorld();
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();
        final List<Cell> cells = new ArrayList<>(GateBlueprint.of(ring, at.ring(), dhd, at.dhd()));
        cells.removeIf(c -> c.part() == Part.BUTTON);
        final GatePreview preview = new GatePreview(light, ring, at.ring(), Palette.of(ring, null), cells,
            GateBlueprint.openingOf(ring, at.ring()), GateBlueprint.wooshOf(ring, at.ring()));
        preview.dhdType(dhd.getName());
        final var first = cells.get(0);
        final Stargate there = mock(Stargate.class);
        GatePreviews.occupied = (w, x, y, z) -> x == first.x() && y == first.y() && z == first.z();
        GatePreviews.gateAt = (w, x, y, z) -> there;

        final GatePreviews.Placed placed = PreviewPlacer.place(preview, true);

        assertEquals(GatePreviews.Outcome.NOT_FOUND, placed.outcome());
        assertFalse(written.isEmpty(), "blocks were placed");
        assertTrue(standing.values().stream().allMatch(m -> m == Material.AIR), "and taken back: " + standing);
    }

    /** What was placed and taken back is told to CoreProtect as a removal, and what stood there as a placement. */
    @Test
    void takingTheRingBackIsLoggedToCoreProtect() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        GatePreviews.ringDetector = (button, facing, ringShape, frame, dhdType, ringFacing) ->
            new com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.Outcome(null, null);
        ConfigTestSupport.set(ConfigKeys.COREPROTECT_ENABLED, true);
        final List<String> logged = new ArrayList<>();
        com.wormhole_xtreme.wormhole.plugin.CoreProtectLog.setSinkForTest(
            (placed, user, at, type, blockData) -> logged.add((placed ? "placed " : "removed ") + type));
        try
        {
            final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
            final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
            final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();

            GatePreviews.placeRingAt(lightWorld(), ring, dhd, null, at);

            final long removedCount = logged.stream().filter(l -> l.startsWith("removed")).count();
            assertEquals(GateBlueprint.of(ring, at.ring(), dhd, at.dhd()).size(), removedCount,
                "every block that was placed is logged as removed: " + logged);
        }
        finally
        {
            com.wormhole_xtreme.wormhole.plugin.CoreProtectLog.setSinkForTest(null);
        }
    }

    /** A ring that was built and not found is put back as it was. */
    @Test
    void aRingThatIsNotFoundAfterBuildingIsRemovedAgain() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        GatePreviews.ringDetector = (button, facing, ringShape, frame, dhdType, ringFacing) ->
            new com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.Outcome(null, null);
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();

        final GatePreviews.Placed placed = GatePreviews.placeRingAt(world, ring, dhd, null, at);

        assertEquals(GatePreviews.Outcome.NOT_FOUND, placed.outcome());
        assertFalse(written.isEmpty(), "blocks were placed");
        assertTrue(standing.values().stream().allMatch(m -> m == Material.AIR), "and every one is air again: " + standing);
    }

    /** A ring with lit cells in the chevron material, built and not found, leaves every block as it was. */
    @Test
    void aLitRingThatIsNotFoundAfterBuildingIsTakenBackExactly() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        GatePreviews.ringDetector = (button, facing, ringShape, frame, dhdType, ringFacing) ->
            new com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.Outcome(null, null);
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Lit");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();

        final GatePreviews.Placed placed = GatePreviews.placeRingAt(world, ring, dhd, null, at);

        assertEquals(GatePreviews.Outcome.NOT_FOUND, placed.outcome());
        assertFalse(written.isEmpty(), "blocks were placed");
        assertTrue(standing.values().stream().allMatch(m -> m == Material.AIR), "and all of it is air again: " + standing);
    }

    /** What the detector says about ambiguity is kept, not thrown away. */
    @Test
    void anAmbiguityTheDetectorReportsIsCarriedToTheCaller() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        GatePreviews.ringDetector = (button, facing, ringShape, frame, dhdType, ringFacing) ->
            new com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.Outcome(null, "Two gates are equally near");
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();

        final GatePreviews.Placed placed = GatePreviews.placeRingAt(world, ring, dhd, null, at);

        assertEquals(GatePreviews.Outcome.NOT_FOUND, placed.outcome());
        assertEquals(List.of("Two gates are equally near"), placed.inTheWay());
    }

    /** Nothing is placed when a chunk the search needs, or the world's height, rules the ring out. */
    @Test
    void aRingThatCannotBeFoundAfterwardsIsRefusedBeforeOneBlockIsPlaced() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();

        when(world.isChunkLoaded(org.mockito.ArgumentMatchers.eq(-2), anyInt())).thenReturn(false);   // beyond the ring's own cells
        assertEquals(GatePreviews.Outcome.NOT_LOADED, GatePreviews.placeRingAt(world, ring, dhd, null, at).outcome());
        assertTrue(written.isEmpty(), "no block was placed");

        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getMaxHeight()).thenReturn(66);
        assertEquals(GatePreviews.Outcome.OUTSIDE_BORDER, GatePreviews.placeRingAt(world, ring, dhd, null, at).outcome());
        assertTrue(written.isEmpty(), "nor above the world");
    }

    /** A symmetric ring faces the way it was placed, not whichever facing the search met first. */
    @Test
    void thePlacedFacingDecidesForASymmetricRing() throws Exception
    {
        obsidianFramesAreFindable();
        loadVersionThree();
        final var ring = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5");
        final var dhd = com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getDhds().get("Plain");
        final World light = lightWorld();
        for (final BlockFace looking : new BlockFace[] {BlockFace.NORTH, BlockFace.SOUTH})
        {
            standing.clear();
            final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, looking, 4).orElseThrow();
            final GatePreviews.Placed placed = GatePreviews.placeRingAt(light, ring, dhd, null, at);
            assertEquals(at.ring().facing(), placed.gate().getGateFacing(), looking.toString());
        }
    }
}
