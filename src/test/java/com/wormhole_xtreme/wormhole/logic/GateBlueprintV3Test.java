package com.wormhole_xtreme.wormhole.logic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Cell;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Part;
import com.wormhole_xtreme.wormhole.model.DhdShape;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.preview.BuildGuide;

/**
 * Preview, placement and the build guide working from a version 3 ring and a DHD type (plan #46, piece 5),
 * with test fixtures: every shipped shape is still version 2, and none of this is reached from one.
 */
class GateBlueprintV3Test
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

    /** The ring says where its DHD goes: layer 4, beside the ring at floor level. */
    private static final String[] RING_WITH_SPOT = {
        "Name=Ring5Spot", "Version=3", "GateShape=", "",
        "Layer#1=",
        "[S][S][S][S][S]",
        "[S][P][P][P][S]",
        "[S][P][P][P][S]",
        "[S][P][P][P][S]",
        "[S][S][S:EP][S][S]", "",
        "Layer#2=", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "",
        "Layer#3=", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "",
        "Layer#4=", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I][I:DHD][I]", ""};

    private static final String[] PLAIN = {"Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"};

    private static final String[] SIGN = {"Name=Sign", "Version=3", "Type=DHD", "Layer#1=", "[S:D]", "[S:A]"};

    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));
    }

    @AfterEach
    void tearDown() throws Exception
    {
        PluginTestSupport.remove();
    }

    private static Set<String> keys(final List<Cell> cells)
    {
        final Set<String> keys = new HashSet<>();
        for (final Cell c : cells)
        {
            assertTrue(keys.add(c.x() + "," + c.y() + "," + c.z()), "two blocks in one cell: " + c);
        }
        return keys;
    }

    @Test
    void aStandAtANamedHolderIsTheStandWhereAPlayerLookingThatWayWouldHaveIt()
    {
        final RingShape ring = new RingShape(RING);
        final DhdShape dhd = new DhdShape(PLAIN);

        // The player at 0 64 0 looks south, so the holder is one ahead (0 64 1) and its button faces north.
        assertEquals(GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 6),
            GateBlueprint.ringStandAt(ring, dhd, 0, 64, 1, BlockFace.NORTH, 6));
        assertEquals(GateBlueprint.ringStand(ring, dhd, 10, 70, -5, BlockFace.EAST, 3),
            GateBlueprint.ringStandAt(ring, dhd, 11, 70, -5, BlockFace.WEST, 3));
        assertEquals(Optional.empty(), GateBlueprint.ringStandAt(ring, dhd, 0, 64, 1, BlockFace.NORTH, 0));
    }

    @Test
    void aRingWithNoSpotStandsBehindItsDhdCentredOnItsColumnAndNoBlocksOverlap()
    {
        final RingShape ring = new RingShape(RING);
        final DhdShape dhd = new DhdShape(PLAIN);

        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();
        final List<Cell> cells = GateBlueprint.of(ring, at.ring(), dhd, at.dhd());

        assertEquals(BlockFace.NORTH, at.ring().facing(), "the ring faces the player, who looks south");
        assertEquals(BlockFace.NORTH, at.dhd().facing());
        keys(cells);
        final Cell button = cells.stream().filter(c -> c.part() == Part.BUTTON).findFirst().orElseThrow();
        assertTrue(button.dhd());
        assertEquals(0, button.x());
        assertEquals(64, button.y());
        assertEquals(0, button.z(), "the holder is one ahead (z 1) and the button one nearer the player");
        assertEquals(List.of(), cells.stream().filter(c -> c.part() == Part.BUTTON && !c.dhd()).toList());
        final int minX = cells.stream().filter(c -> !c.dhd()).mapToInt(Cell::x).min().orElseThrow();
        final int maxX = cells.stream().filter(c -> !c.dhd()).mapToInt(Cell::x).max().orElseThrow();
        assertEquals(0, (minX + maxX) / 2, "the ring is centred on the DHD's column");
        assertTrue(cells.stream().filter(c -> !c.dhd()).allMatch(c -> c.z() == 5), "the ring's front plane is 4 behind the holder");
        assertEquals(16, cells.stream().filter(c -> !c.dhd() && c.part() == Part.FRAME).count());
    }

    @Test
    void aSignDhdAddsItsFrameAndItsSign()
    {
        final RingShape ring = new RingShape(RING);
        final DhdShape sign = new DhdShape(SIGN);

        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, sign, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();
        final List<Cell> cells = GateBlueprint.of(ring, at.ring(), sign, at.dhd());

        assertEquals(1, cells.stream().filter(c -> c.part() == Part.DIAL_SIGN).count());
        assertEquals(1, cells.stream().filter(c -> c.part() == Part.BUTTON).count());
        assertEquals(2, cells.stream().filter(c -> c.dhd() && c.part() == Part.FRAME).count(), "the holder of the button and of the sign");
        keys(cells);
    }

    @Test
    void aRingThatNamesASpotIsStoodSoThatSpotIsTheDhdsHolder()
    {
        final RingShape ring = new RingShape(RING_WITH_SPOT);
        final DhdShape dhd = new DhdShape(PLAIN);

        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();

        final int[] spot = ring.getDhdPosition();
        assertEquals(1, at.ring().z(ring.getDhdLayer(), spot[2]) , "the spot is the holder, one ahead of the player");
        assertEquals(at.dhd().x(1, 0), at.ring().x(ring.getDhdLayer(), spot[2]));
        assertEquals(64, at.ring().y(spot[1]));
        keys(GateBlueprint.of(ring, at.ring(), dhd, at.dhd()));
    }

    @Test
    void aDhdInTheOpeningTheWooshOrTheExitIsRefused()
    {
        // The spot is in layer 4; put it in the ring's woosh instead: layer 2's middle cell.
        final String[] file = {"Name=Bad", "Version=3", "GateShape=", "",
            "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", "",
            "Layer#2=", "[I][I][I][I][I]", "[I][I][I][I][I]", "[I][I][I:W#1:DHD][I][I]", "[I][I][I][I][I]", "[I][I][I][I][I]", ""};
        final RingShape ring = new RingShape(file);
        assertTrue(ring.hasDhdSpot());

        assertEquals(Optional.empty(), GateBlueprint.ringStand(ring, new DhdShape(PLAIN), 0, 64, 0, BlockFace.SOUTH, 4),
            "the DHD would stand in the woosh");

        final String[] inExit = {"Name=Bad2", "Version=3", "GateShape=", "",
            "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP:DHD][S][S]", ""};
        assertEquals(Optional.empty(), GateBlueprint.ringStand(new RingShape(inExit), new DhdShape(PLAIN), 0, 64, 0, BlockFace.SOUTH, 4),
            "the DHD would stand on the arrival cell");
    }

    @Test
    void theDistanceMustBeWithinTheDhdTypesRange()
    {
        final RingShape ring = new RingShape(RING);
        final DhdShape near = new DhdShape(new String[] {"Name=Near", "Version=3", "Type=DHD", "RANGE=5", "Layer#1=", "[S:A]"});

        assertTrue(GateBlueprint.ringStand(ring, near, 0, 64, 0, BlockFace.SOUTH, 5).isPresent());
        assertTrue(GateBlueprint.ringStand(ring, near, 0, 64, 0, BlockFace.SOUTH, 6).isEmpty());
        assertTrue(GateBlueprint.ringStand(ring, near, 0, 64, 0, BlockFace.SOUTH, 0).isEmpty(), "at least one block behind");
    }

    @Test
    void everyFacingStandsTheSameShapeTurned()
    {
        final RingShape ring = new RingShape(RING);
        final DhdShape dhd = new DhdShape(PLAIN);
        for (final BlockFace looking : new BlockFace[] {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST})
        {
            final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 10, 64, 10, looking, 4).orElseThrow();
            final List<Cell> cells = GateBlueprint.of(ring, at.ring(), dhd, at.dhd());
            assertEquals(16 + 1 + 1, cells.size(), looking.toString());
            keys(cells);
            assertEquals(9, GateBlueprint.openingOf(ring, at.ring()).size(), "the opening is a ring's own, drawn as a version 2 shape's is");
            assertEquals(9, GateBlueprint.wooshOf(ring, at.ring()).size());
        }
    }

    @Test
    void theBuildGuideNamesTheButtonAndCountsWhatIsMissing()
    {
        final RingShape ring = new RingShape(RING);
        final DhdShape sign = new DhdShape(SIGN);
        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, sign, 0, 64, 0, BlockFace.SOUTH, 4).orElseThrow();
        final List<Cell> cells = GateBlueprint.of(ring, at.ring(), sign, at.dhd());
        final GateBlueprint.Palette palette = new GateBlueprint.Palette(Material.OBSIDIAN, null, Material.GLOWSTONE, Material.WATER,
            Material.GLASS, Material.OAK_WALL_SIGN);

        final List<BuildGuide.Need> needs = BuildGuide.needs(cells, palette, palette, c -> Material.AIR);

        assertEquals(cells.size(), needs.stream().mapToInt(BuildGuide.Need::toPlace).sum(), "nothing is built yet");
        assertTrue(needs.stream().anyMatch(n -> n.name().equals("button or lever") && n.count() == 1));
        assertTrue(needs.stream().anyMatch(n -> n.name().contains("sign") && n.count() == 1));
        assertEquals(BuildGuide.State.PLACED, BuildGuide.of(cells.stream().filter(c -> c.part() == Part.BUTTON).findFirst().orElseThrow(),
            palette, Material.STONE_BUTTON));
        assertFalse(needs.isEmpty());
    }

    /** A ring three layers deep: its front layer has a frame block, which must not land on the DHD. */
    private static final String[] DEEP_RING = {
        "Name=Deep", "Version=3", "GateShape=", "",
        "Layer#1=", "[S][S][S]", "[S][P][S]", "[S][S:EP][S]", "",
        "Layer#2=", "[I][I][I]", "[I][I][I]", "[I][I][I]", "",
        "Layer#3=", "[S][S][S]", "[I][I][I]", "[I][I][I]", ""};

    @Test
    void aDeepRingStepsBackSoNoLayerLandsOnTheDhdWhateverTheRequestedDistance()
    {
        final RingShape ring = new RingShape(DEEP_RING);
        final DhdShape dhd = new DhdShape(PLAIN);

        final GateBlueprint.RingStand at = GateBlueprint.ringStand(ring, dhd, 0, 64, 0, BlockFace.SOUTH, 1).orElseThrow();
        final List<Cell> cells = GateBlueprint.of(ring, at.ring(), dhd, at.dhd());

        keys(cells);
        assertEquals(11, cells.stream().filter(c -> !c.dhd() && c.part() == Part.FRAME).count(),
            "all the ring's frame, the third layer's too: no layer of a ring is taken for the DHD's");
        assertTrue(cells.stream().filter(c -> !c.dhd()).allMatch(c -> c.z() > 1), "and every ring block is behind the DHD's holder (z 1)");
        assertTrue(cells.stream().filter(c -> !c.dhd()).anyMatch(c -> c.z() == 2), "the third layer stands just behind it");
    }

    @Test
    void aDeepRingTheDhdsRangeCannotReachIsRefused()
    {
        final RingShape ring = new RingShape(DEEP_RING);
        final DhdShape near = new DhdShape(new String[] {"Name=Near", "Version=3", "Type=DHD", "RANGE=2", "Layer#1=", "[S:A]"});

        assertTrue(GateBlueprint.ringStand(ring, near, 0, 64, 0, BlockFace.SOUTH, 1).isEmpty(), "it needs 3 blocks of depth, the type allows 2");
    }

    @Test
    void aDhdOnTheRingsOwnFrameIsRefusedSoNoCellHoldsTwoBlocks()
    {
        final String[] onFrame = {"Name=OnFrame", "Version=3", "GateShape=", "",
            "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S:DHD][S]", ""};
        assertTrue(GateBlueprint.ringStand(new RingShape(onFrame), new DhdShape(PLAIN), 0, 64, 0, BlockFace.SOUTH, 4).isEmpty());
    }
}
