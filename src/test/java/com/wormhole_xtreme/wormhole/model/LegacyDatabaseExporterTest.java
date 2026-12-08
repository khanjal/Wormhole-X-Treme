package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.utils.DataLayout;

/**
 * {@code /wormhole export sqlite} against a real SQLite file: what goes out is what the importer
 * reads back in (#719).
 *
 * <p>The round trip is the point. An export that wrote a database nothing could read, or one that
 * read back as a different gate, would only be found by an admin who had already gone back to the
 * other plugin.
 */
class LegacyDatabaseExporterTest
{
    @TempDir
    File pluginFolder;

    private World world;

    @BeforeEach
    void setUp() throws Exception
    {
        final WormholeXTreme plugin = PluginTestSupport.install();
        when(plugin.getDataFolder()).thenReturn(pluginFolder);

        world = mock(World.class);
        when(world.getName()).thenReturn("gw");
        when(world.getUID()).thenReturn(new UUID(0x1234L, 0x5678L));
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            final int x = call.getArgument(0);
            final int y = call.getArgument(1);
            final int z = call.getArgument(2);
            final Block b = mock(Block.class);
            when(b.getX()).thenReturn(x);
            when(b.getY()).thenReturn(y);
            when(b.getZ()).thenReturn(z);
            when(b.getLocation()).thenReturn(new Location(world, x, y, z));
            when(b.getWorld()).thenReturn(world);
            return b;
        });
        clearGates();
    }

    @AfterEach
    void tearDown() throws Exception
    {
        clearGates();
        PluginTestSupport.remove();
        PluginTestSupport.forgetAllGates();
    }

    private static void clearGates()
    {
        for (final Stargate s : new ArrayList<>(StargateManager.getAllGatesUnsorted()))
        {
            if (s != null)
            {
                StargateManager.removeStargate(s);
            }
        }
    }

    private static File legacyDatabase()
    {
        return new File(DataLayout.legacyData(), "WormholeXTreme.sqlite");
    }

    /** One gate in a database where the importer looks, imported as a gate of this server. */
    private Stargate importedGate(final String name) throws Exception
    {
        return importedGate(name, "Standard");
    }

    private Stargate importedGate(final String name, final String shape) throws Exception
    {
        final File dir = DataLayout.legacyData();
        assertTrue(dir.mkdirs() || dir.isDirectory());
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + legacyDatabase().getAbsolutePath());
            Statement ddl = db.createStatement())
        {
            ddl.executeUpdate("CREATE TABLE Stargates (Id INTEGER PRIMARY KEY, Name VARCHAR(32),"
                + " GateData BLOB, Network VARCHAR(32), WorldName VARCHAR(32), Owner VARCHAR(32),"
                + " GateShape VARCHAR(32))");
            try (PreparedStatement row = db.prepareStatement("INSERT INTO Stargates"
                + " (Name, GateData, Network, WorldName, Owner, GateShape) VALUES (?, ?, ?, ?, ?, ?)"))
            {
                row.setString(1, name);
                row.setBytes(2, LegacySaveVersionTest.version3Gate(world));
                row.setString(3, "Milkyway");
                row.setString(4, "gw");
                row.setString(5, "Daniel");
                row.setString(6, shape);
                row.executeUpdate();
            }
        }
        importWithWorldLoaded();
        final Stargate gate = StargateManager.getStargate(name);
        assertNotNull(gate, "the fixture gate should import");
        return gate;
    }

    private LegacyDatabaseImporter.Result importWithWorldLoaded()
    {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class))
        {
            bukkit.when(() -> Bukkit.getWorld("gw")).thenReturn(world);
            return LegacyDatabaseImporter.importGates();
        }
    }

    /**
     * A gate that came in, went out and came in again is the same gate.
     *
     * <p>Compared by the bytes the current format would save it as, which cover every block, both
     * arrival points, the facing, the iris, the redstone and the custom materials, alongside the
     * fields the columns carry.
     */
    @Test
    void importExportImportGivesTheSameGate() throws Exception
    {
        final Stargate first = importedGate("Abydos", "Large");
        first.setGateCustom(true);
        first.setGateCustomStructureMaterial(Material.OBSIDIAN);
        first.setGateCustomWooshTicks(7);
        final byte[] before = GateSerializer.stargateToBinary(first);

        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();
        assertNull(out.getProblem(), "the export should run; it said: " + out.getProblem());
        assertEquals(1, out.getExported(), "skipped: " + out.getSkipped());

        // The exported file is what the other server would be given: put it where the importer looks.
        clearGates();
        Files.copy(out.getFile().toPath(), legacyDatabase().toPath(), StandardCopyOption.REPLACE_EXISTING);
        final LegacyDatabaseImporter.Result back = importWithWorldLoaded();
        assertNull(back.getProblem(), "the exported file should import; it said: " + back.getProblem());
        assertEquals(1, back.getImported(), "skipped: " + back.getSkipped());

        final Stargate second = StargateManager.getStargate("Abydos");
        assertNotNull(second);
        assertArrayEquals(before, GateSerializer.stargateToBinary(second),
            "the gate should come back byte for byte as it left");
        assertEquals("Daniel", second.getGateOwnerName());
        assertEquals("Milkyway", second.getGateNetwork().getNetworkName());
        assertEquals("Large", second.getGateShapeName(), "not the Standard a gate defaults to");
        assertEquals(Material.OBSIDIAN, second.getGateCustomStructureMaterial());
        assertEquals(7, second.getGateCustomWooshTicks());
    }

    /**
     * The blob is version 8, the newest the original plugin reads, and the table carries the
     * columns the other fork reads too.
     */
    @Test
    void theRowIsAVersion8BlobWithTheColumnsBothPluginsRead() throws Exception
    {
        importedGate("Abydos");

        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + out.getFile().getAbsolutePath());
            Statement query = db.createStatement();
            ResultSet rows = query.executeQuery("SELECT * FROM Stargates"))
        {
            assertTrue(rows.next());
            assertEquals(8, rows.getBytes("GateData")[0], "version 9 is this fork's own; the others stop at 8");
            assertEquals("Abydos", rows.getString("Name"));
            assertEquals("Milkyway", rows.getString("Network"));
            assertEquals("gw", rows.getString("WorldName"));
            assertEquals("NORMAL", rows.getString("WorldEnvironment"));
            assertEquals("Daniel", rows.getString("Owner"));
            assertEquals("Standard", rows.getString("GateShape"));
            assertEquals("4660", rows.getString("World"), "the high half of the world's UUID");
            assertEquals(0, rows.getInt("VisitCount"));
            assertFalse(rows.next());
        }
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + out.getFile().getAbsolutePath());
            Statement query = db.createStatement();
            ResultSet version = query.executeQuery("SELECT MAX(Version) FROM VersionInfo"))
        {
            assertTrue(version.next());
            assertEquals(8, version.getInt(1));
        }
    }

    /**
     * A gate with a custom material is written as version 9, with the material's name.
     *
     * <p>Dakto's 1.1.8 reads a version 8 ordinal as the length of a name, swallows that many of the
     * bytes that follow, misreads the rest of the gate and fails to enable, which took every gate on
     * the server with it when tried against the real jar. It reads version 9 correctly. A gate with
     * no custom material stays at version 8.
     */
    @Test
    void aGateWithACustomMaterialIsExportedAsVersion9WithTheName() throws Exception
    {
        final Stargate gate = importedGate("Abydos");

        assertEquals(8, exportedGateData()[0], "no custom material: still the version both read");

        final List<Consumer<Stargate>> setters = List.of(
            g -> g.setGateCustomStructureMaterial(Material.OBSIDIAN),
            g -> g.setGateCustomPortalMaterial(Material.LAVA),
            g -> g.setGateCustomLightMaterial(Material.GLOWSTONE),
            g -> g.setGateCustomIrisMaterial(Material.GLASS));
        final List<Function<Stargate, Material>> getters = List.of(
            Stargate::getGateCustomStructureMaterial, Stargate::getGateCustomPortalMaterial,
            Stargate::getGateCustomLightMaterial, Stargate::getGateCustomIrisMaterial);
        gate.setGateCustom(true);
        for (int field = 0; field < setters.size(); field++)
        {
            setters.get(field).accept(gate);
            final byte[] data = exportedGateData();

            assertEquals(9, data[0], "an ordinal at version 8 breaks Dakto's reader (field " + field + ")");
            final Material wanted = getters.get(field).apply(gate);
            assertTrue(new String(data, StandardCharsets.ISO_8859_1).contains(wanted.name()),
                "the material is written by name");
            final Stargate back = GateSerializer.parseVersionedData(data, world, "Abydos", null);
            for (int other = 0; other < getters.size(); other++)
            {
                assertEquals(other == field ? wanted : null, getters.get(other).apply(back),
                    "field " + other + " after setting only field " + field);
            }
            // Leave only this one set, so dropping any one clause of the check is caught.
            gate.setGateCustomStructureMaterial(null);
            gate.setGateCustomPortalMaterial(null);
            gate.setGateCustomLightMaterial(null);
            gate.setGateCustomIrisMaterial(null);
        }
    }

    /** The gates written as version 9 are reported by name, and a gate without a custom material is not among them. */
    @Test
    void theResultNamesTheGatesWrittenAsVersion9() throws Exception
    {
        final Stargate gate = importedGate("Abydos");
        assertTrue(LegacyDatabaseExporter.export().getCustomMaterialGates().isEmpty());

        gate.setGateCustom(true);
        gate.setGateCustomIrisMaterial(Material.GLASS);

        assertEquals(List.of("Abydos"), LegacyDatabaseExporter.export().getCustomMaterialGates());
    }

    /** A dialled gate with a custom material goes out as version 9 and still idle, with no target. */
    @Test
    void anOpenGateWithACustomMaterialIsExportedIdleWithNoTarget() throws Exception
    {
        final Stargate open = importedGate("Abydos");
        open.setGateCustom(true);
        open.setGateCustomIrisMaterial(Material.GLASS);
        open.setGateTarget(unregisteredGate("Chulak"));
        open.setGateActive(true);

        final byte[] data = exportedGateData();

        assertEquals(9, data[0]);
        final Stargate written = GateSerializer.parseVersionedData(data, world, "Abydos", null);
        assertFalse(written.isGateActive(), "the file must not claim a connection that is not there");
        assertEquals(-1, written.getGateTempTargetId());
        assertTrue(open.isGateActive(), "the live gate is left as it was");
    }

    private byte[] exportedGateData() throws Exception
    {
        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + out.getFile().getAbsolutePath());
            Statement query = db.createStatement();
            ResultSet rows = query.executeQuery("SELECT GateData FROM Stargates WHERE Name = 'Abydos'"))
        {
            assertTrue(rows.next());
            return rows.getBytes(1);
        }
    }

    /**
     * The export lands in a new folder of its own, and the old database and the live gate files are
     * exactly as they were.
     */
    @Test
    void theExportGoesToItsOwnFolderAndTouchesNothingLive() throws Exception
    {
        importedGate("Abydos");
        final File gateFile = new File(DataLayout.gates(), "Abydos.yml");
        assertTrue(gateFile.isFile());
        final byte[] gateBefore = Files.readAllBytes(gateFile.toPath());
        final byte[] databaseBefore = Files.readAllBytes(legacyDatabase().toPath());

        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

        final File inside = out.getFile().getParentFile();
        assertEquals(DataLayout.exports(), inside.getParentFile(), "one new folder under exports/");
        assertFalse(out.getFile().getAbsolutePath().contains("WormholeXTremeDB"),
            "that folder is shared with the other forks and is never written to");
        assertArrayEquals(gateBefore, Files.readAllBytes(gateFile.toPath()), "live gate file untouched");
        assertArrayEquals(databaseBefore, Files.readAllBytes(legacyDatabase().toPath()),
            "the database the gates came from is untouched");

        final LegacyDatabaseExporter.Result again = LegacyDatabaseExporter.export();
        assertTrue(again.getFile().getParentFile().isDirectory());
        assertNotEquals(inside, again.getFile().getParentFile(), "a second export must not write over the first");
    }

    /** A gate on a shape the older plugins lack is named and left out; the rest still go. */
    @Test
    void aGateOnAnUnknownShapeIsSkippedAndNamed() throws Exception
    {
        importedGate("Abydos");
        final Stargate custom = GateSerializer.parseVersionedData(
            LegacySaveVersionTest.version3Gate(world), world, "Chulak", null);
        custom.setGateShapeName("Grand");
        StargateManager.addStargate(custom);

        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

        assertEquals(1, out.getExported());
        assertEquals(1, out.getSkipped().size(), "skipped: " + out.getSkipped());
        assertEquals("Chulak: its shape \"Grand\" is not one the older plugins know", out.getSkipped().get(0));
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + out.getFile().getAbsolutePath());
            Statement query = db.createStatement();
            ResultSet rows = query.executeQuery("SELECT Name FROM Stargates"))
        {
            assertTrue(rows.next());
            assertEquals("Abydos", rows.getString(1));
            assertFalse(rows.next(), "the skipped gate must not be in the database");
        }
    }

    /** An imported row's shape is kept, even one no shape file answers to, so the export can name it. */
    @Test
    void anImportedGateKeepsAnUnknownShapeNameAndTheExportSkipsIt() throws Exception
    {
        final Stargate gate = importedGate("Chulak", "Atlantis");

        assertEquals("Atlantis", gate.getGateShapeName());
        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();
        assertEquals(0, out.getExported());
        assertEquals("Chulak: its shape \"Atlantis\" is not one the older plugins know", out.getSkipped().get(0));
    }

    /** The older plugins match a shape by name without regard to case, so another case is written as theirs. */
    @Test
    void aShapeNamedInAnotherCaseIsWrittenUnderTheirName()
    {
        assertEquals("StandardSignDial", LegacyDatabaseExporter.canonicalShape("standardsigndial"));
        assertEquals("Destiny", LegacyDatabaseExporter.canonicalShape("DESTINY"));
        assertNull(LegacyDatabaseExporter.canonicalShape("Grand"));
    }

    /** Settings this fork keeps per gate that the format cannot hold are counted, not lost without a word. */
    @Test
    void settingsTheFormatCannotHoldAreCounted() throws Exception
    {
        final Stargate gate = importedGate("Abydos");
        gate.setGateUseCost(5.0);
        gate.setGateOwner(UUID.randomUUID().toString());

        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

        assertEquals(1, out.getDropped().get(LegacyDatabaseExporter.Dropped.USE_COST));
        assertEquals(1, out.getDropped().get(LegacyDatabaseExporter.Dropped.OWNER_UUID));
        assertNull(out.getDropped().get(LegacyDatabaseExporter.Dropped.DIAL_SPIN),
            "a setting no gate has is not listed");
    }

    private static void loadTheShippedRings()
    {
        V3ShapeRegistry.load(new File("src/main/resources/shapes/gate"), new File("src/main/resources/shapes/dhd"));
        assertEquals(5, V3ShapeRegistry.getRings().size());
    }

    private static Stargate ringGate(final String ring, final String dhdType)
    {
        final Stargate gate = new Stargate();
        gate.setGateName("Gate");
        gate.setGateShapeName(ring);
        gate.setDhdType(dhdType);
        return gate;
    }

    /** A ring with a Plain DHD is the older plugins' shape of that name. */
    @Test
    void aRingWithAPlainDhdIsWrittenUnderItsOwnName()
    {
        loadTheShippedRings();
        try
        {
            assertEquals("Standard", LegacyDatabaseExporter.exportShape(ringGate("Standard", "Plain")).name());
            assertEquals("Horizontal", LegacyDatabaseExporter.exportShape(ringGate("Horizontal", "Plain")).name());
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** A ring with a Sign DHD is written under its paired name where there is one (plan #46, "Import, export"). */
    @Test
    void aRingWithASignDhdIsWrittenUnderItsPairedName()
    {
        loadTheShippedRings();
        try
        {
            assertEquals("StandardSignDial", LegacyDatabaseExporter.exportShape(ringGate("Standard", "Sign")).name());
            assertEquals("HorizontalSignDial", LegacyDatabaseExporter.exportShape(ringGate("horizontal", "Sign")).name());
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /**
     * This fork's {@code Large} is a 10 by 10 ring, the original plugin has none and Dakto's is 13 by 7, so it matches
     * neither and is never written, with a sign or without one.
     */
    @Test
    void largeIsNeverWrittenUnderTheOlderPluginsName()
    {
        loadTheShippedRings();
        try
        {
            final LegacyDatabaseExporter.ExportShape large = LegacyDatabaseExporter.exportShape(ringGate("Large", "Sign"));
            assertNull(large.name());
            assertEquals("its ring \"Large\" with a Sign DHD has no name the older plugins know", large.refusal());
            final LegacyDatabaseExporter.ExportShape plain = LegacyDatabaseExporter.exportShape(ringGate("Large", "Plain"));
            assertNull(plain.name());
            assertEquals("this server's Large is neither the original plugin's shape of that name nor Dakto's (a gate imported"
                + " from Dakto's cannot be told from one built on this server's, so it is left out too)", plain.refusal());
            assertNull(LegacyDatabaseExporter.exportShape(ringGate("Standard", "Fancy")).name(),
                "a custom DHD type has no older name either");
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /**
     * {@code Minimal} is the original plugin's cell for cell and not Dakto's (his {@code :A} is a cell nearer the entry
     * cell, and he adds a name sign), so it is written as 1.14 wrote it and the gate is counted as one Dakto's plugin
     * would misread. The same for {@code MinimalSignDial}; {@code Standard} matches both and is not counted.
     */
    @Test
    void aLoadedMinimalIsWrittenAndNotedAsDifferentInDakto()
    {
        V3ShapeRegistry.clear();
        for (final String name : new String[] { "Minimal", "MinimalSignDial", "Standard" })
        {
            final StargateShape shape = new StargateShape();
            shape.setShapeName(name);
            StargateShapeRegistry.getStargateShapes().put(name, shape);
        }
        try
        {
            for (final String name : new String[] { "Minimal", "MinimalSignDial", "Standard" })
            {
                final Stargate gate = ringGate(name, "Plain");
                assertEquals(name, LegacyDatabaseExporter.exportShape(gate).name());
                final java.util.Map<LegacyDatabaseExporter.Dropped, Integer> dropped =
                    new java.util.EnumMap<>(LegacyDatabaseExporter.Dropped.class);
                LegacyDatabaseExporter.countDropped(gate, "n", dropped);
                assertEquals(name.startsWith("Minimal") ? 1 : null,
                    dropped.get(LegacyDatabaseExporter.Dropped.DIFFERS_IN_DAKTO), name);
            }
        }
        finally
        {
            for (final String name : new String[] { "Minimal", "MinimalSignDial", "Standard" })
            {
                StargateShapeRegistry.getStargateShapes().remove(name);
            }
        }
    }

    /**
     * A sign dial's iris lever has no cell in either older plugin's {@code StandardSignDial} or {@code MinimalSignDial}
     * (this fork added {@code :IA} to a frame cell), so it is lost and listed; {@code HorizontalSignDial} has one in both.
     */
    @Test
    void anIrisLeverOnASignDialIsListedAsLost()
    {
        loadTheShippedRings();
        try
        {
            for (final String ring : new String[] { "Standard", "Horizontal" })
            {
                final Stargate gate = ringGate(ring, "Sign");
                gate.setGateIrisLeverBlock(world.getBlockAt(1, 2, 3));
                final java.util.Map<LegacyDatabaseExporter.Dropped, Integer> dropped =
                    new java.util.EnumMap<>(LegacyDatabaseExporter.Dropped.class);
                LegacyDatabaseExporter.countDropped(gate, "n", dropped);
                assertEquals("Standard".equals(ring) ? 1 : null,
                    dropped.get(LegacyDatabaseExporter.Dropped.FITTINGS_LOST), ring);
            }
            final Stargate noLever = ringGate("Standard", "Sign");
            final java.util.Map<LegacyDatabaseExporter.Dropped, Integer> none =
                new java.util.EnumMap<>(LegacyDatabaseExporter.Dropped.class);
            LegacyDatabaseExporter.countDropped(noLever, "n", none);
            assertNull(none.get(LegacyDatabaseExporter.Dropped.FITTINGS_LOST));
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** A gate on a version 2 shape is written as it always was, whatever its sign flag says. */
    @Test
    void aGateOnAVersion2ShapeKeepsItsName()
    {
        V3ShapeRegistry.clear();
        assertEquals("StandardSignDial", LegacyDatabaseExporter.exportShape(ringGate("StandardSignDial", "Sign")).name());
        assertEquals("Pegasus", LegacyDatabaseExporter.exportShape(ringGate("Pegasus", "Sign")).name());
        assertNull(LegacyDatabaseExporter.exportShape(ringGate("Atlantis", "Plain")).name());
    }

    /** A row named StandardSignDial imports as the ring and a Sign DHD and exports under that name again. */
    @Test
    void aPairedNameComesInAsRingAndSignAndGoesOutAsThePairedName() throws Exception
    {
        loadTheShippedRings();
        try
        {
            final Stargate gate = importedGate("Abydos", "StandardSignDial");
            assertEquals("Standard", gate.getGateShapeName());
            assertEquals("Sign", gate.getDhdType());

            final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

            assertNull(out.getProblem(), () -> "problem " + java.util.Arrays.toString(out.getProblemArgs()));
            assertEquals(1, out.getExported(), "skipped: " + out.getSkipped());
            try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + out.getFile().getAbsolutePath());
                Statement query = db.createStatement();
                ResultSet rows = query.executeQuery("SELECT GateShape FROM Stargates"))
            {
                assertTrue(rows.next());
                assertEquals("StandardSignDial", rows.getString(1));
            }
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    private static final org.bukkit.block.BlockFace[] FACINGS = { org.bukkit.block.BlockFace.NORTH,
        org.bukkit.block.BlockFace.EAST, org.bukkit.block.BlockFace.SOUTH, org.bukkit.block.BlockFace.WEST };

    /**
     * A gate built from a ring laid at a grid, with its button on the holder the ring's {@code :DHD} names, moved by the
     * given steps along the facing, to its right and up. The chunk is not loaded (the world mock says so), as at the
     * export of a server whose far gates are not in memory.
     */
    private Stargate builtRingGate(final String ringName, final org.bukkit.block.BlockFace face, final int ahead,
        final int right, final int up)
    {
        final RingShape ring = V3ShapeRegistry.getRings().get(ringName);
        final org.bukkit.block.BlockFace rightFace = com.wormhole_xtreme.wormhole.utils.WorldUtils.getPerpendicularRightDirection(face);
        final com.wormhole_xtreme.wormhole.logic.GateGrid grid =
            new com.wormhole_xtreme.wormhole.logic.GateGrid(100, 64, 200, face, rightFace);
        final Stargate gate = new Stargate();
        gate.setGateName("Gate");
        gate.setGateShapeName(ringName);
        gate.setDhdType("Plain");
        gate.setGateFacing(face);
        gate.setGateWorld(world);
        for (final com.wormhole_xtreme.wormhole.logic.GateBlueprint.Cell cell
            : com.wormhole_xtreme.wormhole.logic.GateBlueprint.of(ring, grid))
        {
            if (cell.part() == com.wormhole_xtreme.wormhole.logic.GateBlueprint.Part.FRAME
                || cell.part() == com.wormhole_xtreme.wormhole.logic.GateBlueprint.Part.CHEVRON)
            {
                gate.getGateStructureBlocks().add(new Location(world, cell.x(), cell.y(), cell.z()));
            }
        }
        final int[] p = ring.getDhdPosition();
        final int hx = grid.x(ring.getDhdLayer(), p[2]) + (ahead * face.getModX()) + (right * rightFace.getModX());
        final int hy = grid.y(p[1]) + up;
        final int hz = grid.z(ring.getDhdLayer(), p[2]) + (ahead * face.getModZ()) + (right * rightFace.getModZ());
        gate.setGateDialLeverBlock(world.getBlockAt(hx + face.getModX(), hy, hz + face.getModZ()));
        return gate;
    }

    /** The DHD at its ring's own spot is not apart, in every facing, and the chunk need not be loaded. */
    @Test
    void aDhdAtItsRingsSpotIsAtItsSpotInEveryFacing()
    {
        loadTheShippedRings();
        try
        {
            for (final String ring : V3ShapeRegistry.getRings().keySet())
            {
                for (final org.bukkit.block.BlockFace face : FACINGS)
                {
                    assertEquals(LegacyDatabaseExporter.DhdSpot.AT_SPOT,
                        LegacyDatabaseExporter.dhdSpot(builtRingGate(ring, face, 0, 0, 0)), ring + " facing " + face);
                }
            }
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** A DHD a block further out, to one side or a block up or down is apart, in every facing. */
    @Test
    void aDhdMovedFromItsRingsSpotIsApart()
    {
        loadTheShippedRings();
        try
        {
            final int[][] moves = { { 1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 }, { 3, 2, 0 } };
            for (final org.bukkit.block.BlockFace face : FACINGS)
            {
                for (final int[] m : moves)
                {
                    assertEquals(LegacyDatabaseExporter.DhdSpot.APART,
                        LegacyDatabaseExporter.dhdSpot(builtRingGate("Standard", face, m[0], m[1], m[2])),
                        face + " moved " + java.util.Arrays.toString(m));
                }
            }
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** Recorded blocks that do not cover the ring give no verdict, and the export counts that instead. */
    @Test
    void aGateThatDoesNotCoverItsRingIsUnchecked()
    {
        loadTheShippedRings();
        try
        {
            final Stargate gate = builtRingGate("Standard", FACINGS[0], 0, 0, 0);
            gate.getGateStructureBlocks().subList(0, gate.getGateStructureBlocks().size() / 2).clear();
            assertEquals(LegacyDatabaseExporter.DhdSpot.UNKNOWN, LegacyDatabaseExporter.dhdSpot(gate));
            final java.util.Map<LegacyDatabaseExporter.Dropped, Integer> dropped =
                new java.util.EnumMap<>(LegacyDatabaseExporter.Dropped.class);
            LegacyDatabaseExporter.countDropped(gate, "n", dropped);
            assertEquals(1, dropped.get(LegacyDatabaseExporter.Dropped.DHD_UNCHECKED));
            assertNull(dropped.get(LegacyDatabaseExporter.Dropped.DHD_APART), "no wrong verdict is given");
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** A DHD that faces another way than its ring is counted, one that faces the ring's way is not. */
    @Test
    void aDhdTurnedFromItsRingsFacingIsCounted()
    {
        loadTheShippedRings();
        try
        {
            final Stargate gate = builtRingGate("Standard", FACINGS[0], 0, 0, 0);
            final java.util.Map<LegacyDatabaseExporter.Dropped, Integer> dropped =
                new java.util.EnumMap<>(LegacyDatabaseExporter.Dropped.class);
            gate.setDhdFacing(FACINGS[0]);
            LegacyDatabaseExporter.countDropped(gate, "n", dropped);
            assertNull(dropped.get(LegacyDatabaseExporter.Dropped.DHD_TURNED));
            gate.setDhdFacing(FACINGS[2]);
            LegacyDatabaseExporter.countDropped(gate, "n", dropped);
            assertEquals(1, dropped.get(LegacyDatabaseExporter.Dropped.DHD_TURNED));
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    private static final String LEGACY = "src/test/resources/shapes/legacy/";

    private static Stargate3DShape legacyShape(final String name) throws Exception
    {
        return new Stargate3DShape(Files.readAllLines(new File(LEGACY + name + ".shape").toPath(),
            StandardCharsets.UTF_8).toArray(new String[0]));
    }

    private Block at(final int[] xyz)
    {
        return world.getBlockAt(xyz[0], xyz[1], xyz[2]);
    }

    private static int[] cell(final com.wormhole_xtreme.wormhole.logic.GateGrid grid, final int layer, final int[] pos)
    {
        return new int[] { grid.x(layer, pos[2]), grid.y(pos[1]), grid.z(layer, pos[2]) };
    }

    private static int[] plus(final int[] xyz, final org.bukkit.block.BlockFace face)
    {
        return new int[] { xyz[0] + face.getModX(), xyz[1] + face.getModY(), xyz[2] + face.getModZ() };
    }

    /** Where a version 2 shape file puts the fittings of a gate whose holder stands at 100,64,200 facing north. */
    private Stargate builtFromLegacyFile(final String name, final org.bukkit.block.BlockFace face) throws Exception
    {
        final Stargate3DShape shape = legacyShape(name);
        final int actLayer = shape.getShapeActivationLayer();
        final com.wormhole_xtreme.wormhole.logic.GateGrid grid = com.wormhole_xtreme.wormhole.logic.GateGrid.fromMarker(
            actLayer, shape.getShapeLayers().get(actLayer).getLayerActivationPosition(), 100, 64, 200, face);
        final Stargate gate = new Stargate();
        gate.setGateShapeName(name);
        gate.setGateFacing(face);
        gate.setGateDialLeverBlock(at(plus(new int[] { 100, 64, 200 }, face)));
        for (int layer = 1; layer < shape.getShapeLayers().size(); layer++)
        {
            final StargateShapeLayer l = shape.getShapeLayers().get(layer);
            if (l == null)
            {
                continue;
            }
            if (l.getLayerIrisActivationPosition().length >= 3)
            {
                gate.setGateIrisLeverBlock(at(plus(cell(grid, layer, l.getLayerIrisActivationPosition()), face)));
            }
            if (l.getLayerDialSignPosition().length >= 3)
            {
                gate.setGateDialSignBlock(at(plus(cell(grid, layer, l.getLayerDialSignPosition()), face)));
            }
            if (l.getLayerNameSignPosition().length >= 3)
            {
                gate.setGateNameBlockHolder(at(cell(grid, layer, l.getLayerNameSignPosition())));
            }
        }
        return gate;
    }

    /** A gate built from a shipped ring and DHD type, its holder at 100,64,200 facing north, fittings where they put them. */
    private Stargate builtFromRingAndDhd(final String ringName, final String dhdName,
        final org.bukkit.block.BlockFace face)
    {
        final RingShape ring = V3ShapeRegistry.getRings().get(ringName);
        final DhdShape dhd = V3ShapeRegistry.getDhds().get(dhdName);
        final DhdShape.Marker a = dhd.getActivation();
        final com.wormhole_xtreme.wormhole.logic.GateGrid dhdGrid =
            com.wormhole_xtreme.wormhole.logic.GateGrid.fromMarker(a.layer(), a.position(), 100, 64, 200, face);
        final com.wormhole_xtreme.wormhole.logic.GateGrid ringGrid = com.wormhole_xtreme.wormhole.logic.GateGrid
            .fromMarker(ring.getDhdLayer(), ring.getDhdPosition(), 100, 64, 200, face);
        final Stargate gate = new Stargate();
        gate.setGateShapeName(ringName);
        gate.setDhdType(dhdName);
        gate.setGateFacing(face);
        gate.setGateDialLeverBlock(at(plus(new int[] { 100, 64, 200 }, face)));
        dhd.getIrisLever().ifPresent(m ->
            gate.setGateIrisLeverBlock(at(plus(cell(dhdGrid, m.layer(), m.position()), face))));
        dhd.getDialSign().ifPresent(m ->
            gate.setGateDialSignBlock(at(plus(cell(dhdGrid, m.layer(), m.position()), face))));
        for (int layer = 1; layer < ring.getShapeLayers().size(); layer++)
        {
            final StargateShapeLayer l = ring.getShapeLayers().get(layer);
            if (l != null && l.getLayerNameSignPosition().length >= 3)
            {
                gate.setGateNameBlockHolder(at(cell(ringGrid, layer, l.getLayerNameSignPosition())));
            }
        }
        return gate;
    }

    private static boolean noted(final Stargate gate, final LegacyDatabaseExporter.Dropped kind)
    {
        final java.util.Map<LegacyDatabaseExporter.Dropped, Integer> dropped =
            new java.util.EnumMap<>(LegacyDatabaseExporter.Dropped.class);
        LegacyDatabaseExporter.countDropped(gate, "n", dropped);
        return dropped.get(kind) != null;
    }

    /** The table of where the older shapes have their fittings is what the frozen 1.14 files say. */
    @Test
    void theOlderFittingsTableIsWhatTheLegacyFilesSay() throws Exception
    {
        for (final String name : new String[] { "Standard", "StandardSignDial", "Minimal", "MinimalSignDial",
            "Horizontal", "HorizontalSignDial" })
        {
            final Stargate3DShape shape = legacyShape(name);
            final int actLayer = shape.getShapeActivationLayer();
            final int[] a = shape.getShapeLayers().get(actLayer).getLayerActivationPosition();
            final java.util.Map<String, int[]> found = new java.util.HashMap<>();
            for (int layer = 1; layer < shape.getShapeLayers().size(); layer++)
            {
                final StargateShapeLayer l = shape.getShapeLayers().get(layer);
                if (l == null)
                {
                    continue;
                }
                found.putAll(offsetsOf(l, layer, actLayer, a));
            }
            final java.util.Map<String, int[]> table = LegacyDatabaseExporter.OLDER_FITTINGS.get(name.toLowerCase());
            assertEquals(found.keySet(), table.keySet(), name);
            for (final String marker : found.keySet())
            {
                assertArrayEquals(found.get(marker), table.get(marker), name + " " + marker);
            }
        }
    }

    private static java.util.Map<String, int[]> offsetsOf(final StargateShapeLayer l, final int layer,
        final int actLayer, final int[] a)
    {
        final java.util.Map<String, int[]> out = new java.util.HashMap<>();
        final int[][] positions = { l.getLayerIrisActivationPosition(), l.getLayerDialSignPosition(),
            l.getLayerNameSignPosition() };
        final String[] names = { "IA", "D", "N" };
        for (int i = 0; i < names.length; i++)
        {
            if (positions[i].length >= 3)
            {
                out.put(names[i], new int[] { layer - actLayer, positions[i][1] - a[1], positions[i][2] - a[2] });
            }
        }
        return out;
    }

    /** A gate built from a 1.14 file has its fittings where that file says, so nothing is moved. */
    @Test
    void aGateBuiltFromAnOlderFileHasNoFittingsMoved() throws Exception
    {
        for (final String name : new String[] { "Standard", "StandardSignDial", "Minimal", "MinimalSignDial",
            "Horizontal", "HorizontalSignDial" })
        {
            for (final org.bukkit.block.BlockFace face : FACINGS)
            {
                assertFalse(noted(builtFromLegacyFile(name, face), LegacyDatabaseExporter.Dropped.FITTINGS_MOVED),
                    name + " " + face);
            }
        }
    }

    /**
     * A missing iris lever or name holder is written as twelve zero bytes and read back as the block at 0,0,0, never
     * null, so a saved and reloaded gate with none must not count as moved or lost; a real lever still does.
     */
    @Test
    void aGateWithNoIrisLeverOrNameHolderIsNotNotedAfterASaveAndReload() throws Exception
    {
        for (final String name : new String[] { "StandardSignDial", "HorizontalSignDial" })
        {
            final Stargate built = builtFromLegacyFile(name, org.bukkit.block.BlockFace.NORTH);
            built.setGateWorld(world);
            built.setGatePlayerTeleportLocation(new Location(world, 65.0, 70.0, 66.0));
            built.setGateMinecartTeleportLocation(new Location(world, 75.0, 80.0, 76.0));
            built.setGateIrisLeverBlock(null);
            built.setGateNameBlockHolder(null);
            final Stargate back = GateSerializer.parseVersionedData(GateSerializer.stargateToBinary(built), world,
                "Gate", null);
            assertFalse(noted(back, LegacyDatabaseExporter.Dropped.FITTINGS_MOVED), name);
            assertFalse(noted(back, LegacyDatabaseExporter.Dropped.FITTINGS_LOST), name);
            built.setGateIrisLeverBlock(world.getBlockAt(1, 2, 3));
            final Stargate withLever = GateSerializer.parseVersionedData(GateSerializer.stargateToBinary(built), world,
                "Gate", null);
            assertTrue(noted(withLever, LegacyDatabaseExporter.Dropped.FITTINGS_MOVED), name);
        }
    }

    /** A fitting moved by a block is noticed, in the gate built from the older file. */
    @Test
    void aFittingMovedAnywhereIsNoticed() throws Exception
    {
        final Stargate gate = builtFromLegacyFile("HorizontalSignDial", org.bukkit.block.BlockFace.NORTH);
        gate.setGateIrisLeverBlock(world.getBlockAt(gate.getGateIrisLeverBlock().getX(),
            gate.getGateIrisLeverBlock().getY() - 1, gate.getGateIrisLeverBlock().getZ()));
        assertTrue(noted(gate, LegacyDatabaseExporter.Dropped.FITTINGS_MOVED));
    }

    /** A 2.0 Horizontal has the DHD type's fittings, the iris lever under the button, where the older one has it beside. */
    @Test
    void aHorizontalBuiltFromARingAndADhdHasItsFittingsMoved()
    {
        loadTheShippedRings();
        try
        {
            for (final org.bukkit.block.BlockFace face : FACINGS)
            {
                assertTrue(noted(builtFromRingAndDhd("Horizontal", "Plain", face), LegacyDatabaseExporter.Dropped.FITTINGS_MOVED),
                    face.toString());
            }
            for (final org.bukkit.block.BlockFace face : FACINGS)
            {
                assertTrue(noted(builtFromRingAndDhd("Horizontal", "Sign", face), LegacyDatabaseExporter.Dropped.FITTINGS_MOVED),
                    face.toString());
            }
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** A 2.0 Standard has them where the older one does, so it is not noted. */
    @Test
    void aStandardBuiltFromARingAndADhdHasNoFittingsMoved()
    {
        loadTheShippedRings();
        try
        {
            for (final org.bukkit.block.BlockFace face : FACINGS)
            {
                assertFalse(noted(builtFromRingAndDhd("Standard", "Plain", face), LegacyDatabaseExporter.Dropped.FITTINGS_MOVED),
                    face.toString());
            }
            for (final org.bukkit.block.BlockFace face : FACINGS)
            {
                assertFalse(noted(builtFromRingAndDhd("Standard", "Sign", face), LegacyDatabaseExporter.Dropped.FITTINGS_MOVED),
                    face.toString());
            }
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** No older shape has a cell for the redstone points, so a gate that has one loses it and says so. */
    @Test
    void redstonePointsOnASignDialAreListedAsLost()
    {
        loadTheShippedRings();
        try
        {
            final Stargate gate = ringGate("Horizontal", "Sign");
            assertFalse(noted(gate, LegacyDatabaseExporter.Dropped.FITTINGS_LOST));
            gate.setGateRedstoneGateActivatedBlock(world.getBlockAt(1, 2, 3));
            assertTrue(noted(gate, LegacyDatabaseExporter.Dropped.FITTINGS_LOST));
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** The holder is checked against coordinates worked out by hand from Standard.shape's :DHD (layer 4, row 1 up, column 5 of 7 from the left, so column 1 from the right). */
    @Test
    void theStandardRingsDhdSpotIsWhereTheFileSaysInHardCodedCoordinates()
    {
        loadTheShippedRings();
        try
        {
            // Ring origin 100,64,200 facing north: layer 4 is 3 blocks north (z 197), column 1 is 1 east (x 101), row 1 is y 65.
            final Stargate gate = builtRingGate("Standard", org.bukkit.block.BlockFace.NORTH, 0, 0, 0);
            assertEquals(101, gate.getGateDialLeverBlock().getX());
            assertEquals(65, gate.getGateDialLeverBlock().getY());
            assertEquals(196, gate.getGateDialLeverBlock().getZ(), "the button is on the holder's north face");
            assertEquals(LegacyDatabaseExporter.DhdSpot.AT_SPOT, LegacyDatabaseExporter.dhdSpot(gate));
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** A {@code Grand} or {@code Massive} has no older name, with a Plain DHD as with a sign, and is listed. */
    @Test
    void grandAndMassiveAreLeftOutAndListed() throws Exception
    {
        loadTheShippedRings();
        try
        {
            for (final String ring : new String[] { "Grand", "Massive" })
            {
                StargateManager.getAllGatesUnsorted().forEach(StargateManager::removeStargate);
                assertTrue(!legacyDatabase().exists() || legacyDatabase().delete());
                importedGate("Gate-" + ring, ring);
                final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();
                assertEquals(0, out.getExported());
                assertEquals("Gate-" + ring + ": its shape \"" + ring + "\" is not one the older plugins know",
                    out.getSkipped().get(0));
            }
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    /** Without a driver nothing is written, and the message says why. */
    @Test
    void withoutADriverNothingIsWrittenAndTheReasonIsGiven() throws Exception
    {
        importedGate("Abydos");

        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export(false);

        assertEquals(LegacyDatabaseExporter.Problem.NO_DRIVER, out.getProblem());
        assertNull(out.getFile());
        assertFalse(DataLayout.exports().exists(), "no folder should be made for an export that cannot run");
    }

    private Stargate unregisteredGate(final String name)
    {
        return GateSerializer.parseVersionedData(LegacySaveVersionTest.version3Gate(world), world, name, null);
    }

    private static String[] exportedRow(final LegacyDatabaseExporter.Result out, final String name, final String... columns)
        throws Exception
    {
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + out.getFile().getAbsolutePath());
            PreparedStatement query = db.prepareStatement("SELECT * FROM Stargates WHERE Name = ?"))
        {
            query.setString(1, name);
            try (ResultSet rows = query.executeQuery())
            {
                assertTrue(rows.next(), name + " should have been exported");
                final String[] values = new String[columns.length];
                for (int i = 0; i < columns.length; i++)
                {
                    values[i] = rows.getString(columns[i]);
                }
                return values;
            }
        }
    }

    /** A write that fails part way leaves neither a half-made database nor its folder behind. */
    @Test
    void aFailedWriteLeavesNoFolderBehind() throws Exception
    {
        importedGate("Abydos");
        try (MockedStatic<GateSerializer> serializer = mockStatic(GateSerializer.class))
        {
            serializer.when(() -> GateSerializer.stargateToLegacyBinary(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new IllegalStateException("boom"));

            final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

            assertEquals(LegacyDatabaseExporter.Problem.WRITE_FAILED, out.getProblem());
        }
        final String[] left = DataLayout.exports().list();
        assertNotNull(left, "the exports folder itself is made");
        assertEquals(0, left.length, "nothing the failed export made may stay: " + java.util.Arrays.toString(left));
    }

    /** The same for a failure the database itself raises: two gates of one name break its unique key. */
    @Test
    void aDatabaseErrorLeavesNoFolderBehindEither()
    {
        final Stargate one = unregisteredGate("Twin");
        final Stargate two = unregisteredGate("Twin");
        try (MockedStatic<StargateManager> gates = mockStatic(StargateManager.class))
        {
            gates.when(StargateManager::getAllGatesUnsorted).thenReturn(List.of(one, two));

            final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

            assertEquals(LegacyDatabaseExporter.Problem.WRITE_FAILED, out.getProblem());
        }
        assertEquals(0, DataLayout.exports().list().length);
    }

    /** An export is a picture, not a live connection: an open gate is written idle with no target. */
    @Test
    void anOpenGateIsExportedIdleWithNoTarget() throws Exception
    {
        final Stargate open = importedGate("Abydos");
        final Stargate far = unregisteredGate("Chulak");
        open.setGateTarget(far);
        open.setGateActive(true);
        assertTrue(open.isGateActive());

        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

        byte[] blob;
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + out.getFile().getAbsolutePath());
            Statement query = db.createStatement();
            ResultSet rows = query.executeQuery("SELECT GateData FROM Stargates WHERE Name = 'Abydos'"))
        {
            assertTrue(rows.next());
            blob = rows.getBytes(1);
        }
        final Stargate written = GateSerializer.parseVersionedData(blob, world, "Abydos", null);
        assertFalse(written.isGateActive(), "the file must not claim a connection that is not there");
        assertEquals(-1, written.getGateTempTargetId());
        assertTrue(open.isGateActive(), "the live gate is left as it was");
        assertEquals(far, open.getGateTarget());
    }

    /** What the Owner column holds: a name, never an account id, and a count when none can be found. */
    @Test
    void theOwnerColumnHoldsAName() throws Exception
    {
        final Stargate stored = unregisteredGate("A");
        stored.setGateOwner(UUID.randomUUID().toString());
        stored.setGateOwnerName("Daniel");
        assertEquals("Daniel", LegacyDatabaseExporter.ownerName(stored));

        final Stargate legacy = unregisteredGate("B");
        legacy.setGateOwner("Tealc");
        assertEquals("Tealc", LegacyDatabaseExporter.ownerName(legacy), "an old name-owner is written as it is");

        final UUID id = UUID.randomUUID();
        final org.bukkit.OfflinePlayer player = mock(org.bukkit.OfflinePlayer.class);
        when(player.getName()).thenReturn("Samantha");
        final Stargate byId = unregisteredGate("C");
        byId.setGateOwner(id.toString());
        final Stargate unknown = unregisteredGate("D");
        unknown.setGateOwner(UUID.randomUUID().toString());
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class))
        {
            bukkit.when(() -> Bukkit.getOfflinePlayer(id)).thenReturn(player);
            assertEquals("Samantha", LegacyDatabaseExporter.ownerName(byId), "looked up by id, not by name");
            assertNull(LegacyDatabaseExporter.ownerName(unknown), "not the id, which is not a name");
        }

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
            MockedStatic<StargateManager> gates = mockStatic(StargateManager.class))
        {
            bukkit.when(() -> Bukkit.getOfflinePlayer(id)).thenReturn(player);
            gates.when(StargateManager::getAllGatesUnsorted).thenReturn(java.util.List.of(byId, unknown));

            final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

            assertEquals("Samantha", exportedRow(out, "C", "Owner")[0]);
            assertNull(exportedRow(out, "D", "Owner")[0]);
            assertEquals(1, out.getDropped().get(LegacyDatabaseExporter.Dropped.OWNER_UNKNOWN),
                "only the owner nobody could name");
        }
    }

    /** Gates with no id yet get distinct ones, by name, so an export is the same every time. */
    @Test
    void gatesWithoutAnIdGetDistinctIdsInNameOrder() throws Exception
    {
        final Stargate zed = unregisteredGate("Zed");
        final Stargate alpha = unregisteredGate("alpha");
        assertEquals(-1, zed.getGateId());
        assertEquals(-1, alpha.getGateId());
        try (MockedStatic<StargateManager> gates = mockStatic(StargateManager.class))
        {
            gates.when(StargateManager::getAllGatesUnsorted).thenReturn(java.util.List.of(zed, alpha));

            final LegacyDatabaseExporter.Result first = LegacyDatabaseExporter.export();
            final LegacyDatabaseExporter.Result second = LegacyDatabaseExporter.export();

            for (final LegacyDatabaseExporter.Result out : java.util.List.of(first, second))
            {
                assertEquals("1", exportedRow(out, "alpha", "Id")[0], "first by name, whatever case");
                assertEquals("2", exportedRow(out, "Zed", "Id")[0]);
            }
        }
    }

    /**
     * A gate from a real 2016 database exports to the very bytes it was read from.
     *
     * <p>Every row of the fixture is imported, exported and compared with its original blob.
     */
    @Test
    void aRealDatabasesGatesExportToTheirOwnBytes() throws Exception
    {
        fixtureRoundTrip();
    }

    /**
     * The same round trip on a 2.0 server: the shipped rings are loaded, so the fixture's {@code StandardSignDial}
     * rows come in as {@code Standard} with a Sign DHD and must go out under the name they came with, byte for byte
     * (the fittings are in those bytes), and {@code Standard} rows stay {@code Standard}.
     */
    @Test
    void aRealDatabasesGatesExportToTheirOwnBytesWithTheRingsLoaded() throws Exception
    {
        loadTheShippedRings();
        try
        {
            fixtureRoundTrip();
            assertEquals("Sign", StargateManager.getStargate("Tin").getDhdType());
            assertEquals("Standard", StargateManager.getStargate("Tin").getGateShapeName());
            assertEquals("Plain", StargateManager.getStargate("Vanadium").getDhdType());
            assertNull(StargateManager.getStargate("Tin").getDhdFacing(), "the older format keeps no DHD facing");
        }
        finally
        {
            V3ShapeRegistry.clear();
        }
    }

    private void fixtureRoundTrip() throws Exception
    {
        final File fixture = new File("scripts/fixtures/legacy-2016/WormholeXTremeDB/WormholeXTreme.sqlite");
        assertTrue(fixture.isFile(), "the fixture is read from the repository root");
        assertTrue(DataLayout.legacyData().mkdirs() || DataLayout.legacyData().isDirectory());
        Files.copy(fixture.toPath(), legacyDatabase().toPath(), StandardCopyOption.REPLACE_EXISTING);
        final java.util.Map<String, byte[]> original = new java.util.HashMap<>();
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + fixture.getAbsolutePath());
            Statement query = db.createStatement();
            ResultSet rows = query.executeQuery("SELECT Name, GateData FROM Stargates WHERE WorldName = 'world'"))
        {
            while (rows.next())
            {
                original.put(rows.getString(1), rows.getBytes(2));
            }
        }
        when(world.getName()).thenReturn("world");
        final LegacyDatabaseImporter.Result in;
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class))
        {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            in = LegacyDatabaseImporter.importGates();
        }
        assertNull(in.getProblem());
        assertEquals(original.size(), in.getImported(), "skipped: " + in.getSkipped());

        final LegacyDatabaseExporter.Result out = LegacyDatabaseExporter.export();

        // Isisium is a shape of that server's own, which the older plugins do not name, so it is left out and said.
        assertEquals(java.util.List.of("Isisium: its shape \"Isisium\" is not one the older plugins know"), out.getSkipped());
        assertEquals(original.size() - 1, out.getExported());
        // Two things legitimately differ. Bytes 37 to 100 hold the two arrival points, which the importer
        // moves when an old gate left one inside its own portal (the count it reports). Bytes 118 to 125 hold
        // a sign-dial gate's last-chosen target by the old database's gate id, which an import does not
        // resolve to a gate and an export has no gate to name, so it is written as none.
        final int arrivalStart = 1 + (3 * 12);
        final int arrivalEnd = arrivalStart + (2 * 32);
        final int signTargetStart = arrivalEnd + 1 + 12 + 4;
        final int signTargetEnd = signTargetStart + 8;
        int identical = 0;
        int moved = 0;
        final java.util.List<String> differ = new ArrayList<>();
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + out.getFile().getAbsolutePath());
            Statement query = db.createStatement();
            ResultSet rows = query.executeQuery("SELECT Name, GateData FROM Stargates"))
        {
            while (rows.next())
            {
                final byte[] was = original.get(rows.getString(1));
                final byte[] now = rows.getBytes(2);
                if (java.util.Arrays.equals(was, now))
                {
                    identical++;
                    continue;
                }
                moved++;
                assertEquals(was.length, now.length, rows.getString(1) + " changed length");
                for (int at = 0; at < was.length; at++)
                {
                    if ((was[at] != now[at]) && ((at < arrivalStart) || (at >= arrivalEnd)) && ((at < signTargetStart) || (at >= signTargetEnd)))
                    {
                        differ.add(rows.getString(1) + " byte " + at);
                    }
                }
            }
        }
        assertEquals(java.util.List.of(), differ, "bytes changed outside the arrival points and the sign target");
        assertTrue(identical + moved == out.getExported() && moved > 0, identical + " identical, " + moved + " moved");
    }
}
