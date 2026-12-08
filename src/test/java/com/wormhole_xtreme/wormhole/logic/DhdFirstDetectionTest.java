package com.wormhole_xtreme.wormhole.logic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.model.DhdShape;
import com.wormhole_xtreme.wormhole.model.MaterialGroupRegistry;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.utils.WorldUtils;

/**
 * DHD-first detection (plan #46, piece 3): a ring found from its DHD, wherever the DHD stands within
 * range, with the legacy path untouched.
 *
 * <p>The world is a map from coordinate to material, as in {@code GateDetectionTest}; anything not
 * placed is air. Rings face NORTH (layers grow toward smaller z), so "in front" is smaller z.
 */
class DhdFirstDetectionTest
{
    private static final String[] RING = {
        "Name=Ring5", "Version=3", "GateShape=", "",
        "Layer#1=",
        "[S][S][S][S][S]",
        "[S][P][P][P][S]",
        "[S][P][P][P][S]",
        "[S][P][P][P][S]",
        "[S][S][S:EP][S][S]", "",
        "Layer#2=",
        "[I][I][I][I][I]",
        "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I][I][I][I]", ""};

    private static final String[] PLAIN = {"Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"};

    private static final String[] FAR = {"Name=Far", "Version=3", "Type=DHD", "RANGE=16", "Layer#1=", "[S:A]"};

    private static final String[] SIGN = {"Name=SignDhd", "Version=3", "Type=DHD", "Layer#1=", "[S:D]", "[S:A]"};

    @TempDir
    File tempDir;

    private final Map<String, Material> placed = new HashMap<>();
    private final AtomicInteger reads = new AtomicInteger();
    private World world;
    private boolean dense;
    private java.util.function.IntPredicate chunkLoaded = cx -> true;
    private int unloadedReads;

    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));
        DhdRateLimit.clear();
        DhdRateLimit.clock = System::currentTimeMillis;
        MaterialGroupRegistry.load(null);
        placed.clear();
        reads.set(0);
        dense = false;
        chunkLoaded = cx -> true;
        unloadedReads = 0;
        DhdNegativeCache.clear();
        DhdNegativeCache.clock = System::currentTimeMillis;
        // stubOnly: detection reads thousands of blocks, and a recorded call each fills the heap of a small test JVM.
        world = mock(World.class, org.mockito.Mockito.withSettings().stubOnly());
        when(world.getName()).thenReturn("test");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenAnswer(inv -> chunkLoaded.test(inv.getArgument(0, Integer.class)));
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            reads.incrementAndGet();
            if (!chunkLoaded.test(inv.getArgument(0, Integer.class) >> 4))
            {
                unloadedReads++;
            }
            return blockAt(inv.getArgument(0, Integer.class), inv.getArgument(1, Integer.class),
                inv.getArgument(2, Integer.class));
        });
        for (final Stargate s : new ArrayList<>(StargateManager.getAllGates()))
        {
            if (s != null)
            {
                StargateManager.removeStargate(s);
            }
        }
        V3ShapeRegistry.clear();
    }

    @AfterEach
    void tearDown()
    {
        for (final Stargate s : new ArrayList<>(StargateManager.getAllGates()))
        {
            if (s != null)
            {
                StargateManager.removeStargate(s);
            }
        }
        V3ShapeRegistry.clear();
        PluginTestSupport.forgetAllGates();
    }

    private static String key(final int x, final int y, final int z)
    {
        return x + "," + y + "," + z;
    }

    /** Signs' states by coordinate; the proxy hands one back for getState. */
    private final Map<String, org.bukkit.block.BlockState> states = new HashMap<>();

    /** Block data by coordinate, for a button that reads as a floor or wall switch. */
    private final Map<String, org.bukkit.block.data.BlockData> datas = new HashMap<>();

    /**
     * A block that reads its material out of the map. A proxy rather than a mock: a search reads tens of
     * thousands of blocks, and a mock each would fill the heap.
     */
    private Block blockAt(final int x, final int y, final int z)
    {
        return (Block) java.lang.reflect.Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[] {Block.class},
            (proxy, method, args) -> switch (method.getName())
            {
                case "getX" -> x;
                case "getY" -> y;
                case "getZ" -> z;
                case "getWorld" -> world;
                case "getLocation" -> new Location(world, x, y, z);
                case "getType" -> placed.getOrDefault(key(x, y, z),
                    dense && Math.abs(x) < 60 && y > 20 && y < 110 && z > 50 && z < 150 ? Material.OBSIDIAN : Material.AIR);
                case "getState" -> states.get(key(x, y, z));
                case "getBlockData" -> datas.get(key(x, y, z));
                case "getRelative" -> {
                    final BlockFace face = (BlockFace) args[0];
                    yield world.getBlockAt(x + face.getModX(), y + face.getModY(), z + face.getModZ());
                }
                case "hashCode" -> key(x, y, z).hashCode();
                case "equals" -> args[0] instanceof Block o && o.getX() == x && o.getY() == y && o.getZ() == z;
                case "toString" -> "Block{" + key(x, y, z) + "}";
                default -> null;
            });
    }

    private void load(final String[] ring, final String[]... dhds) throws Exception
    {
        final File rings = new File(tempDir, "gate");
        final File dhdDir = new File(tempDir, "dhd");
        assertTrue(rings.mkdirs() || rings.isDirectory());
        assertTrue(dhdDir.mkdirs() || dhdDir.isDirectory());
        if (ring != null)
        {
            Files.write(new File(rings, "Ring.shape").toPath(), List.of(ring));
        }
        for (final String[] d : dhds)
        {
            Files.write(new File(dhdDir, d[0].substring(5) + ".shape").toPath(), List.of(d));
        }
        V3ShapeRegistry.load(rings, dhdDir);
    }

    /** Builds the 5x5 ring facing NORTH with its bottom-left (from the front, bottom-right) corner column at x. */
    private void buildRing(final int x, final int y, final int z)
    {
        final GateGrid g = new GateGrid(x, y, z, BlockFace.NORTH, WorldUtils.getPerpendicularRightDirection(BlockFace.NORTH));
        for (int row = 0; row < 5; row++)
        {
            for (int col = 0; col < 5; col++)
            {
                final boolean edge = row == 0 || row == 4 || col == 0 || col == 4;
                if (edge)
                {
                    placed.put(key(g.x(1, col), g.y(row), g.z(1, col)), frameMaterial);
                }
            }
        }
    }

    /** Puts a stone holder at a spot and returns the button block in front of it (smaller z). */
    private Block dhdAt(final int x, final int y, final int z)
    {
        placed.put(key(x, y, z), Material.STONE);
        return blockAt(x, y, z - 1);
    }


    // ---- found ----------------------------------------------------------------------------

    @Test
    void aRingIsFoundFromADhdStandingAFewBlocksInFront() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), outcome.ambiguity());
        assertEquals("Ring5", outcome.gate().getGateShapeName());
        assertEquals("Plain", outcome.gate().getDhdType());
        assertEquals(16, outcome.gate().getGateStructureBlocks().size());
        assertEquals(9, outcome.gate().getGatePortalBlocks().size());
        assertEquals(1, outcome.gate().getDhds().size());
    }

    @Test
    void theSameDhdWorksAtAnyDistanceWithinRangeAndOnEitherSide() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);

        for (final int[] at : new int[][] {{2, 64, 98}, {2, 64, 90}, {-8, 64, 95}, {12, 64, 96}, {2, 66, 92}})
        {
            assertNotNull(DhdFirstDetection.detect(dhdAt(at[0], at[1], at[2]), BlockFace.NORTH, false).gate(),
                "a DHD at " + java.util.Arrays.toString(at));
        }
    }

    @Test
    void aSignDhdWithItsSignHungIsBoundAsSign() throws Exception
    {
        load(RING, PLAIN, SIGN);
        buildRing(0, 64, 100);
        placed.put(key(2, 64, 94), Material.STONE);       // the holder of A
        placed.put(key(2, 65, 94), Material.STONE);       // the holder of D, above it
        placed.put(key(2, 65, 93), Material.OAK_WALL_SIGN);
        final Sign state = mock(Sign.class);
        final SignSide side = mock(SignSide.class);
        when(side.getLine(anyInt())).thenReturn("");
        when(state.getSide(Side.FRONT)).thenReturn(side);
        states.put(key(2, 65, 93), state);

        final Stargate gate = DhdFirstDetection.detect(blockAt(2, 64, 93), BlockFace.NORTH, false).gate();

        assertNotNull(gate);
        assertEquals("SignDhd", gate.getDhdType());
        assertTrue(gate.isGateSignPowered());
        assertEquals(65, gate.getGateDialSignBlock().getY());
        assertEquals(93, gate.getGateDialSignBlock().getZ());
    }

    private static final String[] STANDARD_RING = withName(RING, "Standard");

    private static final String[] SIGN_TYPE = {"Name=Sign", "Version=3", "Type=DHD", "Layer#1=", "[S:D]", "[S:A]"};

    private static String[] withName(final String[] lines, final String name)
    {
        final String[] copy = lines.clone();
        copy[0] = "Name=" + name;
        return copy;
    }

    /** A sign DHD with its sign hung, in front of a ring built at the usual place. */
    private Block aSignDhdInFrontOfTheStandardRing() throws Exception
    {
        load(STANDARD_RING, PLAIN, SIGN_TYPE);
        buildRing(0, 64, 100);
        placed.put(key(2, 64, 94), Material.STONE);
        placed.put(key(2, 65, 94), Material.STONE);
        placed.put(key(2, 65, 93), Material.OAK_WALL_SIGN);
        final Sign state = mock(Sign.class);
        final SignSide side = mock(SignSide.class);
        when(side.getLine(anyInt())).thenReturn("");
        when(state.getSide(Side.FRONT)).thenReturn(side);
        states.put(key(2, 65, 93), state);
        return blockAt(2, 64, 93);
    }

    @Test
    void aHandBuiltSignGateIsNotFoundWhileTheOldSignDialNameIsTurnedOff() throws Exception
    {
        final Block button = aSignDhdInFrontOfTheStandardRing();
        setEnabled("StandardSignDial", false);
        try
        {
            assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate(), "Standard with a Sign DHD is StandardSignDial");
        }
        finally
        {
            setEnabled("StandardSignDial", true);
        }
        DhdNegativeCache.clear();
        assertNotNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate(), "and found again once it is on");
    }

    @Test
    void aCustomSignDhdTypeIsBlockedToo_ItIsStillTheSignGateTheOldNameStoodFor() throws Exception
    {
        final String[] custom = withName(SIGN_TYPE, "MySign");
        load(STANDARD_RING, PLAIN, custom);
        buildRing(0, 64, 100);
        placed.put(key(2, 64, 94), Material.STONE);
        placed.put(key(2, 65, 94), Material.STONE);
        placed.put(key(2, 65, 93), Material.OAK_WALL_SIGN);
        final Sign state = mock(Sign.class);
        final SignSide side = mock(SignSide.class);
        when(side.getLine(anyInt())).thenReturn("");
        when(state.getSide(Side.FRONT)).thenReturn(side);
        states.put(key(2, 65, 93), state);
        setEnabled("StandardSignDial", false);
        try
        {
            assertNull(DhdFirstDetection.detect(blockAt(2, 64, 93), BlockFace.NORTH, false).gate());
        }
        finally
        {
            setEnabled("StandardSignDial", true);
        }
    }

    @Test
    void aSignGateAlreadyStandingKeepsBeingRematchedWhileItsOldNameIsTurnedOff() throws Exception
    {
        final Block button = aSignDhdInFrontOfTheStandardRing();
        final Stargate gate = DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate();
        assertNotNull(gate);
        StargateManager.registerStargate(gate);
        setEnabled("StandardSignDial", false);
        try
        {
            final Stargate again = DhdFirstDetection.redetectGate(gate, button, BlockFace.NORTH).gate();

            assertNotNull(again, "a gate that was built keeps working: only new building is switched off");
            assertEquals("Sign", again.getDhdType());
        }
        finally
        {
            setEnabled("StandardSignDial", true);
        }
    }

    private static void setEnabled(final String name, final boolean on)
    {
        try
        {
            StargateShapeRegistry.setEnabled(name, on);
        }
        catch (final RuntimeException noShapeFolderInATest)
        {
            // the choice could not be saved here; what is held in memory is what the code under test reads
        }
    }

    @Test
    void aSignDhdWithNoSignIsPlain() throws Exception
    {
        load(RING, PLAIN, SIGN);
        buildRing(0, 64, 100);
        placed.put(key(2, 65, 94), Material.STONE);

        final Stargate gate = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate();

        assertNotNull(gate);
        assertEquals("Plain", gate.getDhdType());
        assertFalse(gate.isGateSignPowered());
    }

    // ---- not found ------------------------------------------------------------------------

    @Test
    void aDhdOutOfRangeFindsNothing() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);

        assertNull(DhdFirstDetection.detect(dhdAt(2, 64, 100 - 30), BlockFace.NORTH, false).gate());
    }

    @Test
    void theRangeBoundaryIsExactlyTwelveBlocksFromTheNearestFrameBlock() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);

        // The frame's nearest block to (2, 64, z) is (2, 64, 100), so the distance is 100 - z.
        assertNotNull(DhdFirstDetection.detect(dhdAt(2, 64, 88), BlockFace.NORTH, false).gate(), "exactly 12 is in range");
        assertNull(DhdFirstDetection.detect(dhdAt(2, 64, 87), BlockFace.NORTH, false).gate(), "13 is out");
        assertNotNull(DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate(), "and 6 is in");
    }

    @Test
    void theRingFacesTheSideTheDhdStandsOn() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);

        assertEquals(BlockFace.NORTH, DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate().getGateFacing());
        assertEquals(BlockFace.SOUTH, DhdFirstDetection.detect(dhdAt(2, 64, 106), BlockFace.NORTH, false).gate().getGateFacing(),
            "a DHD behind the ring as first drawn is in front of it the other way round");
    }

    @Test
    void aButtonWithNothingToHangOnFindsNothing() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);

        assertNull(DhdFirstDetection.detect(blockAt(2, 64, 93), BlockFace.NORTH, false).gate(), "the holder cell is air");
    }

    @Test
    void aDhdStandingInThePortalIsRefused() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        // The holder in the middle of the opening: the portal cell reads open (it is not frame material).
        final GateGrid g = new GateGrid(0, 64, 100, BlockFace.NORTH, WorldUtils.getPerpendicularRightDirection(BlockFace.NORTH));

        assertNull(DhdFirstDetection.detect(dhdAt(g.x(1, 2), g.y(2), g.z(1, 2)), BlockFace.NORTH, false).gate());
    }

    @Test
    void nothingIsFoundWhileNoRingOrNoDhdTypeIsLoaded() throws Exception
    {
        buildRing(0, 64, 100);
        assertNull(DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate());
        load(RING);
        assertNull(DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate());
        assertEquals(0, reads.get() - 0, "with nothing loaded not one more block is read than the setup's own");
    }

    // ---- several gates --------------------------------------------------------------------

    @Test
    void theNearerOfTwoRingsWins() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        buildRing(20, 64, 100);

        final Stargate gate = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate();

        assertNotNull(gate);
        assertTrue(gate.getGateStructureBlocks().stream().allMatch(l -> l.getBlockX() < 10), "the ring at x=0");
    }

    @Test
    void twoEquallyNearRingsAreRefusedAndBothNamed() throws Exception
    {
        load(RING, PLAIN);
        buildRing(-10, 64, 100);
        buildRing(10, 64, 100);

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false);

        assertNull(outcome.gate());
        assertNotNull(outcome.ambiguity());
        assertTrue(outcome.ambiguity().contains("equally near"), outcome.ambiguity());
        assertEquals(2, outcome.ambiguity().split("Ring5 at ", -1).length - 1, outcome.ambiguity());
        assertNull(DhdFirstDetection.detectOrNull(dhdAt(2, 64, 94), BlockFace.NORTH, false), "the legacy entry point refuses too");
    }

    @Test
    void aRegisteredGateIsNeverACandidate() throws Exception
    {
        load(RING, PLAIN);
        buildRing(-10, 64, 100);
        final Stargate first = DhdFirstDetection.detect(dhdAt(-8, 64, 94), BlockFace.NORTH, false).gate();
        assertNotNull(first);
        StargateManager.registerStargate(first);
        buildRing(10, 64, 100);

        // Equally near both, but the left one is taken, so the right one is the only candidate.
        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), outcome.ambiguity());
        assertTrue(outcome.gate().getGateStructureBlocks().stream().allMatch(l -> l.getBlockX() > 5));
    }

    @Test
    void movingTheDhdAndDetectingAgainFindsTheSameRingAndBreakingItFindsNothing() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Stargate there = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate();
        final Stargate moved = DhdFirstDetection.detect(dhdAt(-6, 64, 92), BlockFace.NORTH, false).gate();
        assertNotNull(there);
        assertNotNull(moved);
        assertEquals(there.getGateStructureBlocks().size(), moved.getGateStructureBlocks().size());

        placed.remove(key(-6, 64, 92));
        assertNull(DhdFirstDetection.detect(blockAt(-6, 64, 91), BlockFace.NORTH, false).gate());
    }

    // ---- cost -----------------------------------------------------------------------------

    @Test
    void aClickNearNothingReadsOneBoundedScanAndNoMatching() throws Exception
    {
        load(RING, PLAIN);
        final Block button = dhdAt(2, 64, 94);
        reads.set(0);

        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());

        // One scan of the cube a ring in range could stand in (range plus the ring's reach, held to the scan budget).
        assertTrue(reads.get() <= 45_000 + 10, "read " + reads.get() + " blocks");
    }

    @Test
    void aClickNearAGateReadsLessThanTheScanBudgetTwice() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        reads.set(0);

        assertNotNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());

        assertTrue(reads.get() > 30_000 && reads.get() < DhdFirstDetection.READ_BUDGET, "a find reads the cheap scan, the full scan and a few matches: " + reads.get());
    }

    // ---- the legacy path ------------------------------------------------------------------

    @Test
    void aVersionTwoGateIsFoundByTheOldPathAndIsNotTouched() throws Exception
    {
        load(RING, PLAIN);
        final Stargate3DShape standard = new Stargate3DShape(Files.readAllLines(
            Paths.get("src/test/resources/shapes/legacy/Standard.shape")).toArray(new String[0]));
        StargateShapeRegistry.getStargateShapes().put(standard.getShapeName(), standard);
        try
        {
            final BlockFace facing = BlockFace.SOUTH;
            final BlockFace right = WorldUtils.getPerpendicularRightDirection(facing);
            final int actIdx = standard.getShapeActivationLayer();
            final int[] a = standard.getShapeLayers().get(actIdx).getLayerActivationPosition();
            for (int layerIdx = 1; layerIdx < standard.getShapeLayers().size(); layerIdx++)
            {
                if (standard.getShapeLayers().get(layerIdx) == null)
                {
                    continue;
                }
                for (final Integer[] pos : standard.getShapeLayers().get(layerIdx).getLayerBlockPositions())
                {
                    placed.put(key(((layerIdx - 1) * facing.getModX()) + (pos[2] * right.getModX()), 64 + pos[1],
                        ((layerIdx - 1) * facing.getModZ()) + (pos[2] * right.getModZ())), Material.OBSIDIAN);
                }
                for (final Integer[] pos : standard.getShapeLayers().get(layerIdx).getLayerChevronPositions())
                {
                    placed.put(key(((layerIdx - 1) * facing.getModX()) + (pos[2] * right.getModX()), 64 + pos[1],
                        ((layerIdx - 1) * facing.getModZ()) + (pos[2] * right.getModZ())), Material.OBSIDIAN);
                }
            }
            final Block clicked = blockAt(((actIdx - 1) * facing.getModX()) + (a[2] * right.getModX()), 64 + a[1],
                ((actIdx - 1) * facing.getModZ()) + (a[2] * right.getModZ())).getRelative(facing);

            final Stargate gate = StargateHelper.checkStargate(clicked, facing);

            assertNotNull(gate);
            assertEquals("Standard", gate.getGateShapeName(), "the legacy shape wins; the v3 ring is not tried");
        }
        finally
        {
            StargateShapeRegistry.getStargateShapes().remove(standard.getShapeName());
        }
    }

    @Test
    void theLegacyEntryPointNeverTriesVersionThree() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        reads.set(0);
        assertNull(StargateHelper.checkStargate(button, BlockFace.NORTH), "a ring and DHD stand there, but only a new-gate click looks for them");
        final int withV3 = reads.get();

        V3ShapeRegistry.clear();
        reads.set(0);
        assertNull(StargateHelper.checkStargate(button, BlockFace.NORTH));
        assertEquals(reads.get(), withV3, "loading version 3 shapes adds not one block read to the legacy path");
    }

    @Test
    void nothingLoadedMeansNoReadsAtAll()
    {
        V3ShapeRegistry.clear();
        final Block button = dhdAt(0, 64, 0);
        reads.set(0);
        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());
        assertEquals(0, reads.get());
    }

    // ---- an ordinary click is cheap -----------------------------------------------------------

    @Test
    void aWorldDenseWithFrameMaterialCostsNoMoreThanTheReadBudget() throws Exception
    {
        load(RING, PLAIN);
        dense = true;
        final Block button = dhdAt(2, 64, 94);
        reads.set(0);

        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());

        assertTrue(reads.get() <= DhdFirstDetection.READ_BUDGET + 50, "read " + reads.get() + " blocks");
        reads.set(0);
        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());
        // A search that ran out is not remembered as a miss, so it costs the budget again, and no more.
        assertTrue(reads.get() <= DhdFirstDetection.READ_BUDGET + 50, "the second press read " + reads.get());
    }

    @Test
    void aMissIsRememberedUntilABlockChangesNearbyOrTheMemoExpires() throws Exception
    {
        load(RING, PLAIN);
        final Block button = dhdAt(2, 64, 94);
        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());
        assertEquals(1, DhdNegativeCache.size());

        buildRing(0, 64, 100);
        reads.set(0);
        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate(), "believed, and cheap");
        assertTrue(reads.get() < 10);

        DhdFirstDetection.blockChanged(world, 0, 64, 100);
        assertNotNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate(), "a block placed near it clears the miss");
        assertEquals(0, DhdNegativeCache.size());
    }

    @Test
    void aMissExpiresAfterTheTimeToLive() throws Exception
    {
        load(RING, PLAIN);
        final long[] now = {1_000L};
        DhdNegativeCache.clock = () -> now[0];
        final Block button = dhdAt(2, 64, 94);
        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());
        buildRing(0, 64, 100);
        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());

        now[0] += DhdNegativeCache.TTL_MS + 1;

        assertNotNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());
    }

    @Test
    void aMissFarAwayDoesNotClearAMissHere() throws Exception
    {
        load(RING, PLAIN);
        assertNull(DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate());
        DhdFirstDetection.blockChanged(world, 5000, 64, 5000);
        assertEquals(1, DhdNegativeCache.size());
    }

    @Test
    void noBlockOfAnUnloadedChunkIsEverRead() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        chunkLoaded = cx -> cx < 1;           // only x 0..15 is loaded
        final Block button = dhdAt(2, 64, 94);
        reads.set(0);

        DhdFirstDetection.detect(button, BlockFace.NORTH, false);

        assertEquals(0, unloadedReads, "no read touched an unloaded chunk");
        assertTrue(reads.get() > 0);
    }

    @Test
    void aDhdInAnUnloadedChunkReadsNothing() throws Exception
    {
        load(RING, PLAIN);
        chunkLoaded = cx -> false;
        final Block button = dhdAt(2, 64, 94);
        reads.set(0);

        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());
        assertEquals(0, reads.get());
    }

    // ---- refresh and regenerate -------------------------------------------------------------

    @Test
    void aVersionThreeGateCanRematchItsOwnFrameButNewDetectionStillRefusesIt() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        final Stargate first = DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate();
        assertNotNull(first);
        StargateManager.registerStargate(first);

        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate(), "a registered frame is not a new gate");
        final Stargate again = DhdFirstDetection.redetectGate(first, button, first.getGateFacing()).gate();
        assertNotNull(again, "but the gate that owns it can re-read it");
        assertEquals(first.getGateStructureBlocks().size(), again.getGateStructureBlocks().size());
    }

    @Test
    void refreshAndRegenerateFindAGateWhoseButtonFacesAwayFromItsRing() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        // The DHD stands behind the ring as first drawn, with its button facing NORTH: the ring faces SOUTH.
        final Block button = dhdAt(2, 64, 106);
        final Stargate gate = DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate();
        assertNotNull(gate);
        assertEquals(BlockFace.SOUTH, gate.getGateFacing());
        assertEquals(BlockFace.NORTH, gate.getDhdFacing());
        StargateManager.registerStargate(gate);

        // What GateRefresh and GateRederivation hand over is the gate's own (ring) facing.
        final Stargate again = DhdFirstDetection.redetectGate(gate, button, gate.getGateFacing()).gate();

        assertNotNull(again, "the button's own facing is used, not the ring's");
        assertEquals(BlockFace.SOUTH, again.getGateFacing());
        assertEquals(BlockFace.NORTH, again.getDhdFacing());
    }

    @Test
    void redetectingNeverMovesAGateOntoAnotherRingNorRepairsADamagedFrame() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        final Stargate gate = DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate();
        StargateManager.registerStargate(gate);
        buildRing(20, 64, 100);                       // another complete, unregistered ring, in range
        placed.remove(key(0, 64, 100));               // and the gate's own frame loses a block

        assertNull(DhdFirstDetection.redetectGate(gate, button, BlockFace.NORTH).gate(),
            "a damaged frame finds nothing; it is not rebound to the other ring");
    }

    @Test
    void aDhdOnAnotherGatesFrameIsRefused() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Stargate b = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate();
        StargateManager.registerStargate(b);
        buildRing(10, 64, 100);
        // A button on B's own frame block (2, 64, 100), looking at the free ring next to it.
        placed.put(key(2, 64, 100), Material.OBSIDIAN);

        assertNull(DhdFirstDetection.detect(blockAt(2, 64, 99), BlockFace.NORTH, false).gate(),
            "its holder belongs to B, so it cannot be a DHD for A");
    }

    @Test
    void aFloorButtonHangsOnTheBlockBelowIt() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        placed.put(key(2, 64, 94), Material.STONE);
        placed.put(key(2, 65, 94), Material.STONE_BUTTON);
        final org.bukkit.block.data.type.Switch data = mock(org.bukkit.block.data.type.Switch.class);
        when(data.getFacing()).thenReturn(BlockFace.NORTH);
        when(data.getAttachedFace()).thenReturn(org.bukkit.block.data.FaceAttachable.AttachedFace.FLOOR);
        datas.put(key(2, 65, 94), data);

        final Stargate gate = DhdFirstDetection.detect(blockAt(2, 65, 94), BlockFace.NORTH, false).gate();

        assertNotNull(gate, "the holder is below the button, not behind it");
        assertEquals(64, gate.getDhds().get(0).holder().getY());
    }

    @Test
    void aMissIsRememberedPerFacing()
    {
        load0();
        DhdNegativeCache.remember(world, 2, 64, 94, BlockFace.NORTH);
        assertTrue(DhdNegativeCache.missed(world, 2, 64, 94, BlockFace.NORTH));
        assertFalse(DhdNegativeCache.missed(world, 2, 64, 94, BlockFace.EAST), "another facing is another search");
    }

    private void load0()
    {
        DhdNegativeCache.clear();
    }

    @Test
    void aPlayerSearchesOnceInAWhile() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final java.util.UUID player = java.util.UUID.randomUUID();
        final long[] now = {1_000L};
        DhdRateLimit.clock = () -> now[0];
        final Block button = dhdAt(2, 64, 94);

        assertNotNull(DhdFirstDetection.detect(player, button, BlockFace.NORTH).gate());
        assertNull(DhdFirstDetection.detect(player, button, BlockFace.NORTH).gate(), "a second search in the same moment is refused");
        assertNotNull(DhdFirstDetection.detect(java.util.UUID.randomUUID(), button, BlockFace.NORTH).gate(), "another player is not held up");
        now[0] += DhdRateLimit.INTERVAL_MS;
        assertNotNull(DhdFirstDetection.detect(player, button, BlockFace.NORTH).gate(), "and the first may search again later");
    }

    @Test
    void aRingBoxIsOnlyTriedWhenEveryChunkItOverlapsIsLoaded()
    {
        final java.util.function.IntPredicate before = chunkLoaded;
        chunkLoaded = cx -> cx != 1;
        try
        {
            // x from -4 to 36 spans chunks -1 to 2: both end chunks are loaded, the middle one is not.
            assertFalse(DhdFirstDetection.chunksLoadedForTest(world, new int[] {16, 64, 0}, 20));
            assertTrue(DhdFirstDetection.chunksLoadedForTest(world, new int[] {2, 64, 0}, 4));
        }
        finally
        {
            chunkLoaded = before;
        }
    }

    @Test
    void theCeilingRangeCostsNoMoreThanTheReadBudgetInADenseWorld() throws Exception
    {
        assertEquals(16, DhdRange.MAX);
        load(RING, FAR);
        dense = true;
        final Block button = dhdAt(2, 64, 94);
        reads.set(0);

        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate());

        assertTrue(reads.get() <= DhdFirstDetection.READ_BUDGET + 50, "read " + reads.get() + " blocks at range 16");
        assertTrue(reads.get() > 10_000, "the scan really ran: " + reads.get());
    }

    @Test
    void aGateNamedLikeALegacyShapeIsNotVersionThree() throws Exception
    {
        load(RING, PLAIN);
        final Stargate3DShape legacy = new Stargate3DShape(RING);
        StargateShapeRegistry.getStargateShapes().put("Ring5", legacy);
        try
        {
            final Stargate g = new Stargate();
            g.setGateShapeName("Ring5");
            assertFalse(DhdFirstDetection.isVersion3(g), "a name a legacy shape holds is that shape's, not the ring's");
        }
        finally
        {
            StargateShapeRegistry.getStargateShapes().remove("Ring5");
        }
    }

    @Test
    void onlyAGateWhoseShapeIsALoadedRingIsVersionThree() throws Exception
    {
        load(RING, PLAIN);
        final Stargate v3 = new Stargate();
        v3.setGateShapeName("Ring5");
        final Stargate v2 = new Stargate();
        v2.setGateShapeName("Standard");
        assertTrue(DhdFirstDetection.isVersion3(v3));
        assertFalse(DhdFirstDetection.isVersion3(v2));
        assertFalse(DhdFirstDetection.isVersion3(null));
    }


    @Test
    void aPlacedRingIsFoundByItselfEvenWithAnotherRingEquallyNear() throws Exception
    {
        load(RING, PLAIN);
        buildRing(-10, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        final Stargate left = DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate();
        assertNotNull(left);
        final java.util.Set<String> frame = new java.util.TreeSet<>();
        left.getGateStructureBlocks().forEach(l -> frame.add(l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ()));
        DhdNegativeCache.clear();
        buildRing(10, 64, 100);

        assertNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate(), "any ring nearby: now ambiguous");
        final Stargate exact = DhdFirstDetection.detectExact(button, BlockFace.NORTH, V3ShapeRegistry.getRings().get("Ring5"), frame, "Plain", BlockFace.NORTH).gate();

        assertNotNull(exact, "the ring that was placed, at the frame that was placed");
        assertTrue(exact.getGateStructureBlocks().stream().allMatch(l -> l.getBlockX() < 0));
        assertNull(DhdFirstDetection.detectExact(button, BlockFace.NORTH, V3ShapeRegistry.getRings().get("Ring5"),
            java.util.Set.of("1,2,3"), "Plain", BlockFace.NORTH).gate(), "and no other frame will do");
    }

    @Test
    void aCompletedGateWithFittingsCanStillBeRefreshedAndRegenerated() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        final Stargate gate = DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate();
        assertNotNull(gate);
        // What completion adds to the recorded blocks: a name sign, an iris lever, a redstone fitting.
        gate.getGateStructureBlocks().add(new org.bukkit.Location(world, 2, 67, 101));
        gate.getGateStructureBlocks().add(new org.bukkit.Location(world, 5, 65, 100));
        gate.getGateStructureBlocks().add(new org.bukkit.Location(world, 3, 63, 99));
        StargateManager.registerStargate(gate);

        final Stargate again = DhdFirstDetection.redetectGate(gate, button, gate.getGateFacing()).gate();

        assertNotNull(again, "the ring's frame is within the recorded blocks, which are more than the frame");
        assertEquals(16, again.getGateStructureBlocks().size());
    }

    private static final String[] WITH_IRIS = {"Name=WithIris", "Version=3", "Type=DHD", "Layer#1=", "[S:IA]", "[S:A]"};

    /** A gate whose iris lever stands where its old shape put it, not where its DHD type does (a 1.14 Horizontal). */
    private Stargate aGateWithItsIrisLeverMovedAway() throws Exception
    {
        load(RING, WITH_IRIS);
        buildRing(0, 64, 100);
        placed.put(key(2, 65, 94), Material.STONE);
        final Block button = dhdAt(2, 64, 94);
        placed.put(key(2, 64, 93), Material.STONE_BUTTON);
        final Stargate gate = DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate();
        assertNotNull(gate);
        gate.setGateIrisLeverBlock(blockAt(7, 65, 93));
        StargateManager.registerStargate(gate);
        return gate;
    }

    @Test
    void fittingsWhereTheOldShapePutThemAreKeptWhileTheGatesButtonIsStillThere() throws Exception
    {
        final Stargate gate = aGateWithItsIrisLeverMovedAway();

        final Stargate again = DhdFirstDetection.redetectGate(gate, gate.getGateDialLeverBlock(), BlockFace.NORTH).gate();

        assertNotNull(again);
        assertEquals(7, again.getGateIrisLeverBlock().getX(), "the iris lever stays where it was");
    }

    @Test
    void fittingsAreNotKeptForAGateWhoseButtonAndDhdAreGone() throws Exception
    {
        final Stargate gate = aGateWithItsIrisLeverMovedAway();
        placed.remove(key(2, 64, 93));
        placed.remove(key(2, 64, 94));
        placed.remove(key(2, 65, 94));

        assertNull(DhdFirstDetection.redetectGate(gate, gate.getGateDialLeverBlock(), BlockFace.NORTH).gate(),
            "nothing stands at the stored press, so there is nothing to regenerate from");
    }

    @Test
    void aRematchStartsFromTheGatesOwnDialLeverWhicheverBlockWasClicked() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        final Stargate gate = DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate();
        StargateManager.registerStargate(gate);
        placed.put(key(2, 63, 94), Material.STONE);

        // The iris lever, one cell down: it must not be taken for the DHD.
        final Stargate again = DhdFirstDetection.redetectGate(gate, blockAt(2, 63, 93), BlockFace.NORTH).gate();

        assertNotNull(again);
        assertEquals(64, again.getGateDialLeverBlock().getY(), "the dial lever is the gate's own, not the clicked block");
        assertEquals(93, again.getGateDialLeverBlock().getZ());
    }

    @Test
    void aSearchThatWasCutShortRefusesInsteadOfBindingWhatItHadFound() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        final int before = DhdFirstDetection.maxAttempts;
        DhdFirstDetection.maxAttempts = 0;
        try
        {
            final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(button, BlockFace.NORTH, false);
            assertNull(outcome.gate());
            assertNotNull(outcome.ambiguity());
            assertTrue(outcome.ambiguity().contains("Too many blocks like the ring"), outcome.ambiguity());
        }
        finally
        {
            DhdFirstDetection.maxAttempts = before;
        }
    }

    @Test
    void aRematchOfAGateInAnUnloadedChunkReadsNothing() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        final Stargate gate = DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate();
        chunkLoaded = cx -> false;
        reads.set(0);

        assertNull(DhdFirstDetection.redetectGate(gate, button, BlockFace.NORTH).gate());
        assertEquals(0, reads.get());
    }

    @Test
    void aGateStandingOnAFloorOfItsOwnFrameMaterialIsStillFound() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        for (int x = -15; x <= 19; x++)
        {
            for (int z = 80; z <= 114; z++)
            {
                placed.put(key(x, 63, z), Material.OBSIDIAN);   // 2,450 blocks of frame material under and around it
                placed.put(key(x, 62, z), Material.OBSIDIAN);
            }
        }
        final Block button = dhdAt(2, 64, 94);
        reads.set(0);

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(button, BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), outcome.ambiguity());
        assertTrue(reads.get() < DhdFirstDetection.READ_BUDGET, "and inside the read budget: " + reads.get());
    }

    private static final String[] RING_LIT = {
        "Name=Ring5", "Version=3", "GateShape=", "",
        "Layer#1=",
        "[S][S:L#1][S][S:L#2][S]",
        "[S][P][P][P][S]",
        "[S][P][P][P][S]",
        "[S][P][P][P][S]",
        "[S][S][S:EP][S][S]", ""};

    @Test
    void aRingWhoseLitCellsAreBuiltInTheChevronMaterialIsStillFound() throws Exception
    {
        MaterialGroupRegistry.load(Map.of("Standard", Map.of("structure", "OBSIDIAN", "chevron", "REDSTONE_LAMP", "portal", "WATER", "light", "GLOWSTONE", "iris", "STONE")));
        load(RING_LIT, PLAIN);
        buildRing(0, 64, 100);
        placed.put(key(1, 68, 100), Material.REDSTONE_LAMP);   // lit cells, as a builder with chevrons makes them
        placed.put(key(3, 68, 100), Material.REDSTONE_LAMP);

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), "the pruning accepts what StargateHelper.cellMatches accepts: " + outcome.ambiguity());
        assertEquals(16, outcome.gate().getGateStructureBlocks().size());
    }

    @Test
    void anUnknownDhdTypeIsRefusedNotTakenForAnyType() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final java.util.Set<String> frame = new java.util.TreeSet<>();
        frame.add("1,2,3");
        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detectExact(dhdAt(2, 64, 94), BlockFace.NORTH,
            V3ShapeRegistry.getRings().get("Ring5"), frame, "NoSuchType", BlockFace.NORTH);
        assertNull(outcome.gate());
        assertTrue(outcome.ambiguity().contains("NoSuchType"), "it says why: " + outcome.ambiguity());
    }

    /** A frame of this material instead of obsidian, for the tests that need one no v2 shape or group knows. */
    private Material frameMaterial = Material.OBSIDIAN;

    @Test
    void aRingWellToTheSideOfItsDhdIsFoundWhereOnlySomeOfItsBlocksAreWithinTheRangeCube() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);

        // The nearest frame block is (0, 64, 100): about 10.2 blocks from the holder, so in range; but only the
        // ring's near columns stand inside the 12-block cube around the holder.
        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(-10, 64, 98), BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), "a ring the fit accepts is not rejected by a count: " + outcome.ambiguity());
    }

    private static final String[] TALL = {
        "Name=Tall", "Version=3", "GateShape=", "",
        "Layer#1=",
        "[S][S][S]", "[S][P][S]", "[S][P][S]", "[S][P][S]", "[S][P][S]", "[S][P][S]",
        "[S][P][S]", "[S][P][S]", "[S][P][S]", "[S][P][S]", "[S][P][S]", "[S][S:EP][S]", ""};

    @Test
    void aTallRingRisingWellAboveItsDhdIsFound() throws Exception
    {
        load(TALL, PLAIN);
        final GateGrid g = new GateGrid(0, 64, 100, BlockFace.NORTH, WorldUtils.getPerpendicularRightDirection(BlockFace.NORTH));
        for (int row = 0; row < 12; row++)
        {
            for (int col = 0; col < 3; col++)
            {
                if (row == 0 || row == 11 || col != 1)
                {
                    placed.put(key(g.x(1, col), g.y(row), g.z(1, col)), Material.OBSIDIAN);
                }
            }
        }

        // The DHD stands four blocks below the ring's foot: the cube of its range holds the lower part of the ring only.
        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(-10, 60, 98), BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), "a tall ring is found: " + outcome.ambiguity());
        assertEquals(3 + 3 + 20, outcome.gate().getGateStructureBlocks().size());
    }

    @Test
    void aRingBuiltOfAMaterialOnlyAVersionThreeRingNamesIsFound() throws Exception
    {
        load(new String[] {"Name=Brick", "Version=3", "STARGATE_MATERIAL=BRICKS", "GateShape=", "",
            "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""}, PLAIN);
        frameMaterial = Material.BRICKS;
        buildRing(0, 64, 100);

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), "the scan looks for the material the loaded rings are made of: " + outcome.ambiguity());
    }

    @Test
    void aReferenceCellThatIsAlsoLitIsNotTheOneTheSearchAnchorsOn() throws Exception
    {
        MaterialGroupRegistry.load(Map.of("Standard", Map.of("structure", "OBSIDIAN", "chevron", "REDSTONE_LAMP", "portal", "WATER", "light", "GLOWSTONE", "iris", "STONE")));
        load(new String[] {"Name=Ring5", "Version=3", "GateShape=", "",
            "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP:L#1][S][S]", ""}, PLAIN);
        buildRing(0, 64, 100);
        placed.put(key(2, 64, 100), Material.REDSTONE_LAMP);   // the exit cell, lit, built in the chevron material

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), "a lit exit cell does not hide the ring: " + outcome.ambiguity());
    }

    @Test
    void aSearchThatRanOutOfReadsSaysSoAndIsNotRememberedAsAMiss() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        final int before = DhdFirstDetection.readBudget;
        DhdFirstDetection.readBudget = 500;
        try
        {
            final DhdFirstDetection.Outcome spent = DhdFirstDetection.detect(button, BlockFace.NORTH, false);
            assertNull(spent.gate());
            assertNotNull(spent.ambiguity(), "the player is told why nothing was found");
        }
        finally
        {
            DhdFirstDetection.readBudget = before;
        }

        assertNotNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate(), "and the next click searches again");
    }

    @Test
    void aRingWhoseFirstFrameCellIsLitAndBuiltInTheChevronMaterialStillMatches() throws Exception
    {
        MaterialGroupRegistry.load(Map.of("Standard", Map.of("structure", "OBSIDIAN", "chevron", "REDSTONE_LAMP", "portal", "WATER", "light", "GLOWSTONE", "iris", "STONE")));
        load(new String[] {"Name=Ring5", "Version=3", "GateShape=", "",
            "Layer#1=", "[S:L#1][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""}, PLAIN);
        buildRing(0, 64, 100);
        final GateGrid g = new GateGrid(0, 64, 100, BlockFace.NORTH, WorldUtils.getPerpendicularRightDirection(BlockFace.NORTH));
        // the lit cell, which is the first of the layer, built in the chevron material
        final Integer[] lit = V3ShapeRegistry.getRings().get("Ring5").getShapeLayers().get(1).getLayerLightPositions().stream()
            .filter(w -> w != null && !w.isEmpty()).findFirst().orElseThrow().get(0);
        placed.put(key(g.x(1, lit[2]), g.y(lit[1]), g.z(1, lit[2])), Material.REDSTONE_LAMP);

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), "the palette is read from a cell that is not lit: " + outcome.ambiguity());
    }

    @Test
    void aClickBesideARingOfAVersionThreeOnlyMaterialMightBeADhd() throws Exception
    {
        load(new String[] {"Name=Brick", "Version=3", "STARGATE_MATERIAL=BRICKS", "GateShape=", "",
            "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""}, PLAIN);
        frameMaterial = Material.BRICKS;
        buildRing(0, 64, 100);

        assertTrue(DhdFirstDetection.mightBeDhd(dhdAt(2, 64, 98), BlockFace.NORTH), "the hint sees the ring's own material");
    }

    @Test
    void aChangeBeyondTheCachesOwnSpanStillClearsAMissWhenALoadedRingReachesThatFar() throws Exception
    {
        final StringBuilder row = new StringBuilder();
        for (int i = 0; i < 60; i++)
        {
            row.append(i == 30 ? "[S:EP]" : "[S]");
        }
        load(new String[] {"Name=Wide", "Version=3", "GateShape=", "", "Layer#1=", row.toString(), ""}, PLAIN);
        DhdNegativeCache.remember(world, 0, 64, 0, BlockFace.NORTH);

        DhdFirstDetection.blockChanged(world, DhdNegativeCache.SPAN + 6, 64, 0);

        assertFalse(DhdNegativeCache.missed(world, 0, 64, 0, BlockFace.NORTH), "a ring this wide can have been finished that far away");
    }

    @Test
    void aSearchThatDoesTooMuchCheapWorkSaysSoAndIsNotRememberedAsAMiss() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);
        final int before = DhdFirstDetection.maxWork;
        DhdFirstDetection.maxWork = 5;
        try
        {
            final DhdFirstDetection.Outcome cut = DhdFirstDetection.detect(button, BlockFace.NORTH, false);
            assertNull(cut.gate());
            assertNotNull(cut.ambiguity(), "the player is told why nothing was found");
        }
        finally
        {
            DhdFirstDetection.maxWork = before;
        }

        assertNotNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate(), "and the next click searches again");
    }

    private static final String[] ONE_LAYER = {
        "Name=Flat", "Version=3", "GateShape=", "",
        "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""};

    @Test
    void aDhdInTheRingsOwnPlaneGivesTheRingTheFacingItsButtonHas() throws Exception
    {
        load(ONE_LAYER, PLAIN);
        buildRing(0, 64, 100);
        placed.put(key(7, 64, 100), Material.STONE);   // beside the ring, in its plane

        final DhdFirstDetection.Outcome south = DhdFirstDetection.detect(blockAt(7, 64, 101), BlockFace.SOUTH, false);
        assertNotNull(south.gate(), String.valueOf(south.ambiguity()));
        assertEquals(BlockFace.SOUTH, south.gate().getGateFacing());
        for (final Stargate s : new ArrayList<>(StargateManager.getAllGates()))
        {
            StargateManager.removeStargate(s);
        }
        DhdNegativeCache.clear();

        final DhdFirstDetection.Outcome north = DhdFirstDetection.detect(blockAt(7, 64, 99), BlockFace.NORTH, false);
        assertNotNull(north.gate(), String.valueOf(north.ambiguity()));
        assertEquals(BlockFace.NORTH, north.gate().getGateFacing());
    }

    @Test
    void aDhdInTheRingsPlaneWithItsButtonFacingAlongThePlaneIsReportedAsUndecided() throws Exception
    {
        load(ONE_LAYER, PLAIN);
        buildRing(0, 64, 100);
        placed.put(key(7, 64, 100), Material.STONE);

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(blockAt(8, 64, 100), BlockFace.EAST, false);

        assertNull(outcome.gate());
        assertNotNull(outcome.ambiguity(), "it says the ring could face either way");
        assertTrue(outcome.ambiguity().contains("Flat"), outcome.ambiguity());
    }

    @Test
    void aBetterRingIsNotRefusedBecauseAnotherOneFitsEitherWay() throws Exception
    {
        // A, the two-layer ring in front of the DHD; B, a one-layer ring farther off in whose plane (x = 2) the DHD stands,
        // with its button facing north, along that plane: B could face east or west, and nothing says which.
        final File rings = new File(tempDir, "gate");
        final File dhdDir = new File(tempDir, "dhd");
        assertTrue(rings.mkdirs() && dhdDir.mkdirs());
        Files.write(new File(rings, "A.shape").toPath(), List.of(RING));
        Files.write(new File(rings, "Flat.shape").toPath(), List.of(ONE_LAYER));
        Files.write(new File(dhdDir, "Plain.shape").toPath(), List.of(PLAIN));
        V3ShapeRegistry.load(rings, dhdDir);
        buildRing(0, 64, 100);
        final GateGrid east = new GateGrid(2, 64, 80, BlockFace.EAST, WorldUtils.getPerpendicularRightDirection(BlockFace.EAST));
        for (int row = 0; row < 5; row++)
        {
            for (int col = 0; col < 5; col++)
            {
                if (row == 0 || row == 4 || col == 0 || col == 4)
                {
                    placed.put(key(east.x(1, col), east.y(row), east.z(1, col)), Material.OBSIDIAN);
                }
            }
        }

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false);

        assertNotNull(outcome.gate(), "the ring that is nearer and certain wins: " + outcome.ambiguity());
        assertEquals(BlockFace.NORTH, outcome.gate().getGateFacing(), "the gate in front of the DHD, not the one in whose plane it stands");
    }

    @Test
    void turningARingOnOrOffForgetsTheMissesRememberedMeanwhile() throws Exception
    {
        load(RING, PLAIN);
        DhdNegativeCache.remember(world, 0, 64, 0, BlockFace.NORTH);

        try
        {
            StargateShapeRegistry.setEnabled("Ring5", false);
        }
        catch (final RuntimeException noShapeFolderInATest)
        {
            // the choice could not be saved here; the memo is cleared before that is tried
        }

        assertFalse(DhdNegativeCache.missed(world, 0, 64, 0, BlockFace.NORTH));
        try
        {
            StargateShapeRegistry.setEnabled("Ring5", true);
        }
        catch (final RuntimeException noShapeFolderInATest)
        {
            // as above
        }
    }

    // ---- a gate build session: one ring chosen (piece 5b) -----------------------------------

    /** The same geometry as {@link #RING} under another name, so the two fit one ring of blocks equally well. */
    private static final String[] RING_TWIN = {
        "Name=Ring5Twin", "Version=3", "GateShape=", "",
        "Layer#1=",
        "[S][S][S][S][S]",
        "[S][P][P][P][S]",
        "[S][P][P][P][S]",
        "[S][P][P][P][S]",
        "[S][S][S:EP][S][S]", "",
        "Layer#2=",
        "[I][I][I][I][I]",
        "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I][I][I][I]", ""};

    /** A smaller ring than the one that stands. */
    private static final String[] RING_SMALL = {
        "Name=Small", "Version=3", "GateShape=", "",
        "Layer#1=",
        "[S][S][S]",
        "[S][P][S]",
        "[S][S:EP][S]", "",
        "Layer#2=",
        "[I][I][I]",
        "[I][I:W#1][I]",
        "[I][I][I]", ""};

    /** Loads two rings and the given DHD types, as a server with several shapes has. */
    private void loadTwoRings(final String[] second, final String[]... dhds) throws Exception
    {
        load(RING, dhds);
        Files.write(new File(tempDir, "gate/Second.shape").toPath(), List.of(second));
        V3ShapeRegistry.load(new File(tempDir, "gate"), new File(tempDir, "dhd"));
    }

    @Test
    void aSessionThatChoseOneRingFindsThatRingWhereTwoFitEqually() throws Exception
    {
        loadTwoRings(RING_TWIN, PLAIN);
        buildRing(0, 64, 100);
        final java.util.UUID builder = java.util.UUID.randomUUID();

        final DhdFirstDetection.Outcome any = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false);
        assertEquals("Ring5", any.gate().getGateShapeName(), "an open click takes the first of two rings that fit alike");

        final DhdFirstDetection.Outcome chosen = DhdFirstDetection.detectIn(builder, dhdAt(2, 64, 94), BlockFace.NORTH,
            V3ShapeRegistry.getRings().get("Ring5Twin"), null);

        assertNotNull(chosen.gate(), chosen.ambiguity());
        assertEquals("Ring5Twin", chosen.gate().getGateShapeName());
    }

    @Test
    void aSessionForARingThatIsNotStandingFindsNothingAndDoesNotHideTheRingThatIs() throws Exception
    {
        loadTwoRings(RING_SMALL, PLAIN);
        buildRing(0, 64, 100);
        final Block button = dhdAt(2, 64, 94);

        final DhdFirstDetection.Outcome chosen = DhdFirstDetection.detectIn(java.util.UUID.randomUUID(), button, BlockFace.NORTH,
            V3ShapeRegistry.getRings().get("Small"), null);
        assertNull(chosen.gate());
        assertNull(chosen.ambiguity());

        assertNotNull(DhdFirstDetection.detect(button, BlockFace.NORTH, false).gate(),
            "the miss for the chosen ring is not remembered as a miss for every ring");
    }

    @Test
    void aSessionTriesOnlyTheDhdTypeChosen() throws Exception
    {
        load(RING, PLAIN, SIGN);
        buildRing(0, 64, 100);
        placed.put(key(2, 64, 94), Material.STONE);
        placed.put(key(2, 65, 94), Material.STONE);
        placed.put(key(2, 65, 93), Material.OAK_WALL_SIGN);
        final Sign state = mock(Sign.class);
        final SignSide side = mock(SignSide.class);
        when(side.getLine(anyInt())).thenReturn("");
        when(state.getSide(Side.FRONT)).thenReturn(side);
        states.put(key(2, 65, 93), state);
        final RingShape ring = V3ShapeRegistry.getRings().get("Ring5");

        assertEquals("Plain", DhdFirstDetection.detectIn(java.util.UUID.randomUUID(), blockAt(2, 64, 93), BlockFace.NORTH, ring,
            "Plain").gate().getDhdType(), "a Plain choice binds Plain even where a sign hangs");
        assertEquals("SignDhd", DhdFirstDetection.detectIn(java.util.UUID.randomUUID(), blockAt(2, 64, 93), BlockFace.NORTH, ring,
            "SignDhd").gate().getDhdType());
    }

    @Test
    void aSessionNamingADhdTypeThatIsNotLoadedIsToldSo() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);

        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detectIn(java.util.UUID.randomUUID(), dhdAt(2, 64, 94),
            BlockFace.NORTH, V3ShapeRegistry.getRings().get("Ring5"), "Nope");

        assertNull(outcome.gate());
        assertTrue(outcome.ambiguity().contains("Nope"));
    }

    @Test
    void aPlayerPressingTwiceInAMomentIsToldToWait() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final java.util.UUID builder = java.util.UUID.randomUUID();
        final RingShape ring = V3ShapeRegistry.getRings().get("Ring5");

        assertNotNull(DhdFirstDetection.detectIn(builder, dhdAt(2, 64, 94), BlockFace.NORTH, ring, null).gate());
        assertSame(DhdFirstDetection.Outcome.WAIT, DhdFirstDetection.detectIn(builder, dhdAt(2, 64, 94), BlockFace.NORTH, ring, null));
    }

    // ---- laying a ring on a registered gate (regenerate, light order, dial spin) ----------------

    @Test
    void aRingIsLaidOnItsGateWhereItWasBuiltWithoutTheDhd() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Stargate gate = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate();
        final RingShape ring = V3ShapeRegistry.getRings().get("Ring5");
        gate.setGateDialLeverBlock(null);

        final GateRederivation.Layout layout = GateRederivation.layoutFor(gate, ring);

        assertNotNull(layout, "a ring is laid from the gate's own blocks, so a gate with no DHD still has a layout");
        assertEquals(new GateGrid(0, 64, 100, BlockFace.NORTH, WorldUtils.getPerpendicularRightDirection(BlockFace.NORTH)),
            layout.grid());
        assertFalse(layout.moved());
        assertTrue(GateRederivation.liesOnGate(gate, GateBlueprint.of(ring, layout.grid())));
    }

    @Test
    void aRingGateRecordedFacingTheOtherWayIsStillLaidOnItsBlocks() throws Exception
    {
        load(RING, PLAIN);
        buildRing(0, 64, 100);
        final Stargate gate = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate();
        final RingShape ring = V3ShapeRegistry.getRings().get("Ring5");
        gate.setGateFacing(BlockFace.SOUTH);

        final GateRederivation.Layout layout = GateRederivation.layoutFor(gate, ring);

        assertNotNull(layout);
        assertTrue(GateRederivation.liesOnGate(gate, GateBlueprint.of(ring, layout.grid())));
    }

    @Test
    void aRingThatTheGatesBlocksDoNotMakeIsNotReportedAsLaid() throws Exception
    {
        loadTwoRings(RING_SMALL, PLAIN);
        buildRing(0, 64, 100);
        final Stargate gate = DhdFirstDetection.detect(dhdAt(2, 64, 94), BlockFace.NORTH, false).gate();
        final RingShape small = V3ShapeRegistry.getRings().get("Small");
        gate.getGateStructureBlocks().removeIf(l -> l.getBlockY() > 64);

        final GateRederivation.Layout layout = GateRederivation.layoutFor(gate, small);

        assertTrue(layout == null || !GateRederivation.liesOnGate(gate, GateBlueprint.of(small, layout.grid())),
            "a 3 by 3 ring does not fit the bottom row alone");
    }

    // ---- the shipped rings and DHD types (the switch, piece 4) ---------------------------------

    /**
     * A world that answers the same way without recording what it was asked: a plain mock records every call, and searching a ring
     * as big as Massive from each of four sides makes hundreds of thousands, which a test heap cannot hold.
     */
    private void useAWorldThatDoesNotRecord()
    {
        world = mock(World.class, org.mockito.Mockito.withSettings().stubOnly());
        when(world.getName()).thenReturn("test");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv ->
        {
            reads.incrementAndGet();
            return blockAt(inv.getArgument(0, Integer.class), inv.getArgument(1, Integer.class), inv.getArgument(2, Integer.class));
        });
    }

    /** Where a shipped ring says its DHD goes, a Plain DHD built there is found by the real detector, whichever way it faces. */
    @Test
    void everyShippedRingIsFoundFromItsOwnDhdSpotWithAPlainDhdFacingEveryWay()
    {
        useAWorldThatDoesNotRecord();
        V3ShapeRegistry.load(new File("src/main/resources/shapes/gate"), new File("src/main/resources/shapes/dhd"));
        final DhdShape plain = V3ShapeRegistry.getDhds().get("Plain");
        assertEquals(5, V3ShapeRegistry.getRings().size());

        for (final RingShape ring : V3ShapeRegistry.getRings().values())
        {
            assertTrue(ring.hasDhdSpot(), ring.getShapeName() + " names where its DHD goes");
            for (final BlockFace looking : new BlockFace[] {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST})
            {
                placed.clear();
                DhdNegativeCache.clear();
                DhdRateLimit.clear();
                final String what = ring.getShapeName() + " looking " + looking;
                final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, plain, 0, 64, 0, looking,
                    GateBlueprint.DEFAULT_DHD_DISTANCE).orElseThrow();
                Block button = null;
                long frame = 0;
                for (final GateBlueprint.Cell cell : GateBlueprint.of(ring, at.ring(), plain, at.dhd()))
                {
                    if (cell.part() == GateBlueprint.Part.BUTTON)
                    {
                        button = blockAt(cell.x(), cell.y(), cell.z());
                    }
                    else
                    {
                        placed.put(key(cell.x(), cell.y(), cell.z()), cell.dhd() ? Material.STONE : Material.OBSIDIAN);
                        frame += cell.dhd() ? 0 : 1;
                    }
                }

                final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(button, at.dhd().facing(), false);

                assertNotNull(outcome.gate(), what + ": " + outcome.ambiguity());
                assertEquals(ring.getShapeName(), outcome.gate().getGateShapeName(), what);
                assertEquals("Plain", outcome.gate().getDhdType(), what);
                assertEquals(frame, outcome.gate().getGateStructureBlocks().size(), what + ": the whole frame");
            }
        }
    }

    /** The same ring, found at the DHD's default spot, lays back on its gate exactly where it was built. */
    @Test
    void aShippedRingIsLaidBackOnItsGateWhereItWasBuilt()
    {
        useAWorldThatDoesNotRecord();
        V3ShapeRegistry.load(new File("src/main/resources/shapes/gate"), new File("src/main/resources/shapes/dhd"));
        final DhdShape plain = V3ShapeRegistry.getDhds().get("Plain");

        for (final RingShape ring : V3ShapeRegistry.getRings().values())
        {
            placed.clear();
            DhdNegativeCache.clear();
            DhdRateLimit.clear();
            final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, plain, 0, 64, 0, BlockFace.SOUTH,
                GateBlueprint.DEFAULT_DHD_DISTANCE).orElseThrow();
            Block button = null;
            for (final GateBlueprint.Cell cell : GateBlueprint.of(ring, at.ring(), plain, at.dhd()))
            {
                if (cell.part() == GateBlueprint.Part.BUTTON)
                {
                    button = blockAt(cell.x(), cell.y(), cell.z());
                }
                else
                {
                    placed.put(key(cell.x(), cell.y(), cell.z()), cell.dhd() ? Material.STONE : Material.OBSIDIAN);
                }
            }
            final Stargate gate = DhdFirstDetection.detect(button, at.dhd().facing(), false).gate();
            assertNotNull(gate, ring.getShapeName());

            final GateRederivation.Layout layout = GateRederivation.layoutFor(gate, ring);

            assertNotNull(layout, ring.getShapeName());
            assertTrue(GateRederivation.liesOnGate(gate, GateBlueprint.of(ring, layout.grid())), ring.getShapeName());
        }
    }
}
