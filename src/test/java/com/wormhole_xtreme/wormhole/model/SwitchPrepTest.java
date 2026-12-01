package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.permissions.ShapePermissions;

/**
 * What the switch will need, built and tested before it (plan #46, piece 4a): the alias table, the DHD
 * build node, the shipped list for {@code shapes/dhd}, and retiring an untouched file. New code, so
 * every test here is coverage of it; nothing calls any of it while the shipped shapes are version 2.
 */
class SwitchPrepTest
{
    @TempDir
    File dir;

    private WormholeXTreme plugin;

    @BeforeEach
    void setUp() throws Exception
    {
        plugin = mock(WormholeXTreme.class);
        PluginTestSupport.install(plugin);
    }

    @AfterEach
    void tearDown() throws Exception
    {
        PluginTestSupport.remove();
    }

    // ---- aliases ----------------------------------------------------------------------------

    @Test
    void eachOldPairedNameIsItsRingWithASignDhd()
    {
        for (final String ring : new String[] {"Standard", "Minimal", "Horizontal"})
        {
            final ShapeAliases.Alias alias = ShapeAliases.resolve(ring + "SignDial").orElseThrow();
            assertEquals(ring, alias.ring());
            assertEquals(DhdTypes.SIGN, alias.dhdType());
            assertEquals(ring + "SignDial", ShapeAliases.nameFor(ring, DhdTypes.SIGN).orElseThrow(), "and back again");
        }
        assertEquals(3, ShapeAliases.names().size());
    }

    @Test
    void anAliasIsFoundWhateverTheCapitalsAndAnythingElseIsNotOne()
    {
        assertEquals("Standard", ShapeAliases.resolve("standardsigndial").orElseThrow().ring());
        assertEquals("Standard", ShapeAliases.resolve(" STANDARDSIGNDIAL ").orElseThrow().ring());
        assertTrue(ShapeAliases.resolve("Standard").isEmpty());
        assertTrue(ShapeAliases.resolve("LargeSignDial").isEmpty(), "Large never had a sign twin");
        assertTrue(ShapeAliases.resolve(null).isEmpty());
        assertEquals("Standard", ShapeAliases.ringOf("StandardSignDial"));
        assertEquals("Massive", ShapeAliases.ringOf("Massive"));
    }

    @Test
    void aRingWithADhdTypeThatNoOldNameStandsForHasNoAlias()
    {
        assertTrue(ShapeAliases.nameFor("Large", DhdTypes.SIGN).isEmpty(), "the exporter lists it as skipped");
        assertTrue(ShapeAliases.nameFor("Standard", DhdTypes.PLAIN).isEmpty(), "plain is just the ring's own name");
    }

    // ---- permissions ------------------------------------------------------------------------

    @Test
    void aDhdTypeHasABuildNodeAndAShapeCalledDhdKeepsItsOwn()
    {
        assertEquals("wormhole.build-dhd.sign", ShapePermissions.dhdBuildNode("Sign"));
        assertEquals("wormhole.build-dhd.my_type", ShapePermissions.dhdBuildNode("my type"));
        assertNull(ShapePermissions.dhdBuildNode("!!"));
        assertNull(ShapePermissions.dhdBuildNode(null));
        assertEquals("wormhole.build.dhd", ShapePermissions.buildNode("Dhd"), "a shape called dhd keeps the node it always had");
        assertEquals("wormhole.build.standard", ShapePermissions.buildNode("Standard"));
    }

    @Test
    void aPlayerMayBuildWithADhdTypeUnlessItsNodeIsSetFalse()
    {
        final Player nothingSet = mock(Player.class);
        assertTrue(ShapePermissions.mayBuildDhd(nothingSet, "Sign"), "a server that does nothing loses nothing");

        final Player denied = mock(Player.class);
        when(denied.isPermissionSet("wormhole.build-dhd.sign")).thenReturn(true);
        when(denied.hasPermission("wormhole.build-dhd.sign")).thenReturn(false);
        assertFalse(ShapePermissions.mayBuildDhd(denied, "Sign"));
        assertTrue(ShapePermissions.mayBuildDhd(denied, "Plain"), "only that type");

        final Player granted = mock(Player.class);
        when(granted.isPermissionSet("wormhole.build-dhd.sign")).thenReturn(true);
        when(granted.hasPermission("wormhole.build-dhd.sign")).thenReturn(true);
        assertTrue(ShapePermissions.mayBuildDhd(granted, "Sign"));
    }

    // ---- shipped list for shapes/dhd ----------------------------------------------------------

    private static final String OLD_DHD = "Name=Fixture\nVersion=3\nType=DHD\nLayer#1=\n[S:A][S]\n";

    private File dhdFolder()
    {
        final File folder = new File(dir, "dhd");
        assertTrue(folder.mkdirs());
        return folder;
    }

    private static Set<String> listOf(final String key, final String text)
    {
        return Set.of(key + " " + ShippedShapes.hash(text), "dhd/Fixture.shape " + ShippedShapes.hash(ShippedShapes.bundled("dhd", "Fixture.shape")));
    }

    @Test
    void anUntouchedDhdTypeIsReplacedAndBackedUpUnderItsDhdKey() throws Exception
    {
        final File folder = dhdFolder();
        Files.writeString(new File(folder, "Fixture.shape").toPath(), OLD_DHD, StandardCharsets.UTF_8);

        ShippedShapes.updateUntouchedDhds(folder, List.of("Fixture.shape"), listOf("dhd/Fixture.shape", OLD_DHD));

        assertEquals(ShippedShapes.bundled("dhd", "Fixture.shape"),
            ShippedShapes.normalised(Files.readString(new File(folder, "Fixture.shape").toPath(), StandardCharsets.UTF_8)));
        assertEquals(OLD_DHD, Files.readString(new File(folder, "Fixture.shape.old").toPath(), StandardCharsets.UTF_8),
            "the old copy is kept, as the gate shapes' is");
    }

    @Test
    void aDhdKeyIsNotAGateShapeKey() throws Exception
    {
        final File folder = dhdFolder();
        Files.writeString(new File(folder, "Fixture.shape").toPath(), OLD_DHD, StandardCharsets.UTF_8);

        // Listed under the bare name, as a gate shape would be: that must not count for a DHD type.
        ShippedShapes.updateUntouchedDhds(folder, List.of("Fixture.shape"), listOf("Fixture.shape", OLD_DHD));

        assertEquals(OLD_DHD, Files.readString(new File(folder, "Fixture.shape").toPath(), StandardCharsets.UTF_8));
        assertFalse(new File(folder, "Fixture.shape.old").exists());
    }

    @Test
    void anEditedDhdTypeIsNeverTouched() throws Exception
    {
        final File folder = dhdFolder();
        final String mine = OLD_DHD + "RANGE=4\n";
        Files.writeString(new File(folder, "Fixture.shape").toPath(), mine, StandardCharsets.UTF_8);

        ShippedShapes.updateUntouchedDhds(folder, List.of("Fixture.shape"), listOf("dhd/Fixture.shape", OLD_DHD));

        assertEquals(mine, Files.readString(new File(folder, "Fixture.shape").toPath(), StandardCharsets.UTF_8));
        assertFalse(new File(folder, "Fixture.shape.old").exists());
    }

    @Test
    void updatingNeverCreatesAMissingDhdFolderAndTheSwitchShipsItsLists()
    {
        final File folder = new File(dir, "dhd");

        ShippedShapes.updateUntouchedDhds(folder, List.of("Fixture.shape"), listOf("dhd/Fixture.shape", OLD_DHD));
        ShippedShapes.updateUntouchedDhds(folder);

        assertFalse(folder.exists(), "updating judges what is there; writing a missing type is restoreMissingDhds' job");
        assertEquals(List.of("Plain.shape", "Sign.shape"), ShippedShapes.DHD_NAMES);
        assertEquals(List.of("StandardSignDial.shape", "HorizontalSignDial.shape"), ShippedShapes.RETIRED_NAMES);
        assertEquals(List.of("Standard.shape", "Horizontal.shape", "Large.shape", "Grand.shape", "Massive.shape"),
            ShippedShapes.V3_RING_NAMES);
    }

    // ---- retiring ---------------------------------------------------------------------------

    private static final String OLD_SHAPE = "Name=Gone\nVersion=2\n";

    private static Set<String> shippedGone()
    {
        return Set.of("Gone.shape " + ShippedShapes.hash(OLD_SHAPE));
    }

    @Test
    void anUntouchedRetiredShapeIsRenamedNeverDeleted() throws Exception
    {
        Files.writeString(new File(dir, "Gone.shape").toPath(), OLD_SHAPE, StandardCharsets.UTF_8);

        ShippedShapes.retireUntouched(dir, List.of("Gone.shape"), shippedGone());

        assertFalse(new File(dir, "Gone.shape").exists());
        assertEquals(OLD_SHAPE, Files.readString(new File(dir, "Gone.shape.old").toPath(), StandardCharsets.UTF_8));
    }

    @Test
    void anEditedRetiredShapeStaysExactlyWhereItIs() throws Exception
    {
        final String mine = OLD_SHAPE + "# mine\n";
        Files.writeString(new File(dir, "Gone.shape").toPath(), mine, StandardCharsets.UTF_8);

        ShippedShapes.retireUntouched(dir, List.of("Gone.shape"), shippedGone());

        assertEquals(mine, Files.readString(new File(dir, "Gone.shape").toPath(), StandardCharsets.UTF_8));
        assertFalse(new File(dir, "Gone.shape.old").exists());
    }

    @Test
    void aRetiredShapeIsLeftIfAnOldCopyIsAlreadyThere() throws Exception
    {
        Files.writeString(new File(dir, "Gone.shape").toPath(), OLD_SHAPE, StandardCharsets.UTF_8);
        Files.writeString(new File(dir, "Gone.shape.old").toPath(), "somebody's own backup\n", StandardCharsets.UTF_8);

        ShippedShapes.retireUntouched(dir, List.of("Gone.shape"), shippedGone());

        assertTrue(new File(dir, "Gone.shape").exists());
        assertEquals("somebody's own backup\n", Files.readString(new File(dir, "Gone.shape.old").toPath(), StandardCharsets.UTF_8));
    }

    @Test
    void retiringDoesNothingWithoutAShippedList() throws Exception
    {
        Files.writeString(new File(dir, "Gone.shape").toPath(), OLD_SHAPE, StandardCharsets.UTF_8);
        ShippedShapes.retireUntouched(dir, List.of("Gone.shape"), Set.of());
        assertTrue(new File(dir, "Gone.shape").exists(), "with none to go on nothing can be told from an edit");
    }

    // ---- edited copies of a shape that becomes a ring ---------------------------------------

    @Test
    void anEditedVersionTwoCopyOfARingNameIsNotedAndTheBundledRingIsNot() throws Exception
    {
        Files.writeString(new File(dir, "FixtureRing.shape").toPath(), OLD_SHAPE.replace("Gone", "FixtureRing"), StandardCharsets.UTF_8);
        assertEquals(List.of("FixtureRing.shape"), ShippedShapes.editedLegacyCopies(dir, List.of("FixtureRing.shape"), Set.of()));

        Files.writeString(new File(dir, "FixtureRing.shape").toPath(), ShippedShapes.bundled("gate", "FixtureRing.shape"), StandardCharsets.UTF_8);
        assertTrue(ShippedShapes.editedLegacyCopies(dir, List.of("FixtureRing.shape"), Set.of()).isEmpty(), "the version 3 file is not a legacy copy");

        assertTrue(ShippedShapes.editedLegacyCopies(dir, List.of("Absent.shape"), Set.of()).isEmpty());
        Files.writeString(new File(dir, "FixtureRing.shape").toPath(), OLD_SHAPE.replace("Gone", "FixtureRing"), StandardCharsets.UTF_8);
        ShippedShapes.noteLegacyCopies(dir, List.of("FixtureRing.shape"));
        verify(plugin).prettyLog(org.mockito.ArgumentMatchers.eq(java.util.logging.Level.INFO),
            org.mockito.ArgumentMatchers.contains("FixtureRing.shape is an edited copy"));
    }

    @Test
    void aShippedOldCopyDoesNotBlockRetiringButAUsersOwnStillDoes() throws Exception
    {
        final String shippedOld = "Name=Gone\nVersion=2\n# an earlier shipped version\n";
        final Set<String> list = Set.of("Gone.shape " + ShippedShapes.hash(OLD_SHAPE), "Gone.shape " + ShippedShapes.hash(shippedOld));
        Files.writeString(new File(dir, "Gone.shape").toPath(), OLD_SHAPE, StandardCharsets.UTF_8);
        Files.writeString(new File(dir, "Gone.shape.old").toPath(), shippedOld, StandardCharsets.UTF_8);

        ShippedShapes.retireUntouched(dir, List.of("Gone.shape"), list);

        assertFalse(new File(dir, "Gone.shape").exists(), "the .old was one the plugin wrote, so nothing of the user's is lost");
        assertEquals(OLD_SHAPE, Files.readString(new File(dir, "Gone.shape.old").toPath(), StandardCharsets.UTF_8));
    }

    private static void loadOneRingAndOneDhd(final File root, final String ring, final String dhd) throws Exception
    {
        final File rings = new File(root, "gate");
        final File dhds = new File(root, "dhd");
        assertTrue(rings.mkdirs() && dhds.mkdirs());
        Files.write(new File(rings, ring + ".shape").toPath(), List.of("Name=" + ring, "Version=3", "GateShape=", "", "Layer#1=",
            "[S][S][S]", "[S][P][S]", "[S][S:EP][S]", ""));
        Files.write(new File(dhds, dhd + ".shape").toPath(), List.of("Name=" + dhd, "Version=3", "Type=DHD", "Layer#1=", "[S:A]"));
        V3ShapeRegistry.load(rings, dhds);
    }

    @Test
    void anAliasAppliesOnlyWhereItsRingAndDhdTypeAreLoadedAndNoVersionTwoShapeHasItsName() throws Exception
    {
        assertTrue(ShapeAliases.expand("StandardSignDial").refusal().contains("no ring called Standard"));
        loadOneRingAndOneDhd(new File(dir, "a"), "Standard", "Plain");
        assertTrue(ShapeAliases.expand("StandardSignDial").refusal().contains("no DHD type called Sign"));
        V3ShapeRegistry.clear();
        loadOneRingAndOneDhd(new File(dir, "b"), "Standard", "Sign");
        assertEquals("Standard", ShapeAliases.expand("standardsigndial").alias().ring());
        assertTrue(ShapeAliases.expand("Standard").refusal().contains("not an old paired shape name"));

        final StargateShape edited = new StargateShape();
        edited.setShapeName("StandardSignDial");
        StargateShapeRegistry.getStargateShapes().put("StandardSignDial", edited);
        try
        {
            assertTrue(ShapeAliases.expand("StandardSignDial").refusal().contains("a version 2 shape called StandardSignDial is loaded"),
                "an edited copy of the old file is still that shape");
        }
        finally
        {
            StargateShapeRegistry.getStargateShapes().remove("StandardSignDial");
            V3ShapeRegistry.clear();
        }
    }

    @Test
    void anUntouchedOlderCopyTheStartSkippedIsNotReportedAsEdited() throws Exception
    {
        final String older = OLD_SHAPE.replace("Gone", "FixtureRing");
        Files.writeString(new File(dir, "FixtureRing.shape").toPath(), older, StandardCharsets.UTF_8);
        final Set<String> shipped = Set.of("FixtureRing.shape " + ShippedShapes.hash(older));

        assertTrue(ShippedShapes.editedLegacyCopies(dir, List.of("FixtureRing.shape"), shipped).isEmpty(),
            "a version some release shipped was never edited");
        assertEquals(List.of("FixtureRing.shape"), ShippedShapes.editedLegacyCopies(dir, List.of("FixtureRing.shape"), Set.of()),
            "with no list to go on it cannot be told from an edit");
    }
}
