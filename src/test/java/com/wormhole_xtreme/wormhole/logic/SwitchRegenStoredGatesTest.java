package com.wormhole_xtreme.wormhole.logic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import java.util.stream.Stream;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.model.MaterialGroupRegistry;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateShape;
import com.wormhole_xtreme.wormhole.model.StargateYamlManager;
import com.wormhole_xtreme.wormhole.model.StargateShapeLayer;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.utils.WorldUtils;

/**
 * {@code /wormhole regen} of a gate stored by 1.14, once its shape has become a ring and a DHD type (plan #46, piece 4).
 *
 * <p>A gate stored before 2.0 has its iris lever, redstone and sign where its old shape hung them, and regenerating it
 * must leave them exactly there. Horizontal's sit beside the button, where the Plain and Sign DHD types put them under
 * it, so a regen that re-read the type moved the iris lever into the ground, or found no gate when what is under the
 * button cannot hold one.
 *
 * <p>Each gate is built into a block map from the frozen version 2 shape file, detected the version 2 way as 1.14 did,
 * and then made what loading it after the switch makes it: the ring of that name, with the DHD type an old paired name
 * stands for. Detection is real, against the shipped rings.
 */
class SwitchRegenStoredGatesTest
{
    private static final Path LEGACY = Paths.get("src/test/resources/shapes/legacy");

    @org.junit.jupiter.api.io.TempDir
    File dataFolder;

    private final Map<String, Material> placed = new HashMap<>();
    private final Map<String, StargateShape> versionTwoShapes = new HashMap<>();
    private World world;
    private WormholeXTreme plugin;

    @BeforeEach
    void setUp() throws Exception
    {
        plugin = mock(WormholeXTreme.class);
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        PluginTestSupport.install(plugin);
        MaterialGroupRegistry.load(null);
        versionTwoShapes.clear();
        versionTwoShapes.putAll(StargateShapeRegistry.getStargateShapes());
        StargateShapeRegistry.getStargateShapes().clear();
        V3ShapeRegistry.clear();
        V3ShapeRegistry.load(new File("src/main/resources/shapes/gate"), new File("src/main/resources/shapes/dhd"));
        placed.clear();
        // stubOnly: detection reads tens of thousands of blocks, and a recorded call each would fill a test JVM heap.
        world = mock(World.class, org.mockito.Mockito.withSettings().stubOnly());
        when(world.getName()).thenReturn("test");
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv ->
            blockAt(inv.getArgument(0, Integer.class), inv.getArgument(1, Integer.class), inv.getArgument(2, Integer.class)));
    }

    @AfterEach
    void tearDown() throws Exception
    {
        V3ShapeRegistry.clear();
        StargateShapeRegistry.getStargateShapes().clear();
        StargateShapeRegistry.getStargateShapes().putAll(versionTwoShapes);
        PluginTestSupport.forgetAllGates();
        PluginTestSupport.remove();
    }

    private static String key(final int x, final int y, final int z)
    {
        return x + "," + y + "," + z;
    }

    /**
     * A block that reads its material out of the map. A proxy rather than a mock: detection reads thousands of blocks on the
     * big rings, and a mock each fills the heap of a test JVM on a small runner.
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
                case "getType" -> placed.getOrDefault(key(x, y, z), Material.AIR);
                case "getRelative" ->
                {
                    final BlockFace face = (BlockFace) args[0];
                    yield blockAt(x + face.getModX(), y + face.getModY(), z + face.getModZ());
                }
                case "hashCode" -> key(x, y, z).hashCode();
                case "equals" -> args[0] instanceof Block o && o.getX() == x && o.getY() == y && o.getZ() == z;
                case "toString" -> "Block{" + key(x, y, z) + "}";
                default -> null;
            });
    }

    private static Stargate3DShape legacy(final String name) throws Exception
    {
        return new Stargate3DShape(Files.readAllLines(LEGACY.resolve(name + ".shape")).toArray(new String[0]));
    }

    /** Builds a version 2 shape into the block map and returns the button a player pressed. */
    private Block build(final Stargate3DShape s, final BlockFace facing, final int ox, final int oy, final int oz)
    {
        final BlockFace right = WorldUtils.getPerpendicularRightDirection(facing);
        final List<StargateShapeLayer> layers = s.getShapeLayers();
        final Material struct = s.getShapeStructureMaterial();
        for (int layerIdx = 1; layerIdx < layers.size(); layerIdx++)
        {
            final StargateShapeLayer layer = layers.get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            for (final Integer[] pos : layer.getLayerBlockPositions())
            {
                place(ox, oy, oz, facing, right, layerIdx, pos, struct);
            }
            for (final Integer[] pos : layer.getLayerChevronPositions())
            {
                place(ox, oy, oz, facing, right, layerIdx, pos, struct);
            }
        }
        // A sign dial's sign hangs on the front of its holder, as a player hung it.
        for (int layerIdx = 1; layerIdx < layers.size(); layerIdx++)
        {
            final StargateShapeLayer layer = layers.get(layerIdx);
            final int[] dPos = (layer == null) ? new int[0] : layer.getLayerDialSignPosition();
            if (dPos.length >= 3)
            {
                final int sx = ox + (layerIdx - 1) * facing.getModX() + dPos[2] * right.getModX() + facing.getModX();
                final int sz = oz + (layerIdx - 1) * facing.getModZ() + dPos[2] * right.getModZ() + facing.getModZ();
                placed.put(key(sx, oy + dPos[1], sz), Material.OAK_WALL_SIGN);
            }
        }
        final int actIdx = s.getShapeActivationLayer();
        final int[] aPos = layers.get(actIdx).getLayerActivationPosition();
        final int hx = ox + (actIdx - 1) * facing.getModX() + aPos[2] * right.getModX();
        final int hy = oy + aPos[1];
        final int hz = oz + (actIdx - 1) * facing.getModZ() + aPos[2] * right.getModZ();
        // The button itself, which a regeneration needs to find still standing where the gate stored it.
        final Block button = blockAt(hx, hy, hz).getRelative(facing);
        placed.put(key(button.getX(), button.getY(), button.getZ()), Material.STONE_BUTTON);
        return button;
    }

    private void place(final int ox, final int oy, final int oz, final BlockFace facing, final BlockFace right,
        final int layerIdx, final Integer[] pos, final Material m)
    {
        placed.put(key(ox + (layerIdx - 1) * facing.getModX() + pos[2] * right.getModX(), oy + pos[1],
            oz + (layerIdx - 1) * facing.getModZ() + pos[2] * right.getModZ()), m);
    }

    /** The positions of every fitting a gate has, which is what a regen must not move. */
    private static Map<String, String> fittings(final Stargate gate)
    {
        final Map<String, String> found = new LinkedHashMap<>();
        found.put("dial lever", at(gate.getGateDialLeverBlock()));
        found.put("iris lever", at(gate.getGateIrisLeverBlock()));
        found.put("redstone dial", at(gate.getGateRedstoneDialActivationBlock()));
        found.put("redstone sign", at(gate.getGateRedstoneSignActivationBlock()));
        found.put("redstone output", at(gate.getGateRedstoneGateActivatedBlock()));
        found.put("name sign", at(gate.getGateNameBlockHolder()));
        found.put("dial sign", at(gate.getGateDialSignBlock()));
        return found;
    }

    private static String at(final Block block)
    {
        return block == null ? "none" : block.getX() + "," + block.getY() + "," + block.getZ();
    }

    /**
     * Every shipped shape, and the three old paired names, as a 1.14 gate: regenerated, it has the fittings it had.
     *
     * @param legacyName
     *            the version 2 shape the gate was built from
     * @param ring
     *            the ring it is on after the switch
     * @param dhdType
     *            the DHD type loading gives it, or null for none stored
     */
    @ParameterizedTest(name = "{0} {3}, stored: {4}")
    @MethodSource("storedGates")
    void aGateStoredBy114RegeneratesToTheFittingsItHad(final String legacyName, final String ring, final String dhdType,
        final BlockFace facing, final boolean throughStorage)
        throws Exception
    {
        final Stargate3DShape old = legacy(legacyName);
        final Block button = build(old, facing, 0, 64, 0);
        Stargate gate = StargateHelper.checkStargate(button, facing, old);
        assertNotNull(gate, legacyName + " is detected the version 2 way from the blocks placed");
        final Map<String, String> before = fittings(gate);
        assertNotEquals("none", before.get("iris lever"), legacyName + " has an iris lever");
        // What loading it after the switch makes of it.
        gate.setGateShape(V3ShapeRegistry.getRings().get(ring));
        if (dhdType != null)
        {
            gate.setDhdType(dhdType);
        }

        if (throughStorage)
        {
            gate = savedAndLoaded(gate, legacyName + facing);
        }

        final GateRederivation.Outcome outcome = GateRederivation.rederive(gate);

        assertEquals(GateRederivation.Result.REDERIVED, outcome.result(), legacyName + " is found again");
        assertEquals(before, fittings(gate), legacyName + ": every fitting where it was");
    }

    /**
     * The legacy importer recorded every gate as Standard. Standard is a ring now, only that ring is tried first, and 1.14
     * went on to look for the shape the frame really is: so does this.
     */
    @org.junit.jupiter.api.Test
    void aGateRecordedAsStandardThatIsReallyMinimalIsCorrectedAsIn114() throws Exception
    {
        final Stargate3DShape minimal = legacy("Minimal");
        StargateShapeRegistry.getStargateShapes().put("Minimal", minimal);
        final Block button = build(minimal, BlockFace.SOUTH, 0, 64, 0);
        final Stargate gate = StargateHelper.checkStargate(button, BlockFace.SOUTH, minimal);
        assertNotNull(gate, "Minimal is detected the version 2 way");
        gate.setGateShape(V3ShapeRegistry.getRings().get("Standard"));
        gate.setDhdType("Plain");

        final GateRederivation.Outcome outcome = GateRederivation.rederive(gate);

        assertEquals(GateRederivation.Result.REDERIVED, outcome.result());
        assertEquals("Minimal", gate.getGateShapeName(), "the shape the frame actually is");
        assertEquals("Standard", outcome.formerShape());
    }

    /** Every old shape and name, each facing, as it stands in memory and as read back from its gate file. */
    static Stream<Arguments> storedGates()
    {
        final List<String[]> rows = List.of(new String[] {"Standard", "Standard", null}, new String[] {"Horizontal", "Horizontal", null},
            new String[] {"Large", "Large", null}, new String[] {"Grand", "Grand", null}, new String[] {"Massive", "Massive", null},
            new String[] {"StandardSignDial", "Standard", "Sign"}, new String[] {"HorizontalSignDial", "Horizontal", "Sign"});
        final List<Arguments> out = new java.util.ArrayList<>();
        for (final String[] row : rows)
        {
            for (final BlockFace facing : new BlockFace[] {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST})
            {
                out.add(Arguments.of(row[0], row[1], row[2], facing, false));
                out.add(Arguments.of(row[0], row[1], row[2], facing, true));
            }
        }
        return out.stream();
    }

    /** The gate written to a gate file and read back, as a restart does it. */
    private Stargate savedAndLoaded(final Stargate gate, final String name) throws Exception
    {
        gate.setGateName(name);
        // The test world has no sign blocks to read, so detection did not mark the gate as a sign gate; a real one is.
        gate.setGateSignPowered(gate.getGateDialSignBlock() != null);
        StargateYamlManager.saveStargate(gate);
        final org.bukkit.Server server = mock(org.bukkit.Server.class);
        when(server.getWorld(org.mockito.ArgumentMatchers.anyString())).thenReturn(world);
        StargateYamlManager.loadStargates(server);
        final Stargate loaded = StargateManager.getStargate(name);
        assertNotNull(loaded, name + " is read back: " + org.mockito.Mockito.mockingDetails(plugin).getInvocations().stream().filter(i -> i.getArguments().length > 0 && (i.getArguments()[0] == java.util.logging.Level.WARNING || i.getArguments()[0] == java.util.logging.Level.SEVERE)).map(i -> i.getArguments()[1] + " " + (i.getArguments().length > 2 ? String.valueOf(i.getArguments()[2]) : "")).collect(java.util.stream.Collectors.joining(" | ")));
        assertEquals(fittings(gate), fittings(loaded), name + " is read back as it was saved");
        return loaded;
    }
}
