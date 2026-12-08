package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.logic.ShapeFileValidator;

/**
 * The switch (plan #46, piece 4): the six shipped gate shapes are version 3 rings and the two DHD types ship beside them,
 * and a server upgrading from 1.14 keeps what it had.
 *
 * <p>The folder a 1.14 server has is the nine version 2 files, which this class keeps as test resources
 * ({@code src/test/resources/shapes/legacy}); every one of them is in the shipped list, so an untouched copy is told from
 * an edited one. These are the golden upgrade tests: what 1.14 wrote goes in, and what a server owner finds afterwards is
 * checked.
 */
class SwitchUpgradeTest
{
    private static final List<String> RINGS = List.of("Standard", "Horizontal", "Large", "Grand", "Massive");

    /** Still version 2 files after the switch: Minimal's one frame cell is lit, which a ring's search cannot start from. */
    private static final List<String> STAY_VERSION_2 = List.of("Minimal", "MinimalSignDial");

    private static final List<String> RETIRED = List.of("StandardSignDial", "HorizontalSignDial");

    private static final Path LEGACY = Paths.get("src/test/resources/shapes/legacy");

    @TempDir
    File dir;

    private WormholeXTreme plugin;

    @BeforeEach
    void setUp() throws Exception
    {
        plugin = PluginTestSupport.install();
    }

    @AfterEach
    void tearDown() throws Exception
    {
        V3ShapeRegistry.clear();
        StargateShapeRegistry.getStargateShapes().clear();
        PluginTestSupport.remove();
    }

    /** Every file 1.14 shipped, as a server that never edited one has them. */
    private void aFolderAsRelease114LeftIt() throws IOException
    {
        for (final List<String> names : List.of(RINGS, RETIRED, STAY_VERSION_2))
        {
            for (final String name : names)
            {
                Files.copy(LEGACY.resolve(name + ".shape"), dir.toPath().resolve(name + ".shape"));
            }
        }
    }

    private static String text(final Path file) throws IOException
    {
        return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private ShapeKind kindOf(final String name) throws IOException
    {
        return ShapeHeader.read(text(dir.toPath().resolve(name)).split("\n", -1)).kind();
    }

    @Test
    void theFiveShippedRingsAreVersion3AndTheOldTwoAreNoLongerShipped()
    {
        assertEquals(ShippedShapes.NAMES, List.of("Standard.shape", "Minimal.shape", "MinimalSignDial.shape", "Horizontal.shape",
            "Large.shape", "Grand.shape", "Massive.shape"));
        assertEquals(ShippedShapes.V3_RING_NAMES, RINGS.stream().map(n -> n + ".shape").toList());
        assertEquals(ShippedShapes.RETIRED_NAMES, RETIRED.stream().map(n -> n + ".shape").toList());
        assertEquals(ShippedShapes.DHD_NAMES, List.of("Plain.shape", "Sign.shape"));
        for (final String ring : RINGS)
        {
            final String bundled = ShippedShapes.bundled(ring + ".shape");
            assertEquals(ShapeKind.RING, ShapeHeader.read(bundled.split("\n", -1)).kind(), ring);
            assertTrue(ShapeFileValidator.validate(bundled.split("\n", -1)).isValid(), ring + " is a valid ring");
        }
        for (final String type : List.of("Plain", "Sign"))
        {
            final String bundled = ShippedShapes.bundled("dhd", type + ".shape");
            assertEquals(ShapeKind.DHD, ShapeHeader.read(bundled.split("\n", -1)).kind(), type);
            assertTrue(ShapeFileValidator.validate(bundled.split("\n", -1)).isValid(), type + " is a valid DHD type");
        }
        for (final String old : RETIRED)
        {
            assertNull(ShippedShapes.bundled(old + ".shape"), old + " is not in the jar any more");
        }
    }

    @Test
    void aFolderOfUntouched114ShapesGetsTheRingsAndKeepsEveryOldFileAsABackup() throws Exception
    {
        aFolderAsRelease114LeftIt();

        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);

        for (final String ring : RINGS)
        {
            assertEquals(ShippedShapes.bundled(ring + ".shape"), text(dir.toPath().resolve(ring + ".shape")), ring + " is the new ring");
            assertEquals(ShapeKind.RING, kindOf(ring + ".shape"));
            assertEquals(text(LEGACY.resolve(ring + ".shape")), text(dir.toPath().resolve(ring + ".shape.old")),
                ring + ".old is the 1.14 file, byte for byte");
        }
        for (final String old : RETIRED)
        {
            assertFalse(new File(dir, old + ".shape").exists(), old + " is retired");
            assertEquals(text(LEGACY.resolve(old + ".shape")), text(dir.toPath().resolve(old + ".shape.old")),
                old + ".old is the 1.14 file");
        }
        for (final String same : STAY_VERSION_2)
        {
            assertEquals(text(LEGACY.resolve(same + ".shape")), text(dir.toPath().resolve(same + ".shape")), same + " is untouched");
            assertFalse(new File(dir, same + ".shape.old").exists(), same + " is not replaced");
            assertEquals(ShapeKind.LEGACY, kindOf(same + ".shape"));
        }
    }

    @Test
    void anEditedShippedShapeIsLeftExactlyAsItIsAndNamedOnceInTheLog() throws Exception
    {
        aFolderAsRelease114LeftIt();
        final Path standard = dir.toPath().resolve("Standard.shape");
        final String mine = text(standard) + "# my own note\n";
        Files.writeString(standard, mine, StandardCharsets.UTF_8);

        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);
        ShippedShapes.noteLegacyCopies(dir);

        assertEquals(mine, text(standard), "never overwritten");
        assertFalse(new File(dir, "Standard.shape.old").exists(), "and never renamed");
        assertEquals(ShapeKind.LEGACY, kindOf("Standard.shape"), "it keeps running as a legacy shape");
        verify(plugin, times(1)).prettyLog(eq(Level.INFO), contains("Gate shape Standard.shape is an edited copy"));
        verify(plugin, never()).prettyLog(eq(Level.INFO), contains("Gate shape Horizontal.shape is an edited copy"));
        assertEquals(ShapeKind.RING, kindOf("Horizontal.shape"), "the rest are upgraded");
    }

    @Test
    void anEditedStandardIsNamedOnceInTotalNotTwiceAndNotOnEveryStart() throws Exception
    {
        aFolderAsRelease114LeftIt();
        final Path standard = dir.toPath().resolve("Standard.shape");
        Files.writeString(standard, text(standard) + "# my own note" + System.lineSeparator(), StandardCharsets.UTF_8);

        for (int start = 0; start < 3; start++)
        {
            ShippedShapes.updateUntouched(dir);
            ShippedShapes.retireUntouched(dir);
            ShippedShapes.noteLegacyCopies(dir);
        }

        verify(plugin, times(1)).prettyLog(eq(Level.INFO), contains("Standard.shape"));
    }

    @Test
    void anEditAfterAnEarlierEditWasClearedAwayIsNamedAgain() throws Exception
    {
        aFolderAsRelease114LeftIt();
        final Path standard = dir.toPath().resolve("Standard.shape");
        Files.writeString(standard, text(standard) + "# my own note" + System.lineSeparator(), StandardCharsets.UTF_8);
        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);
        ShippedShapes.noteLegacyCopies(dir);

        Files.delete(standard);
        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);
        Files.writeString(standard, ShippedShapes.bundled("Standard.shape"), StandardCharsets.UTF_8);
        ShippedShapes.noteLegacyCopies(dir);
        assertEquals(ShapeKind.RING, kindOf("Standard.shape"), "the shipped ring is back");

        Files.writeString(standard, text(standard) + "# edited again" + System.lineSeparator(), StandardCharsets.UTF_8);
        ShippedShapes.updateUntouched(dir);
        ShippedShapes.noteLegacyCopies(dir);

        verify(plugin, times(1)).prettyLog(eq(Level.INFO), contains("Standard.shape has been edited"));
    }

    @Test
    void anEditedSignDialIsLeftWhereItIsAndKeepsWorkingAsALegacyShape() throws Exception
    {
        aFolderAsRelease114LeftIt();
        final Path sign = dir.toPath().resolve("StandardSignDial.shape");
        final String mine = text(sign).replace("LIGHT_TICKS = 10", "LIGHT_TICKS = 4");
        assertNotEquals(text(sign), mine, "the edit is a real one");
        Files.writeString(sign, mine, StandardCharsets.UTF_8);

        // As a start does it: the update first, so the rings the old names stand for are version 3 when retiring looks.
        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);

        assertEquals(mine, text(sign));
        assertFalse(new File(dir, "StandardSignDial.shape.old").exists());
        assertTrue(new File(dir, "HorizontalSignDial.shape.old").exists(), "its untouched twin is retired");
    }

    @Test
    void aSignDialIsKeptWhileItsRingIsAnEditedVersion2CopyBecauseNothingStandsInForIt() throws Exception
    {
        aFolderAsRelease114LeftIt();
        final Path standard = dir.toPath().resolve("Standard.shape");
        Files.writeString(standard, text(standard).replace("LIGHT_TICKS = 10", "LIGHT_TICKS = 4"), StandardCharsets.UTF_8);

        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);

        assertTrue(new File(dir, "StandardSignDial.shape").isFile(), "untouched, but the Standard ring it stands for is not loaded");
        assertFalse(new File(dir, "StandardSignDial.shape.old").exists());
        assertTrue(new File(dir, "HorizontalSignDial.shape.old").exists(), "the one whose ring is loaded is retired");
    }

    @Test
    void aSignDialIsKeptWhileItsUntouchedRingStaysVersion2BecauseTheOwnersOldCopyBlockedTheUpdate() throws Exception
    {
        aFolderAsRelease114LeftIt();
        // Standard.shape is the untouched 1.14 file, but the owner keeps their own Standard.shape.old beside it, so
        // the update skips it: Standard stays version 2 and no ring is there for StandardSignDial to stand for.
        Files.writeString(dir.toPath().resolve("Standard.shape.old"), "# my own backup", StandardCharsets.UTF_8);
        Files.writeString(dir.toPath().resolve("Horizontal.shape.old"), "# my own backup", StandardCharsets.UTF_8);

        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);

        assertEquals(ShapeKind.LEGACY, kindOf("Standard.shape"), "the update was skipped");
        assertTrue(new File(dir, "StandardSignDial.shape").isFile(), "so the sign dial that needs it is not retired");
        assertTrue(new File(dir, "HorizontalSignDial.shape").isFile(), "nor is the other, for the same reason");
        assertFalse(new File(dir, "StandardSignDial.shape.old").exists());
    }

    @Test
    void theStartThatRetiresTheSignDialsSaysOnceThatTheirPermissionsAreUnchangedAndNoLaterStartDoes() throws Exception
    {
        aFolderAsRelease114LeftIt();

        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);

        verify(plugin, times(1)).prettyLog(eq(Level.INFO), contains("a sign gate is now a ring with the Sign DHD type"));

        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);

        verify(plugin, times(1)).prettyLog(eq(Level.INFO), contains("a sign gate is now a ring with the Sign DHD type"));
    }

    @Test
    void aFolderWithNoSignDialToRetireGetsNoSuchNote()
    {
        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);

        verify(plugin, never()).prettyLog(eq(Level.INFO), contains("a sign gate is now a ring with the Sign DHD type"));
    }

    @Test
    void aSecondStartChangesNothingMore() throws Exception
    {
        aFolderAsRelease114LeftIt();
        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);
        final String before = Files.readString(dir.toPath().resolve("Standard.shape.old"));

        ShippedShapes.updateUntouched(dir);
        ShippedShapes.retireUntouched(dir);

        assertEquals(before, Files.readString(dir.toPath().resolve("Standard.shape.old")));
        assertEquals(ShippedShapes.bundled("Standard.shape"), text(dir.toPath().resolve("Standard.shape")));
    }

    @Test
    void aNewServerGetsTheFiveRingsAndTheTwoDhdTypesAndLoadsThem()
    {
        final File rings = new File(dir, "shapes/gate");
        final File dhds = new File(dir, "shapes/dhd");

        StargateShapeRegistry.loadShapes(rings, dhds);

        assertEquals(RINGS.stream().sorted().toList(), V3ShapeRegistry.getRings().keySet().stream().sorted().toList());
        assertEquals(List.of("Plain", "Sign"), V3ShapeRegistry.getDhds().keySet().stream().sorted().toList());
        assertEquals(List.of("Minimal", "MinimalSignDial"), StargateShapeRegistry.getStargateShapes().keySet().stream().sorted().toList(),
            "Minimal stays a version 2 shape, and there is no placeholder called Standard to hide the ring");
    }

    @Test
    void aServerWhoseStandardIsAnEditedVersion2FileKeepsItAndGetsTheOtherRings() throws Exception
    {
        final File rings = new File(dir, "shapes/gate");
        final File dhds = new File(dir, "shapes/dhd");
        assertTrue(rings.mkdirs());
        final String mine = text(LEGACY.resolve("Standard.shape")) + "# mine\n";
        Files.writeString(new File(rings, "Standard.shape").toPath(), mine, StandardCharsets.UTF_8);

        StargateShapeRegistry.loadShapes(rings, dhds);

        assertEquals(mine, text(new File(rings, "Standard.shape").toPath()));
        final Map<String, StargateShape> v2 = StargateShapeRegistry.getStargateShapes();
        assertTrue(v2.containsKey("Standard"), "the edited copy runs as a legacy shape");
        assertFalse(V3ShapeRegistry.getRings().containsKey("Standard"), "so the new ring of that name is not installed over it");
        assertTrue(V3ShapeRegistry.getRings().containsKey("Horizontal"));
        assertEquals(RINGS.size() - 1, V3ShapeRegistry.getRings().size());
    }

    @Test
    void aDeletedShippedRingComesBackAndRetiredFilesDoNot()
    {
        final File rings = new File(dir, "shapes/gate");
        final File dhds = new File(dir, "shapes/dhd");
        StargateShapeRegistry.loadShapes(rings, dhds);
        assertTrue(new File(rings, "Grand.shape").delete());

        StargateShapeRegistry.loadShapes(rings, dhds);

        assertTrue(new File(rings, "Grand.shape").isFile());
        for (final String old : RETIRED)
        {
            assertFalse(new File(rings, old + ".shape").exists(), old);
        }
    }

    /**
     * The marker reference at the top of each shipped ring says the same thing, as it did in the nine version 2 files
     * ({@code ShippedShapeReferenceBlockTest} keeps watching those), and says what a ring has: no DHD markers except
     * {@code :DHD}, and nothing of the old shapes the files were made from.
     */
    @Test
    void everyShippedRingCarriesTheSameReferenceBlockAndSaysNothingOfTheOldDhdMarkers()
    {
        String first = null;
        for (final String ring : RINGS)
        {
            final List<String> lines = List.of(ShippedShapes.bundled(ring + ".shape").split("\n", -1));
            final int end = lines.indexOf(lines.stream().filter(l -> l.contains("until gate is shutdown.")).findFirst().orElseThrow());
            final String reference = String.join("\n", lines.subList(0, end + 1)).replaceFirst("(?m)^Name=.*$", "Name=");
            if (first == null)
            {
                first = reference;
            }
            assertEquals(first, reference, ring + " carries a different reference block");
            assertTrue(reference.contains(":DHD = "), ring + " documents :DHD");
            assertFalse(reference.contains("[RD] ="), ring + " still documents a redstone marker");
            assertFalse(reference.contains(":IA = "), ring + " still documents the iris marker");
        }
    }
}
