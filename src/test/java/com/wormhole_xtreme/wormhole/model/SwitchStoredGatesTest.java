package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;

import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;

/**
 * Gates saved before the switch load and work after it (plan #46, piece 4; {@code GateData} stays at version 9).
 *
 * <p>A 1.14 gate file names the shape it was built from, one of the nine version 2 shapes. After the switch six of those
 * names are rings and three are old paired names that stand for a ring and a DHD type. Nothing about a stored gate is
 * rewritten until it is next saved, and then only its shape name and its DHD type.
 */
class SwitchStoredGatesTest
{
    @TempDir
    File tempDir;

    private Server server;
    private World world;

    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));
        world = mock(World.class, org.mockito.Mockito.withSettings().stubOnly());
        when(world.getName()).thenReturn("gw");
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call ->
        {
            final Block b = mock(Block.class, org.mockito.Mockito.withSettings().stubOnly());
            when(b.getX()).thenReturn(call.getArgument(0));
            when(b.getY()).thenReturn(call.getArgument(1));
            when(b.getZ()).thenReturn(call.getArgument(2));
            when(b.getLocation()).thenReturn(new Location(world, call.getArgument(0, Integer.class),
                call.getArgument(1, Integer.class), call.getArgument(2, Integer.class)));
            return b;
        });
        server = mock(Server.class);
        when(server.getWorld(anyString())).thenReturn(world);
        V3ShapeRegistry.clear();
        clearGates();
    }

    @AfterEach
    void tearDown() throws Exception
    {
        V3ShapeRegistry.clear();
        StargateShapeRegistry.getStargateShapes().clear();
        clearGates();
        PluginTestSupport.remove();
    }

    private static void clearGates()
    {
        for (final Stargate s : new ArrayList<>(StargateManager.getAllGates()))
        {
            if (s != null)
            {
                StargateManager.removeStargate(s);
            }
        }
    }

    private File gatesDir()
    {
        return new File(tempDir, "gates");
    }

    private String yamlFor(final String gateName) throws Exception
    {
        return Files.readString(new File(gatesDir(), gateName + ".yml").toPath(), StandardCharsets.UTF_8);
    }

    /** What 1.14 wrote: a gate whose shape was the version 2 shape of that name. */
    private void saveAsRelease114(final String gateName, final String shapeName, final boolean signed)
    {
        final StargateShape old = new StargateShape();
        old.setShapeName(shapeName);
        final Stargate s = new Stargate();
        s.setGateName(gateName);
        s.setGateShape(old);
        final Block dial = mock(Block.class);
        when(dial.getX()).thenReturn(10);
        when(dial.getY()).thenReturn(64);
        when(dial.getZ()).thenReturn(20);
        when(dial.getLocation()).thenReturn(new Location(world, 10, 64, 20));
        s.setGateDialLeverBlock(dial);
        s.setGatePlayerTeleportLocation(new Location(world, 65.0, 65.0, 65.0));
        s.setGateFacing(BlockFace.NORTH);
        s.setGateSignPowered(signed);
        if (signed)
        {
            final Block sign = mock(Block.class);
            when(sign.getX()).thenReturn(11);
            when(sign.getY()).thenReturn(64);
            when(sign.getZ()).thenReturn(20);
            when(sign.getLocation()).thenReturn(new Location(world, 11, 64, 20));
            s.setGateDialSignBlock(sign);
        }
        StargateYamlManager.saveStargate(s, gatesDir());
    }

    /** The shipped rings and DHD types, as a 2.0 server has them loaded. */
    private void loadTheShippedRings()
    {
        V3ShapeRegistry.load(new File("src/main/resources/shapes/gate"), new File("src/main/resources/shapes/dhd"));
        assertEquals(5, V3ShapeRegistry.getRings().size());
    }

    @Test
    void aGateSavedAsAShippedShapeLoadsOnThatRingAndSavesTheSameName() throws Exception
    {
        saveAsRelease114("plain", "Standard", false);
        loadTheShippedRings();

        StargateYamlManager.loadStargates(server, gatesDir());

        final Stargate loaded = StargateManager.getStargate("plain");
        assertNotNull(loaded);
        assertSame(V3ShapeRegistry.getRings().get("Standard"), loaded.getGateShape());
        assertEquals("Plain", loaded.getDhdType(), "worked out as it always was: no sign, so Plain");
        StargateYamlManager.saveStargate(loaded, gatesDir());
        assertTrue(yamlFor("plain").contains("GateShape: Standard"));
        assertTrue(!yamlFor("plain").contains("DhdType"), "nothing new is written for a gate that never had one");
    }

    @Test
    void aGateSavedUnderAnOldPairedNameLoadsAsTheRingWithItsDhdTypeAndIsSavedThatWay() throws Exception
    {
        saveAsRelease114("signed", "StandardSignDial", true);
        saveAsRelease114("flat", "HorizontalSignDial", true);
        loadTheShippedRings();

        StargateYamlManager.loadStargates(server, gatesDir());

        for (final String[] expected : new String[][] {{"signed", "Standard"}, {"flat", "Horizontal"}})
        {
            final Stargate loaded = StargateManager.getStargate(expected[0]);
            assertNotNull(loaded, expected[0]);
            assertSame(V3ShapeRegistry.getRings().get(expected[1]), loaded.getGateShape(), expected[0]);
            assertEquals("Sign", loaded.getDhdType(), expected[0]);
            assertEquals("Sign", loaded.getStoredDhdType(), expected[0] + ": kept even if the sign is later lost");
            StargateYamlManager.saveStargate(loaded, gatesDir());
            final String file = yamlFor(expected[0]);
            assertTrue(file.contains("GateShape: " + expected[1]), file);
            assertTrue(file.contains("DhdType: Sign"), file);
        }
    }

    /** Minimal and MinimalSignDial stay version 2 files, so a gate saved under either finds that file, as it did. */
    @Test
    void aMinimalGateStillFindsItsVersion2ShapeBecauseMinimalIsNotARingYet()
    {
        final StargateShape minimal = new StargateShape();
        minimal.setShapeName("MinimalSignDial");
        saveAsRelease114("small", "MinimalSignDial", true);
        loadTheShippedRings();
        StargateShapeRegistry.getStargateShapes().put("MinimalSignDial", minimal);

        StargateYamlManager.loadStargates(server, gatesDir());

        assertSame(minimal, StargateManager.getStargate("small").getGateShape());
        assertTrue(!V3ShapeRegistry.getRings().containsKey("Minimal"), "Minimal is not one of the shipped rings");
    }

    @Test
    void anOldNameIsGivenItsDhdTypeOnlyWhenItsRingResolved() throws Exception
    {
        saveAsRelease114("odd-case", "StandardSignDial", true);
        final File rings = new File(tempDir, "rings");
        assertTrue(rings.mkdirs());
        // A ring whose name differs in case: the alias finds it loaded, the registry's exact lookup does not.
        Files.writeString(new File(rings, "Standard.shape").toPath(),
            Files.readString(new File("src/main/resources/shapes/gate/Standard.shape").toPath()).replace("Name=Standard", "Name=standard"),
            StandardCharsets.UTF_8);
        V3ShapeRegistry.load(rings, new File("src/main/resources/shapes/dhd"));

        StargateYamlManager.loadStargates(server, gatesDir());

        final Stargate loaded = StargateManager.getStargate("odd-case");
        assertNotNull(loaded);
        assertNull(loaded.getStoredDhdType(), "no DHD type is written for a gate that stays on its old name");
        assertEquals("StandardSignDial", loaded.getGateShapeName());
    }

    @Test
    void aFileThatNamesItsOwnDhdTypeKeepsItWhateverTheOldNameSays() throws Exception
    {
        saveAsRelease114("odd", "StandardSignDial", true);
        final File file = new File(gatesDir(), "odd.yml");
        Files.writeString(file.toPath(), Files.readString(file.toPath()) + "\nDhdType: Plain\n", StandardCharsets.UTF_8);
        loadTheShippedRings();

        StargateYamlManager.loadStargates(server, gatesDir());

        assertEquals("Plain", StargateManager.getStargate("odd").getDhdType());
    }

    @Test
    void anEditedVersion2FileOfAnOldNameIsStillThatShapeAndNotTheRing()
    {
        final StargateShape mine = new StargateShape();
        mine.setShapeName("StandardSignDial");
        saveAsRelease114("kept", "StandardSignDial", true);
        loadTheShippedRings();
        StargateShapeRegistry.getStargateShapes().put("StandardSignDial", mine);

        StargateYamlManager.loadStargates(server, gatesDir());

        final Stargate loaded = StargateManager.getStargate("kept");
        assertSame(mine, loaded.getGateShape(), "a server's own file of that name is that shape, as it always was");
        assertNull(loaded.getStoredDhdType());
    }

    @Test
    void anOldNameWhoseRingIsNotLoadedKeepsItsNameAsAnyMissingShapeDoes() throws Exception
    {
        saveAsRelease114("orphan", "StandardSignDial", true);

        StargateYamlManager.loadStargates(server, gatesDir());

        final Stargate loaded = StargateManager.getStargate("orphan");
        assertNotNull(loaded, "a gate whose shape is missing still loads");
        assertEquals("StandardSignDial", loaded.getGateShapeName());
        StargateYamlManager.saveStargate(loaded, gatesDir());
        assertTrue(yamlFor("orphan").contains("GateShape: StandardSignDial"));
    }
}
