package com.wormhole_xtreme.wormhole.logic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Cell;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Palette;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Part;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;

/**
 * Where the build preview puts a shape's blocks.
 *
 * <p>A preview is only worth following if a gate built to it is detected. The blueprint and
 * detection share {@link GateGrid}, but the blueprint also chooses which cells to show and where
 * the button goes, so every shipped shape is built from its blueprint here and handed to
 * {@link StargateHelper#checkStargate}.
 */
class GateBlueprintTest
{
    private static final Path SHAPE_DIR = Paths.get("src/test/resources/shapes/legacy");

    private static final BlockFace[] LOOKS = { BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST };

    private final Map<String, Material> placed = new HashMap<>();
    private final Map<String, Block> blocks = new HashMap<>();
    private World world;

    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));
        world = mock(World.class);
        when(world.getName()).thenReturn("test");
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> blockAt(
            inv.getArgument(0, Integer.class), inv.getArgument(1, Integer.class), inv.getArgument(2, Integer.class)));
    }

    @AfterEach
    void tearDown() throws Exception
    {
        PluginTestSupport.remove();
    }

    private static String key(final int x, final int y, final int z)
    {
        return x + "," + y + "," + z;
    }

    private Block blockAt(final int x, final int y, final int z)
    {
        return blocks.computeIfAbsent(key(x, y, z), k ->
        {
            final Block b = mock(Block.class);
            when(b.getX()).thenReturn(x);
            when(b.getY()).thenReturn(y);
            when(b.getZ()).thenReturn(z);
            when(b.getWorld()).thenReturn(world);
            when(b.getLocation()).thenReturn(new Location(world, x, y, z));
            when(b.getType()).thenAnswer(inv -> placed.getOrDefault(k, Material.AIR));
            when(b.getRelative(any(BlockFace.class))).thenAnswer(inv ->
            {
                final BlockFace face = inv.getArgument(0, BlockFace.class);
                return blockAt(x + face.getModX(), y + face.getModY(), z + face.getModZ());
            });
            return b;
        });
    }

    private static Stargate3DShape shape(final String name) throws Exception
    {
        return new Stargate3DShape(Files.readAllLines(SHAPE_DIR.resolve(name + ".shape")).toArray(new String[0]));
    }

    private static List<String> shippedShapes() throws Exception
    {
        try (Stream<Path> files = Files.list(SHAPE_DIR))
        {
            return files.map(p -> p.getFileName().toString())
                .filter(n -> n.endsWith(".shape"))
                .map(n -> n.substring(0, n.length() - ".shape".length()))
                .sorted()
                .toList();
        }
    }

    private static Cell only(final List<Cell> cells, final Part part)
    {
        final List<Cell> found = cells.stream().filter(c -> c.part() == part).toList();
        assertEquals(1, found.size(), "one " + part + " in " + cells.size() + " cells");
        return found.get(0);
    }

    /**
     * Every shipped shape, built exactly to its preview facing each way, is a gate.
     *
     * <p>A preview drawn one column over, a layer back or with its button on the wrong face would
     * look right and lead a builder to a frame nothing ever detects.
     */
    @Test
    void everyShippedShapeBuiltToItsPreviewIsDetected() throws Exception
    {
        final List<String> names = shippedShapes();
        assertEquals(9, names.size(), "the shapes read: " + names);
        for (final String name : names)
        {
            for (final BlockFace looking : LOOKS)
            {
                placed.clear();
                blocks.clear();
                final Stargate3DShape s = shape(name);
                final GateGrid grid = GateBlueprint.inFrontOf(s, 10, 64, -20, looking);
                final List<Cell> cells = GateBlueprint.of(s, grid);
                final Palette palette = Palette.of(s, null);
                for (final Cell cell : cells)
                {
                    if ((cell.part() == Part.FRAME) || (cell.part() == Part.CHEVRON))
                    {
                        placed.put(key(cell.x(), cell.y(), cell.z()), palette.materialOf(cell));
                    }
                }
                final Cell button = only(cells, Part.BUTTON);

                assertNotNull(StargateHelper.checkStargate(blockAt(button.x(), button.y(), button.z()),
                    grid.facing(), s), name + " built looking " + looking + " should be a gate");
            }
        }
    }

    /** And a blueprint missing any one of its frame blocks is not, so the test above can fail. */
    @Test
    void theSameFrameWithOneBlockLeftOutIsNotAGate() throws Exception
    {
        final Stargate3DShape s = shape("Standard");
        final GateGrid grid = GateBlueprint.inFrontOf(s, 0, 64, 0, BlockFace.NORTH);
        final List<Cell> cells = GateBlueprint.of(s, grid);
        cells.stream().filter(c -> c.part() == Part.FRAME).skip(1)
            .forEach(c -> placed.put(key(c.x(), c.y(), c.z()), Material.OBSIDIAN));
        final Cell button = only(cells, Part.BUTTON);

        assertNull(StargateHelper.checkStargate(blockAt(button.x(), button.y(), button.z()), grid.facing(), s));
    }

    /**
     * The preview stands in front of the player, with its button straight ahead and facing them.
     *
     * <p>The DHD in the very next block, as asked for in testing, with its button where the
     * player stands; its bottom row level with their feet, so it is built on the ground they
     * stand on. Massive's kawoosh reaches six layers past its DHD, and is not counted.
     */
    @Test
    void thePreviewStandsInFrontOfThePlayerWithItsButtonFacingThem() throws Exception
    {
        for (final String name : shippedShapes())
        {
            for (final BlockFace looking : LOOKS)
            {
                final Stargate3DShape s = shape(name);
                final GateGrid grid = GateBlueprint.inFrontOf(s, 10, 64, -20, looking);
                final List<Cell> cells = GateBlueprint.of(s, grid);
                final Cell button = only(cells, Part.BUTTON);
                final String where = name + " looking " + looking;

                assertEquals(looking.getOppositeFace(), grid.facing(), where + ": the button faces the player");
                assertEquals(0, ((button.x() - 10) * looking.getModZ()) - ((button.z() + 20) * looking.getModX()),
                    where + ": the button is straight ahead");
                assertEquals(0, ((button.x() - 10) * looking.getModX()) + ((button.z() + 20) * looking.getModZ()),
                    where + ": the button is in the block the player stands in");
                final int nearest = cells.stream().filter(c -> (c.part() != Part.BUTTON) && (c.part() != Part.DIAL_SIGN))
                    .mapToInt(c -> ((c.x() - 10) * looking.getModX()) + ((c.z() + 20) * looking.getModZ()))
                    .min().orElseThrow();
                assertEquals(1, nearest, where + ": the DHD in the block in front");
                assertEquals(64, cells.stream().mapToInt(Cell::y).min().orElseThrow(),
                    where + ": the bottom row is level with the player's feet");
            }
        }
    }

    /**
     * A shape with frame blocks nearer the player than its DHD stands back far enough to put
     * those in the block in front instead.
     *
     * <p>No shipped shape has one: each DHD is in its nearest built layer. So Standard is edited
     * here to hang its DHD two layers back.
     */
    @Test
    void aShapeWithFrameNearerThanItsDhdStandsFurtherBack() throws Exception
    {
        final List<String> lines = new ArrayList<>(Files.readAllLines(SHAPE_DIR.resolve("Standard.shape")));
        final int layer2 = lines.indexOf("Layer#2=");
        // The marker taken off layer 4, and put on the same cell of layer 2.
        lines.replaceAll(line -> line.startsWith("#") ? line : line.replace("[S:A]", "[S]"));
        lines.set(layer2 + 6, "[I][I][I:W#1][I:W#1][I:W#1][S:A][I]");
        final Stargate3DShape s = new Stargate3DShape(lines.toArray(new String[0]));
        assertEquals(2, s.getShapeActivationLayer(), "the edit moved the DHD");

        final List<Cell> cells = GateBlueprint.of(s, GateBlueprint.inFrontOf(s, 0, 64, 0, BlockFace.SOUTH));

        assertEquals(1, cells.stream().mapToInt(Cell::z).min().orElseThrow(),
            "layer 4's frame blocks are the nearest, in the block in front");
    }

    /** Each chevron carries the wave that lights it, so a test activation can light them in order. */
    @Test
    void theChevronsCarryTheWaveThatLightsThem() throws Exception
    {
        final Stargate3DShape s = shape("Standard");
        final List<Cell> cells = GateBlueprint.of(s, GateBlueprint.inFrontOf(s, 0, 64, 0, BlockFace.NORTH));

        final Set<Integer> waves = cells.stream().map(Cell::wave).filter(w -> w > 0)
            .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(Set.of(1, 2, 3, 4, 5, 6, 7, 8), waves);
        assertEquals(8, cells.stream().filter(c -> c.wave() > 0).count(), "one block a wave in Standard");
    }

    /** A sign-dial shape shows its sign in front of the holder; a button-dial shape has none. */
    @Test
    void aSignDialShapeShowsItsSignAndAButtonShapeDoesNot() throws Exception
    {
        final Stargate3DShape dial = shape("StandardSignDial");
        final GateGrid grid = GateBlueprint.inFrontOf(dial, 0, 64, 0, BlockFace.WEST);
        final Cell sign = only(GateBlueprint.of(dial, grid), Part.DIAL_SIGN);

        final int[] holder = dial.getShapeLayers().get(4).getLayerDialSignPosition();
        assertEquals(grid.x(4, holder[2]) + grid.facing().getModX(), sign.x());
        assertEquals(grid.z(4, holder[2]) + grid.facing().getModZ(), sign.z());

        final Stargate3DShape standard = shape("Standard");
        assertTrue(GateBlueprint.of(standard, GateBlueprint.inFrontOf(standard, 0, 64, 0, BlockFace.WEST)).stream()
            .noneMatch(c -> c.part() == Part.DIAL_SIGN));
    }

    /** A lit frame cell is drawn in the chevron material where the gate has one, and frame where it has none. */
    @Test
    void aChevronIsDrawnInTheChevronMaterialOnlyWhereThereIsOne()
    {
        final Cell lit = new Cell(0, 0, 0, Part.FRAME, 3);
        final Cell plain = new Cell(0, 0, 0, Part.FRAME, 0);
        final Palette withChevrons = new Palette(Material.OBSIDIAN, Material.REDSTONE_LAMP, Material.GLOWSTONE, Material.WATER, Material.STONE, Material.OAK_WALL_SIGN);
        final Palette without = new Palette(Material.OBSIDIAN, null, Material.GLOWSTONE, Material.WATER, Material.STONE, Material.OAK_WALL_SIGN);

        assertEquals(Material.REDSTONE_LAMP, withChevrons.materialOf(lit));
        assertEquals(Material.OBSIDIAN, withChevrons.materialOf(plain));
        assertEquals(Material.OBSIDIAN, without.materialOf(lit));
        assertEquals(Material.OBSIDIAN, without.materialOf(new Cell(0, 0, 0, Part.CHEVRON, 0)));
    }

    /**
     * An {@code [S:C]} chevron reaches the blueprint marked lenient, and a {@code [C]} one does not.
     *
     * <p>Both land in the shape's chevron list, so without the mark the build guide held an
     * {@code [S:C]} cell to the strict rule: a gate built with the frame material there was
     * detected, but the guide never called it built.
     */
    @Test
    void aLenientChevronReachesTheBlueprintMarkedSo() throws Exception
    {
        final List<String> lines = new ArrayList<>();
        for (final String line : Files.readAllLines(SHAPE_DIR.resolve("Standard.shape")))
        {
            lines.add(line.trim().startsWith("#") ? line
                : line.replace("[S:L#1]", "[S:C:L#1]").replace("[S:L#2]", "[C:L#2]"));
        }
        final Stargate3DShape s = new Stargate3DShape(lines.toArray(new String[0]));
        final List<Cell> chevrons = GateBlueprint.of(s, GateBlueprint.inFrontOf(s, 0, 64, 0, BlockFace.NORTH))
            .stream().filter(c -> c.part() == Part.CHEVRON).toList();

        assertEquals(2, chevrons.size(), "one [S:C] and one [C]: " + chevrons);
        assertTrue(chevrons.stream().anyMatch(c -> (c.wave() == 1) && c.lenient()), "the [S:C] cell is lenient");
        assertTrue(chevrons.stream().anyMatch(c -> (c.wave() == 2) && !c.lenient()), "the [C] cell stays strict");
    }

    /** The nearest cardinal direction to a yaw, as Minecraft counts it: 0 is south, 90 west. */
    @Test
    void aYawIsReadAsTheNearestCardinalDirection()
    {
        assertEquals(BlockFace.SOUTH, GateBlueprint.facingOf(0f));
        assertEquals(BlockFace.SOUTH, GateBlueprint.facingOf(44f));
        assertEquals(BlockFace.WEST, GateBlueprint.facingOf(46f));
        assertEquals(BlockFace.NORTH, GateBlueprint.facingOf(180f));
        assertEquals(BlockFace.NORTH, GateBlueprint.facingOf(-180f));
        assertEquals(BlockFace.EAST, GateBlueprint.facingOf(-90f));
        assertEquals(BlockFace.EAST, GateBlueprint.facingOf(270f));
    }

    /**
     * The DHD is the button, the sign, and frame cells in layers with no opening and no chevron.
     *
     * <p>Standard's DHD stands apart, so all of it hides. Horizontal's DHD blocks are part of its
     * ring's edge, so only the button counts, and hiding the DHD leaves no hole in the ring.
     */
    @Test
    void theDhdIsWhatStandsApartFromTheRing() throws Exception
    {
        final Stargate3DShape s = shape("Standard");
        final List<Cell> cells = GateBlueprint.of(s, GateBlueprint.inFrontOf(s, 0, 64, 0, BlockFace.NORTH));
        assertEquals(3, cells.stream().filter(Cell::dhd).count(), "its block, the lever's block, and the button");
        assertTrue(cells.stream().filter(c -> c.wave() > 0).noneMatch(Cell::dhd), "no chevron is the DHD's");

        final Stargate3DShape flat = shape("Horizontal");
        final List<Cell> flatCells = GateBlueprint.of(flat, GateBlueprint.inFrontOf(flat, 0, 64, 0, BlockFace.NORTH));
        assertEquals(List.of(Part.BUTTON), flatCells.stream().filter(Cell::dhd).map(Cell::part).toList());
    }

    /**
     * Each cell knows the shape layer it is built in: along the facing it stands that many layers from
     * the first, and a button or sign one further, on the front of its layer's block.
     */
    @Test
    void eachCellKnowsItsLayer() throws Exception
    {
        for (final String name : List.of("Standard", "Grand", "Massive", "StandardSignDial"))
        {
            final Stargate3DShape s = shape(name);
            final GateGrid grid = GateBlueprint.inFrontOf(s, 0, 64, 0, BlockFace.NORTH);
            assertEquals(BlockFace.SOUTH, grid.facing());
            final List<Cell> all = new ArrayList<>(GateBlueprint.of(s, grid));
            all.addAll(GateBlueprint.openingOf(s, grid));
            all.addAll(GateBlueprint.wooshOf(s, grid));
            for (final Cell cell : all)
            {
                final boolean front = (cell.part() == Part.BUTTON) || (cell.part() == Part.DIAL_SIGN);
                assertTrue(cell.layer() >= 1, name + " " + cell);
                assertEquals(grid.oz() + (cell.layer() - 1) + (front ? 1 : 0), cell.z(), name + " " + cell);
            }
            assertTrue(all.stream().map(Cell::layer).distinct().count() > 1, name + " has more than one layer");
        }
    }

    /** The opening is listed apart from what a builder places, one cell for each [P]. */
    @Test
    void theOpeningIsListedApart() throws Exception
    {
        final Stargate3DShape s = shape("Standard");
        final GateGrid grid = GateBlueprint.inFrontOf(s, 0, 64, 0, BlockFace.NORTH);

        final List<Cell> opening = GateBlueprint.openingOf(s, grid);

        assertEquals(21, opening.size());
        assertTrue(opening.stream().allMatch(c -> c.part() == Part.PORTAL));
        assertTrue(GateBlueprint.of(s, grid).stream().noneMatch(c -> c.part() == Part.PORTAL));
        assertEquals(Material.WATER, Palette.of(s, null).materialOf(opening.get(0)));
    }

    /** One role of a palette changes, and the rest stay as they were. */
    @Test
    void aPaletteChangesOneRoleAtATime()
    {
        final Palette palette = new Palette(Material.OBSIDIAN, null, Material.GLOWSTONE, Material.WATER,
            Material.STONE, Material.OAK_WALL_SIGN);

        final Palette gold = palette.with(GateBlueprint.Role.FRAME, Material.GOLD_BLOCK);

        assertEquals(Material.GOLD_BLOCK, gold.structure());
        assertEquals(palette.with(GateBlueprint.Role.FRAME, Material.OBSIDIAN), palette);
        assertEquals(Material.IRON_BLOCK, palette.with(GateBlueprint.Role.IRIS, Material.IRON_BLOCK).iris());
        assertEquals(GateBlueprint.Role.CHEVRON, GateBlueprint.Role.named("Chevron"));
    }

    /**
     * A role is named with a dash, and still answers to the bare word.
     *
     * <p>{@code gate preview material} takes either a material group to redress in or one role
     * to change, in the same slot, so tab completion offered the six roles and every group's
     * name in one list with nothing to tell them apart. A role is an option rather than a
     * value, and every other option in these commands wears a dash, so roles wear one too.
     *
     * <p>The bare word goes on working. Nobody's muscle memory is worth breaking over a
     * completion list, which is the same bargain {@code materials} got when it became
     * {@code needs}.
     */
    @Test
    void aRoleIsNamedWithADashAndStillAnswersToTheBareWord()
    {
        assertEquals("-iris", GateBlueprint.Role.IRIS.option());
        assertEquals(GateBlueprint.Role.IRIS, GateBlueprint.Role.named("-iris"));
        assertEquals(GateBlueprint.Role.IRIS, GateBlueprint.Role.named("-IRIS"));
        assertEquals(GateBlueprint.Role.IRIS, GateBlueprint.Role.named("iris"),
            "the old form, which servers and notes are full of");

        assertNull(GateBlueprint.Role.named("-"), "a dash alone names no role");
        assertNull(GateBlueprint.Role.named("--iris"), "and one dash is the marker, not any number");
        assertNull(GateBlueprint.Role.named("Atlantis"), "a group's name is not a role either way");
        assertNull(GateBlueprint.Role.named(null));
    }
}
