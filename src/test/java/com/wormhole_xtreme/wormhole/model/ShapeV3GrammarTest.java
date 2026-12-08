package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.logic.ShapeFileValidator;
import com.wormhole_xtreme.wormhole.logic.StargateShapeFactory;

/**
 * The {@code Version=3} shape grammar (plan #46, piece 1): the header, the rules, the ring and DHD
 * models, the loaders, and that nothing about a legacy file moved.
 */
class ShapeV3GrammarTest
{
    @TempDir
    File tempDir;

    private Map<String, StargateShape> savedShapes;

    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));
        savedShapes = new HashMap<>(StargateShapeRegistry.getStargateShapes());
        StargateShapeRegistry.getStargateShapes().clear();
        V3ShapeRegistry.clear();
    }

    @AfterEach
    void tearDown()
    {
        StargateShapeRegistry.getStargateShapes().clear();
        StargateShapeRegistry.getStargateShapes().putAll(savedShapes);
        V3ShapeRegistry.clear();
    }

    // ---- fixtures -------------------------------------------------------------------------

    private static String[] ring(final String... extra)
    {
        final List<String> lines = new ArrayList<>(List.of(
            "Name=TestRing", "Version=3", "GateShape=", "",
            "Layer#1=",
            "[S][S][S]",
            "[S][P][S]",
            "[S][S:EP][S]", "",
            "Layer#2=",
            "[I][I][I]",
            "[I][I:DHD][I]",
            "[I][I][I]", ""));
        lines.addAll(List.of(extra));
        return lines.toArray(new String[0]);
    }

    private static String[] dhd(final String... extra)
    {
        final List<String> lines = new ArrayList<>(List.of(
            "Name=TestSign", "Version=3", "Type=DHD", "RANGE=8", "GateShape=", "",
            "Layer#1=",
            "[I][I][I]",
            "[RD][S:A][S:D]",
            "[RA][S:IA][S]", ""));
        lines.addAll(List.of(extra));
        return lines.toArray(new String[0]);
    }

    /** Replaces one line of a fixture, which must be there. */
    private static String[] with(final String[] lines, final String from, final String to)
    {
        final String[] out = lines.clone();
        for (int i = 0; i < out.length; i++)
        {
            if (out[i].equals(from))
            {
                out[i] = to;
                return out;
            }
        }
        throw new AssertionError("fixture has no line " + from);
    }

    private static boolean mentions(final List<String> problems, final String... words)
    {
        return problems.stream().anyMatch(p -> java.util.Arrays.stream(words).allMatch(p::contains));
    }

    /** The nine version 2 shapes 1.14 shipped, kept as test resources: the shipped ones are rings now, apart from Minimal. */
    private static final List<String> VERSION_2_NINE = List.of("Standard.shape", "StandardSignDial.shape", "Minimal.shape",
        "MinimalSignDial.shape", "Horizontal.shape", "HorizontalSignDial.shape", "Large.shape", "Grand.shape", "Massive.shape");

    private static String[] shipped(final String name) throws IOException
    {
        try (InputStream is = ShapeV3GrammarTest.class.getResourceAsStream("/shapes/legacy/" + name))
        {
            assertNotNull(is, name);
            return new String(is.readAllBytes(), StandardCharsets.UTF_8).split("\\r?\\n");
        }
    }

    // ---- header ---------------------------------------------------------------------------

    @Test
    void aFileWithNoVersionOrVersionTwoIsLegacyWhateverElseItSays()
    {
        assertEquals(ShapeKind.LEGACY, ShapeHeader.read(new String[] {"Name=A"}).kind());
        assertEquals(ShapeKind.LEGACY, ShapeHeader.read(new String[] {"Name=A", "Version=2"}).kind());
        assertEquals(ShapeKind.LEGACY, ShapeHeader.read(new String[] {"Version=2", "Type=DHD"}).kind(),
            "Type= means nothing before Version=3");
        assertEquals(ShapeKind.LEGACY, ShapeHeader.read(new String[] {"Version=banana"}).kind());
        assertFalse(ShapeHeader.read(new String[] {"Version=2"}).isV3());
    }

    @Test
    void versionThreeIsARingUnlessTypeSaysDhd()
    {
        assertEquals(ShapeKind.RING, ShapeHeader.read(new String[] {"Version=3"}).kind());
        assertEquals(ShapeKind.RING, ShapeHeader.read(new String[] {"Version=3", "Type=Ring"}).kind());
        assertEquals(ShapeKind.DHD, ShapeHeader.read(new String[] {"Version=3", "Type=DHD"}).kind());
        assertEquals(ShapeKind.DHD, ShapeHeader.read(new String[] {"Version=3;", "Type=dhd;"}).kind(),
            "a trailing ; and capitals are tolerated in the value");
        assertEquals(ShapeKind.LEGACY, ShapeHeader.read(new String[] {"Version = 3;", "Type = dhd;"}).kind(),
            "only a line that starts exactly Version= is the version, as the legacy factory reads it");
        assertEquals("X", ShapeHeader.read(new String[] {"# Name=No", "Name=X", "Version=3"}).name());
    }

    @Test
    void anUnknownTypeIsRefusedByNameNotGuessedAt()
    {
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> ShapeHeader.read(new String[] {"Version=3", "Type=Sign"}));
        assertTrue(e.getMessage().contains("Sign"));
        assertTrue(mentions(ShapeV3Rules.problems(new String[] {"Version=3", "Type=Sign"}), "Ring or DHD"));
    }

    // ---- rules: good ----------------------------------------------------------------------

    @Test
    void aCleanRingAndACleanDhdTypeBreakNoRule()
    {
        assertEquals(List.of(), ShapeV3Rules.problems(ring()));
        assertEquals(List.of(), ShapeV3Rules.problems(dhd()));
    }

    @Test
    void aLegacyFileIsNotJudgedByTheVersionThreeRules()
    {
        assertEquals(List.of(), ShapeV3Rules.problems(new String[] {"Name=Old", "Version=2", "Layer#1=", "[S:A][S:A]"}));
    }

    @Test
    void anUnknownSettingIsRefusedBecauseTheListOfSettingsIsClosed()
    {
        final String[] lines = ring("SOMETHING_FROM_LATER=7");
        assertTrue(mentions(ShapeV3Rules.problems(lines), "unknown setting", "SOMETHING_FROM_LATER="), ShapeV3Rules.problems(lines).toString());
        final String[] ignoredOnly = ring("REDSTONE_ACTIVATED=TRUE");
        assertEquals(List.of(), ShapeV3Rules.problems(ignoredOnly));
        assertFalse(new RingShape(ignoredOnly).isShapeRedstoneActivated(), "the DHD type owns redstone now");
    }

    // ---- rules: bad ring ------------------------------------------------------------------

    @Test
    void aRingMayNotCarryTheDhdsMarkers()
    {
        for (final String marker : new String[] {"S:A", "S:D", "S:IA"})
        {
            final List<String> problems = ShapeV3Rules.problems(with(ring(), "[S][S][S]", "[S][" + marker + "][S]"));
            assertTrue(mentions(problems, ":" + marker.substring(2), "belongs to a DHD type"), marker + ": " + problems);
        }
        for (final String marker : new String[] {"RA", "RD", "RS"})
        {
            final List<String> problems = ShapeV3Rules.problems(with(ring(), "[I][I][I]", "[" + marker + "][I][I]"));
            assertTrue(mentions(problems, "[" + marker + "]", "belongs to a DHD type"), marker + ": " + problems);
        }
    }

    @Test
    void aRingWithTwoDhdSpotsOrNoNameOrNoRowsIsRefused()
    {
        assertTrue(mentions(ShapeV3Rules.problems(with(ring(), "[I][I][I]", "[I:DHD][I][I]")), "more than one :DHD"));
        assertTrue(mentions(ShapeV3Rules.problems(with(ring(), "Name=TestRing", "# no name")), "no Name="));
        assertTrue(mentions(ShapeV3Rules.problems(new String[] {"Name=X", "Version=3"}), "no Layer"));
    }

    @Test
    void raggedRowsAndUnevenLayersAreNamedWhereTheyAre()
    {
        final List<String> row = ShapeV3Rules.problems(with(ring(), "[S][P][S]", "[S][P]"));
        assertTrue(mentions(row, "Layer#1 row 2", "2 cells", "expected 3"), row.toString());

        final List<String> layer = ShapeV3Rules.problems(
            new String[] {"Name=X", "Version=3", "Layer#1=", "[S][S]", "[S][S]", "Layer#2=", "[I][I]"});
        assertTrue(mentions(layer, "Layer#2 has 1 rows", "first layer has 2"), layer.toString());

        final List<String> empty = ShapeV3Rules.problems(new String[] {"Name=X", "Version=3", "Layer#1=", "[S]", "Layer#2=", ""});
        assertTrue(mentions(empty, "Layer#2 has no rows"), empty.toString());
    }

    @Test
    void aRingWhoseFrameCellsAreAllLitIsRefused()
    {
        final List<String> allLit = ShapeV3Rules.problems(new String[] {"Name=X", "Version=3", "Layer#1=",
            "[S:L#1][S:L#2]", "[S:EP:L#3][P]"});
        assertTrue(mentions(allLit, "at least one frame cell", "not lit"), allLit.toString());

        final List<String> oneUnlit = ShapeV3Rules.problems(new String[] {"Name=X", "Version=3", "Layer#1=",
            "[S:L#1][S]", "[S:EP:L#3][P]"});
        assertFalse(mentions(oneUnlit, "at least one frame cell"), oneUnlit.toString());
    }

    @Test
    void aLenientChevronIsNoFrameCellForTheRuleThatNeedsOne()
    {
        final List<String> onlyChevrons = ShapeV3Rules.problems(new String[] {"Name=X", "Version=3", "Layer#1=",
            "[S:C][S:C]", "[S:EP:C][P]"});
        assertTrue(mentions(onlyChevrons, "at least one frame cell"), onlyChevrons.toString());
    }

    /** The rule agrees with what the reader records: a ring that passes it has a frame cell that is not lit. */
    @Test
    void theUnlitFrameCellRuleAgreesWithTheModelTheReaderBuilds()
    {
        final String[][] rings = {
            {"Name=X", "Version=3", "GateShape=", "", "Layer#1=", "[S:C][S]", "[S:EP][P]"},
            {"Name=X", "Version=3", "GateShape=", "", "Layer#1=", "[S:L#1][S]", "[S:EP:L#2][P]"},
            {"Name=X", "Version=3", "GateShape=", "", "Layer#1=", "[S:C][S:L#1]", "[S:EP:C][P]"},
            {"Name=X", "Version=3", "GateShape=", "", "Layer#1=", "[C][S:L#1]", "[S:EP:L#1][P]"}};
        for (final String[] file : rings)
        {
            final boolean ruleSays = !mentions(ShapeV3Rules.problems(file), "at least one frame cell");
            boolean readerHas = false;
            if (ruleSays)
            {
                final RingShape ring = new RingShape(file);
                for (final StargateShapeLayer layer : ring.getShapeLayers())
                {
                    if (layer == null)
                    {
                        continue;
                    }
                    final java.util.Set<String> lit = new java.util.HashSet<>();
                    layer.getLayerLightPositions().stream().filter(java.util.Objects::nonNull)
                        .forEach(w -> w.forEach(q -> lit.add(q[1] + "," + q[2])));
                    readerHas |= layer.getLayerBlockPositions().stream().anyMatch(q -> !lit.contains(q[1] + "," + q[2]));
                }
            }
            assertEquals(ruleSays, readerHas, java.util.Arrays.toString(file));
        }
    }

    // ---- rules: bad dhd type --------------------------------------------------------------

    @Test
    void aDhdTypeNeedsExactlyOneButtonHolder()
    {
        final List<String> none = ShapeV3Rules.problems(with(dhd(), "[RD][S:A][S:D]", "[RD][S][S:D]"));
        assertTrue(mentions(none, "needs one :A"), none.toString());

        final List<String> two = ShapeV3Rules.problems(with(dhd(), "[I][I][I]", "[I][I][S:A]"));
        assertTrue(mentions(two, "more than one :A", "found 2"), two.toString());
    }

    @Test
    void aDhdTypeMayNotCarryTheRingsMarkers()
    {
        for (final String marker : new String[] {"EP", "EM", "N", "P", "L#1", "W#2", "DHD"})
        {
            final List<String> problems = ShapeV3Rules.problems(with(dhd(), "[I][I][I]", "[I][I][S:" + marker + "]"));
            assertTrue(mentions(problems, "ring marker", ":" + marker.split("#")[0]), marker + ": " + problems);
        }
    }

    @Test
    void redstoneOnADhdTypeNeedsASignAndACellOfItsOwn()
    {
        final List<String> noSign = ShapeV3Rules.problems(with(dhd(), "[RD][S:A][S:D]", "[RD][S:A][S]"));
        assertTrue(mentions(noSign, "[RD]", "needs a :D"), noSign.toString());

        final List<String> noSignRs = ShapeV3Rules.problems(with(dhd(), "[RD][S:A][S:D]", "[RS][S:A][S]"));
        assertTrue(mentions(noSignRs, "[RS]", "needs a :D"), noSignRs.toString());

        final List<String> shared = ShapeV3Rules.problems(with(dhd(), "[RA][S:IA][S]", "[S:RA][S:IA][S]"));
        assertTrue(mentions(shared, "[RA]", "cell of its own", "Layer#1 row 3, cell 1"), shared.toString());

        final List<String> twoRd = ShapeV3Rules.problems(with(dhd(), "[I][I][I]", "[RD][I][I]"));
        assertTrue(mentions(twoRd, "more than one [RD]"), twoRd.toString());
    }

    @Test
    void theHolderMarkersMayNotShareABlock()
    {
        final List<String> problems = ShapeV3Rules.problems(with(dhd(), "[RD][S:A][S:D]", "[RD][S:A:D][S]"));
        assertTrue(mentions(problems, "more than one of :A, :D and :IA"), problems.toString());
    }

    @Test
    void rangeIsAWholeNumberUpToTheCeiling()
    {
        for (final String bad : new String[] {"RANGE=0", "RANGE=33", "RANGE=-1", "RANGE=far", "RANGE=2.5", "RANGE="})
        {
            assertTrue(mentions(ShapeV3Rules.problems(with(dhd(), "RANGE=8", bad)), "RANGE="), bad);
        }
        for (final String good : new String[] {"RANGE=1", "RANGE = 32;", "RANGE=12"})
        {
            assertEquals(List.of(), ShapeV3Rules.problems(with(dhd(), "RANGE=8", good)), good);
        }
    }

    @Test
    void theModelsRefuseWhatTheRulesRefuse()
    {
        final String[] ringWithA = with(ring(), "[S][P][S]", "[S][S:A][S]");
        final String[] dhdWithoutA = with(dhd(), "[RD][S:A][S:D]", "[RD][S][S:D]");
        final String[] aDhd = dhd();
        final String[] aRing = ring();
        final String[] ringWithoutExit = with(ring(), "[S][S:EP][S]", "[S][S][S]");
        assertThrows(IllegalArgumentException.class, () -> new RingShape(ringWithA));
        assertThrows(IllegalArgumentException.class, () -> new DhdShape(dhdWithoutA));
        assertThrows(IllegalArgumentException.class, () -> new RingShape(aDhd), "a DHD file is not a ring");
        assertThrows(IllegalArgumentException.class, () -> new DhdShape(aRing), "a ring file is not a DHD type");
        assertThrows(IllegalArgumentException.class, () -> new RingShape(ringWithoutExit), "a ring still needs somewhere to arrive");
    }

    // ---- models ---------------------------------------------------------------------------

    @Test
    void aRingReadsLikeAnyShapeAndSaysWhereItsDhdGoes()
    {
        final RingShape ring = new RingShape(ring());

        assertEquals("TestRing", ring.getShapeName());
        assertArrayEquals(new int[] {0, 0, 1}, ring.getShapeEnterPosition());
        assertEquals(8, ring.getShapeLayers().get(1).getLayerBlockPositions().size());
        assertTrue(ring.hasDhdSpot());
        assertEquals(2, ring.getDhdLayer());
        assertArrayEquals(new int[] {0, 1, 1}, ring.getDhdPosition());
        assertEquals(-1, ring.getShapeActivationLayer(), "a ring has no activation block of its own");
    }

    @Test
    void aRingWithNoDhdSpotIsFine()
    {
        final RingShape ring = new RingShape(with(ring(), "[I][I:DHD][I]", "[I][I][I]"));

        assertFalse(ring.hasDhdSpot());
        assertEquals(-1, ring.getDhdLayer());
        assertEquals(0, ring.getDhdPosition().length);
    }

    @Test
    void aSignDhdTypeReadsEveryCell()
    {
        final DhdShape sign = new DhdShape(dhd());

        assertEquals("TestSign", sign.getName());
        assertEquals(8, sign.getRange());
        assertTrue(sign.hasSign());
        assertEquals(1, sign.getActivation().layer());
        assertArrayEquals(new int[] {0, 1, 1}, sign.getActivation().position());
        assertArrayEquals(new int[] {0, 1, 0}, sign.getDialSign().orElseThrow().position());
        assertArrayEquals(new int[] {0, 0, 1}, sign.getIrisLever().orElseThrow().position());
        assertArrayEquals(new int[] {0, 1, 2}, sign.getRedstoneDial().orElseThrow().position());
        assertArrayEquals(new int[] {0, 0, 2}, sign.getRedstoneActivated().orElseThrow().position());
        assertTrue(sign.getRedstoneSign().isEmpty());
    }

    @Test
    void aPlainDhdTypeIsJustTheButtonAndHasNoRangeUnlessItSaysSo()
    {
        final DhdShape plain = new DhdShape(new String[] {"Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"});

        assertFalse(plain.hasSign());
        assertEquals(0, plain.getRange(), "0 means the server's dhd-range applies");
        assertTrue(plain.getDialSign().isEmpty());
        assertTrue(plain.getIrisLever().isEmpty());
        assertTrue(plain.getRedstoneDial().isEmpty());
        assertArrayEquals(new int[] {0, 0, 0}, plain.getActivation().position());
    }

    @Test
    void aDhdTypeMayUseSeveralLayersButNotSkipNumbers()
    {
        final DhdShape tall = new DhdShape(new String[] {"Name=Deep", "Version=3", "Type=DHD",
            "Layer#1=", "[S]", "[S]", "", "Layer#2=", "[S]", "[S]", "", "Layer#3=", "[S:A]", "[S:D]"});
        assertEquals(3, tall.getActivation().layer());
        assertEquals(3, tall.getDialSign().orElseThrow().layer());
        assertNotNull(tall.getLayers().get(1));
        final List<String> gap = ShapeV3Rules.problems(new String[] {"Name=Deep", "Version=3", "Type=DHD",
            "Layer#1=", "[S]", "", "Layer#9=", "[S:A]"});
        assertTrue(mentions(gap, "Layer#2 is missing"), gap.toString());
    }

    // ---- round trips against the shipped version 2 files ----------------------------------

    private static final Pattern CELL = Pattern.compile("\\[(.+?)\\]");

    /** Rewrites each cell of every row, keeping only the markers {@code keep} says to. */
    private static String[] rewriteCells(final String[] lines, final java.util.function.Predicate<String> keep)
    {
        final String[] out = new String[lines.length];
        for (int i = 0; i < lines.length; i++)
        {
            if (!lines[i].startsWith("["))
            {
                out[i] = lines[i];
                continue;
            }
            final StringBuilder row = new StringBuilder();
            final Matcher m = CELL.matcher(lines[i]);
            while (m.find())
            {
                final List<String> kept = new ArrayList<>();
                for (final String mod : m.group(1).split(":"))
                {
                    if (keep.test(mod))
                    {
                        kept.add(mod);
                    }
                }
                row.append('[').append(kept.isEmpty() ? "I" : String.join(":", kept)).append(']');
            }
            out[i] = row.toString();
        }
        return out;
    }

    private static boolean notDhdMarker(final String mod)
    {
        return !List.of("A", "D", "IA", "RA", "RD", "RS").contains(mod);
    }

    @Test
    void everyVersion2ShapeBecomesARingWithTheSameGeometryOnceItsDhdMarkersAreTaken() throws IOException
    {
        for (final String name : VERSION_2_NINE)
        {
            final String[] v2 = shipped(name);
            final String[] v3Lines = rewriteCells(v2, ShapeV3GrammarTest::notDhdMarker);
            for (int i = 0; i < v3Lines.length; i++)
            {
                v3Lines[i] = v3Lines[i].equals("Version=2") ? "Version=3" : v3Lines[i];
            }
            assertEquals(List.of(), ShapeV3Rules.problems(v3Lines), name);

            final Stargate3DShape old = new Stargate3DShape(v2);
            final RingShape ring = new RingShape(v3Lines);

            assertEquals(old.getShapeName(), ring.getShapeName(), name);
            assertArrayEquals(old.getShapeEnterPosition(), ring.getShapeEnterPosition(), name);
            assertEquals(old.getShapeLayers().size(), ring.getShapeLayers().size(), name);
            for (int layer = 0; layer < old.getShapeLayers().size(); layer++)
            {
                final StargateShapeLayer was = old.getShapeLayers().get(layer);
                if (was != null)
                {
                    final StargateShapeLayer now = ring.getShapeLayers().get(layer);
                    assertEquals(was.getLayerBlockPositions().size(), now.getLayerBlockPositions().size(), name + " layer " + layer);
                    assertEquals(was.getLayerPortalPositions().size(), now.getLayerPortalPositions().size(), name + " layer " + layer);
                    assertEquals(was.getLayerWooshPositions().size(), now.getLayerWooshPositions().size(), name + " layer " + layer);
                    assertEquals(0, now.getLayerActivationPosition().length, name + ": the DHD's :A is gone");
                }
            }
            assertEquals(ShapeKind.LEGACY, ShapeHeader.read(v2).kind(), name + " itself is still legacy");
        }
    }

    @Test
    void theDhdPillarOfEachSignShapeBecomesADhdTypeWithTheSameCells() throws IOException
    {
        for (final String name : new String[] {"StandardSignDial.shape", "MinimalSignDial.shape", "HorizontalSignDial.shape"})
        {
            final String[] v2 = shipped(name);
            final Stargate3DShape old = new Stargate3DShape(v2);
            final int layer = old.getShapeActivationLayer();
            final StargateShapeLayer was = old.getShapeLayers().get(layer);

            // The DHD's layer on its own, as the first and only layer of a DHD type.
            final List<String> rows = new ArrayList<>();
            boolean inLayer = false;
            for (final String line : v2)
            {
                if (line.startsWith("Layer#"))
                {
                    inLayer = line.equals("Layer#" + layer + "=");
                }
                else if (inLayer && line.startsWith("["))
                {
                    rows.add(line);
                }
            }
            final List<String> text = new ArrayList<>(List.of("Name=" + name, "Version=3", "Type=DHD", "Layer#1="));
            text.addAll(List.of(rewriteCells(rows.toArray(new String[0]),
                mod -> List.of("S", "I", "A", "D", "IA", "RA", "RD", "RS").contains(mod))));
            final String[] lines = text.toArray(new String[0]);

            assertEquals(List.of(), ShapeV3Rules.problems(lines), name);
            final DhdShape dhd = new DhdShape(lines);

            assertArrayEquals(was.getLayerActivationPosition(), dhd.getActivation().position(), name);
            assertArrayEquals(was.getLayerDialSignPosition(), dhd.getDialSign().orElseThrow().position(), name);
            assertArrayEquals(was.getLayerIrisActivationPosition(), dhd.getIrisLever().orElseThrow().position(), name);
            assertEquals(was.getLayerRedstoneDialActivationPosition().length == 3, dhd.getRedstoneDial().isPresent(), name);
            assertEquals(was.getLayerRedstoneGateActivatedPosition().length == 3, dhd.getRedstoneActivated().isPresent(), name);
            assertEquals(was.getLayerRedstoneSignActivationPosition().length == 3, dhd.getRedstoneSign().isPresent(), name);
        }
    }

    // ---- legacy untouched, validator, factory ---------------------------------------------

    @Test
    void everyVersion2ShapeIsStillLegacyAndStillLoadsThroughTheFactoryAndPassesTheValidator() throws IOException
    {
        for (final String name : VERSION_2_NINE)
        {
            final String[] lines = shipped(name);
            assertEquals(ShapeKind.LEGACY, ShapeHeader.read(lines).kind(), name);
            assertTrue(StargateShapeFactory.createShapeFromFile(lines) instanceof Stargate3DShape, name);
            assertTrue(ShapeFileValidator.validate(lines).isValid(), name);
        }
    }

    @Test
    void theGateShapeFactoryRefusesAVersionThreeFileInsteadOfMisreadingItAsTwoDimensional()
    {
        final String[] aRing = ring();
        final String[] aDhd = dhd();
        assertThrows(IllegalArgumentException.class, () -> StargateShapeFactory.createShapeFromFile(aRing));
        assertThrows(IllegalArgumentException.class, () -> StargateShapeFactory.createShapeFromFile(aDhd));
    }

    @Test
    void theValidatorJudgesVersionThreeFilesByTheNewRules()
    {
        final ShapeFileValidator.Result goodRing = ShapeFileValidator.validate(ring());
        assertTrue(goodRing.isValid(), goodRing.getProblems().toString());
        assertEquals("TestRing", goodRing.getShapeName());
        assertTrue(ShapeFileValidator.validate(dhd()).isValid());

        final ShapeFileValidator.Result badRing = ShapeFileValidator.validate(with(ring(), "[S][P][S]", "[S][S:A][S]"));
        assertFalse(badRing.isValid());
        assertTrue(mentions(badRing.getProblems(), ":A", "belongs to a DHD type"));

        final ShapeFileValidator.Result badDhd = ShapeFileValidator.validate(with(dhd(), "[RD][S:A][S:D]", "[RD][S][S:D]"));
        assertFalse(badDhd.isValid());
        assertTrue(mentions(badDhd.getProblems(), "needs one :A"));

        assertFalse(ShapeFileValidator.validate(new String[] {"Version=3", "Type=Sign"}).isValid());
    }

    @Test
    void aValidVersionThreeShapeIsNeverPutInTheGateRegistryByAReloadAndIsReadByTheVersion3Registry()
    {
        try (org.mockito.MockedStatic<V3ShapeRegistry> v3 = org.mockito.Mockito.mockStatic(V3ShapeRegistry.class))
        {
            final ShapeFileValidator.Result result = StargateShapeRegistry.replaceIfValid(ring());

            assertTrue(result.isValid(), result.getProblems().toString());
            v3.verify(V3ShapeRegistry::loadAll);
        }
        assertFalse(StargateShapeRegistry.isStargateShape("TestRing"), "a ring is not a gate shape");
    }

    @Test
    void reloadingARingFileLearnsItsFrameMaterialAsAKnownStructureMaterial()
    {
        final RingShape ring = mock(RingShape.class);
        when(ring.getShapeStructureMaterial()).thenReturn(org.bukkit.Material.GILDED_BLACKSTONE);
        try (org.mockito.MockedStatic<V3ShapeRegistry> v3 = mockStatic(V3ShapeRegistry.class))
        {
            v3.when(V3ShapeRegistry::getRings).thenReturn(java.util.Map.of("TestRing", ring));

            assertTrue(StargateShapeRegistry.replaceIfValid(ring()).isValid());

            assertTrue(StargateShapeRegistry.getKnownStructureMaterials().contains(org.bukkit.Material.GILDED_BLACKSTONE));
        }
    }

    // ---- loaders --------------------------------------------------------------------------

    private static void write(final File dir, final String file, final String... lines) throws IOException
    {
        assertTrue(dir.isDirectory() || dir.mkdirs());
        Files.write(new File(dir, file).toPath(), List.of(lines), StandardCharsets.UTF_8);
    }

    @Test
    void theGateRegistrySkipsVersionThreeFilesAndStillLoadsTheRest() throws IOException
    {
        final File dir = new File(tempDir, "gate");
        write(dir, "AaaRing.shape", ring());
        write(dir, "AaaDhd.shape", dhd());

        StargateShapeRegistry.loadShapes(dir);

        assertFalse(StargateShapeRegistry.isStargateShape("TestRing"), "a ring is not a gate shape yet");
        assertFalse(StargateShapeRegistry.isStargateShape("TestSign"));
        assertTrue(StargateShapeRegistry.isStargateShape("Minimal"), "the shipped version 2 shapes are untouched");
        assertTrue(StargateShapeRegistry.getStargateShapes().size() >= 2);
    }

    @Test
    void aMisCasedCustomSignTypeIsStillASignTypeForTheOldNames() throws IOException
    {
        final File dhds = new File(tempDir, "dhd");
        write(dhds, "Sign.shape", dhd());
        V3ShapeRegistry.load(new File(tempDir, "gate"), dhds);

        assertEquals("StandardSignDial", ShapeAliases.nameFor("Standard", "testsign").orElseThrow());
        assertEquals("StandardSignDial", ShapeAliases.nameFor("Standard", "TestSign").orElseThrow());
    }

    @Test
    void theV3RegistryLoadsRingsAndDhdTypesFromTheirFolders() throws IOException
    {
        final File rings = new File(tempDir, "gate");
        final File dhds = new File(tempDir, "dhd");
        write(rings, "Legacy.shape", shipped("Standard.shape"));
        write(rings, "Ring.shape", ring());
        write(dhds, "Sign.shape", dhd());
        write(dhds, "Plain.shape", "Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]");

        V3ShapeRegistry.load(rings, dhds);

        assertEquals(java.util.Set.of("TestRing"), V3ShapeRegistry.getRings().keySet(), "the legacy file is left to the gate registry");
        assertEquals(java.util.Set.of("Plain", "TestSign"), V3ShapeRegistry.getDhds().keySet());
        assertTrue(V3ShapeRegistry.getDhds().get("TestSign").hasSign());
    }

    @Test
    void theV3RegistryStepsOverBadFilesAndMisfiledOnesAndDuplicates() throws IOException
    {
        final File rings = new File(tempDir, "gate");
        final File dhds = new File(tempDir, "dhd");
        write(rings, "A-bad.shape", with(ring(), "[S][P][S]", "[S][S:A][S]"));
        write(rings, "B-good.shape", ring());
        write(rings, "C-dhd-in-the-ring-folder.shape", dhd());
        write(rings, "D-duplicate.shape", ring());
        write(dhds, "A-ring-in-the-dhd-folder.shape", ring());
        write(dhds, "B-legacy.shape", shipped("Standard.shape"));
        write(dhds, "C-good.shape", dhd());
        write(dhds, "notes.txt", "not a shape");

        V3ShapeRegistry.load(rings, dhds);

        assertEquals(java.util.Set.of("TestRing"), V3ShapeRegistry.getRings().keySet());
        assertEquals(java.util.Set.of("TestSign"), V3ShapeRegistry.getDhds().keySet());
    }

    @Test
    void aMissingDhdFolderHoldsNoTypesAndIsNotCreated()
    {
        final File dhds = new File(tempDir, "dhd");

        V3ShapeRegistry.load(new File(tempDir, "gate"), dhds);

        assertTrue(V3ShapeRegistry.getDhds().isEmpty());
        assertTrue(V3ShapeRegistry.getRings().isEmpty());
        assertFalse(dhds.exists(), "piece 1 creates no folder");
    }

    @Test
    void loadingAgainReplacesWhatWasLoaded() throws IOException
    {
        final File dhds = new File(tempDir, "dhd");
        write(dhds, "Sign.shape", dhd());
        V3ShapeRegistry.load(new File(tempDir, "gate"), dhds);
        assertEquals(1, V3ShapeRegistry.getDhds().size());

        assertTrue(new File(dhds, "Sign.shape").delete());
        V3ShapeRegistry.load(new File(tempDir, "gate"), dhds);

        assertTrue(V3ShapeRegistry.getDhds().isEmpty());
    }

    // ---- review fixes ---------------------------------------------------------------------

    @Test
    void aRingIsRegisteredUnderTheNameItSaysItHas() throws IOException
    {
        final File rings = new File(tempDir, "gate");
        // The legacy reader keeps a trailing space and does not read "Name = X" at all.
        write(rings, "A.shape", "Name=First ", "Version=3", "GateShape=", "Layer#1=", "[S:EP]");
        write(rings, "B.shape", "Name=Spaced   ", "Version=3", "GateShape=", "Layer#1=", "[S:EP]");

        V3ShapeRegistry.load(rings, new File(tempDir, "dhd"));

        assertEquals(java.util.Set.of("First", "Spaced"), V3ShapeRegistry.getRings().keySet());
        for (final Map.Entry<String, RingShape> e : V3ShapeRegistry.getRings().entrySet())
        {
            assertEquals(e.getKey(), e.getValue().getShapeName());
        }
    }

    @Test
    void whatPassesTheRulesIsWhatTheReadersSee()
    {
        // A blank line, a setting or a comment inside a layer ended it for the readers but not the rules.
        final String[] blank = {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[I]", "", "[S:A]"};
        assertTrue(mentions(ShapeV3Rules.problems(blank), "line 7", "outside a layer"), ShapeV3Rules.problems(blank).toString());
        assertThrows(IllegalArgumentException.class, () -> new DhdShape(blank));

        final String[] setting = {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[I]", "RANGE=4", "[S:A]"};
        assertFalse(ShapeV3Rules.problems(setting).isEmpty());

        final String[] indented = {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[I]", "  [S:A]"};
        assertTrue(mentions(ShapeV3Rules.problems(indented), "first column"));

        final String[] comment = {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[I]", "# hi", "[S:A]"};
        assertTrue(mentions(ShapeV3Rules.problems(comment), "comment inside Layer#1"));

        final String[] gap = {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "", "[S:A]"};
        assertFalse(ShapeV3Rules.problems(gap).isEmpty(), "a blank line straight after the header leaves the layer empty");
        assertThrows(IllegalArgumentException.class, () -> new DhdShape(gap));

        final String[] ringBlank = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S]", "", "[S:EP]"};
        assertFalse(ShapeV3Rules.problems(ringBlank).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new RingShape(ringBlank));
    }

    @Test
    void aRingNeedsItsGateShapeLineAheadOfTheLayers()
    {
        final String[] none = {"Name=R", "Version=3", "Layer#1=", "[S:EP]"};
        assertTrue(mentions(ShapeV3Rules.problems(none), "no GateShape="));
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new RingShape(none));
        assertTrue(e.getMessage().contains("GateShape="), e.getMessage());
        assertFalse(e.getMessage().contains("Index"), e.getMessage());

        final String[] late = {"Name=R", "Version=3", "Layer#1=", "[S:EP]", "", "GateShape="};
        assertTrue(mentions(ShapeV3Rules.problems(late), "after the first layer"));

        assertTrue(mentions(ShapeV3Rules.problems(new String[] {"Name=R", "Version=3", "GateShape = ", "Layer#1=", "[S:EP]"}),
            "no GateShape="), "the legacy reader needs the exact line");
        assertFalse(mentions(ShapeV3Rules.problems(new String[] {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"}), "GateShape"),
            "a DHD type needs none");
    }

    @Test
    void layerNumbersAreBoundedAndUnique()
    {
        for (final String bad : new String[] {"Layer#0=", "Layer#33=", "Layer#99999999999="})
        {
            final List<String> d = ShapeV3Rules.problems(new String[] {"Name=T", "Version=3", "Type=DHD", bad, "[S:A]"});
            assertTrue(mentions(d, "out of range", "1 to 32"), bad + d);
            final List<String> r = ShapeV3Rules.problems(new String[] {"Name=R", "Version=3", "GateShape=", bad, "[S:EP]"});
            assertTrue(mentions(r, "out of range"), bad + r);
        }
        final String[] twice = {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[S]", "", "Layer#1=", "[S:A]"};
        assertTrue(mentions(ShapeV3Rules.problems(twice), "Layer#1= appears more than once"));
        assertThrows(IllegalArgumentException.class, () -> new DhdShape(twice));
        final List<String> only32 = ShapeV3Rules.problems(new String[] {"Name=T", "Version=3", "Type=DHD", "Layer#32=", "[S:A]"});
        assertFalse(mentions(only32, "out of range"), "32 is in range");
        assertTrue(mentions(only32, "Layer#1 is missing"), only32.toString());
    }

    @Test
    void headerKeysAreCaseSensitiveAsInVersionTwoAndAWrongCaseIsSaidOutright()
    {
        final String[] lines = {"Name=T", "Version=3", "type=DHD", "Layer#1=", "[S:A]"};
        assertTrue(mentions(ShapeV3Rules.problems(lines), "\"type=\"", "case-sensitive", "Type="), ShapeV3Rules.problems(lines).toString());
        assertTrue(mentions(ShapeV3Rules.problems(with(dhd(), "RANGE=8", "range=8")), "case-sensitive", "RANGE="));
        assertTrue(mentions(ShapeV3Rules.problems(with(ring(), "Name=TestRing", "name=TestRing")), "case-sensitive", "Name="));
    }

    @Test
    void loadingSwapsInNewMapsAndLeavesOneAlreadyHandedOutAlone() throws IOException
    {
        final File dhds = new File(tempDir, "dhd");
        write(dhds, "Sign.shape", dhd());
        V3ShapeRegistry.load(new File(tempDir, "gate"), dhds);
        final Map<String, DhdShape> before = V3ShapeRegistry.getDhds();
        assertEquals(1, before.size());

        assertTrue(new File(dhds, "Sign.shape").delete());
        V3ShapeRegistry.load(new File(tempDir, "gate"), dhds);

        assertEquals(1, before.size(), "a map a reader holds is never half-refilled");
        assertTrue(V3ShapeRegistry.getDhds().isEmpty());
    }

    // ---- second review ----------------------------------------------------------------------

    @Test
    void theLineAfterALayersLastRowMustBeBlankBecauseTheReaderSkipsIt()
    {
        final String[] adjacent = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "Layer#2=", "[I:DHD]"};
        assertTrue(mentions(ShapeV3Rules.problems(adjacent), "line 6", "must be blank"), ShapeV3Rules.problems(adjacent).toString());
        assertThrows(IllegalArgumentException.class, () -> new RingShape(adjacent));

        final String[] setting = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "WOOSH_TICKS=3"};
        assertTrue(mentions(ShapeV3Rules.problems(setting), "must be blank"));

        final String[] spaced = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "", "Layer#2=", "[I:DHD]"};
        assertEquals(List.of(), ShapeV3Rules.problems(spaced));
        assertTrue(new RingShape(spaced).hasDhdSpot(), "with the blank line layer 2 is read");
    }

    @Test
    void anIndentedLayerHeaderIsRefusedNotHalfObeyed()
    {
        final String[] huge = {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[S:A]", "", " Layer#2000000000="};
        assertTrue(mentions(ShapeV3Rules.problems(huge), "first column"));
        assertThrows(IllegalArgumentException.class, () -> new DhdShape(huge));

        final String[] replaced = {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[S:A]", "", " Layer#1="};
        assertFalse(ShapeV3Rules.problems(replaced).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new DhdShape(replaced));
    }

    @Test
    void aMarkerIsReadExactlyAsTheLayerParserReadsIt()
    {
        for (final String cell : new String[] {"[S: A]", "[S:A#1]", "[S:A ]", "[S:Z]"})
        {
            final List<String> p = ShapeV3Rules.problems(
                new String[] {"Name=T", "Version=3", "Type=DHD", "Layer#1=", cell});
            assertTrue(mentions(p, "unknown marker"), cell + " " + p);
        }
        final List<String> spot = ShapeV3Rules.problems(with(ring(), "[I][I:DHD][I]", "[I][I:DHD#2][I]"));
        assertTrue(mentions(spot, "unknown marker", "DHD#2"), spot.toString());
        assertEquals(List.of(), ShapeV3Rules.problems(with(ring(), "[S][P][S]", "[S][p][S:l#3]")), "case and wave numbers are fine");
    }

    @Test
    void aSecondGateShapeOrNameLineIsARuleMessageNotAnIndexError()
    {
        final String[] gate = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "", "GateShape="};
        assertTrue(mentions(ShapeV3Rules.problems(gate), "more than one GateShape="));

        final String[] name = {"Name=R", "Name=", "Version=3", "GateShape=", "Layer#1=", "[S:EP]"};
        assertTrue(mentions(ShapeV3Rules.problems(name), "more than one Name="));
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new RingShape(name));
        assertFalse(e.getMessage().contains("Index"), e.getMessage());

        final String[] sneaky = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "", "X_Name="};
        assertTrue(mentions(ShapeV3Rules.problems(sneaky), "contains Name="));
    }

    // ---- third review -------------------------------------------------------------------------

    @Test
    void anEmptyCellIsARuleProblemNotAWiderGrid()
    {
        final String[] lines = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP][]"};
        assertTrue(mentions(ShapeV3Rules.problems(lines), "not a row of cells"), ShapeV3Rules.problems(lines).toString());
        assertThrows(IllegalArgumentException.class, () -> new RingShape(lines));
        for (final String row : new String[] {"[S][[S]", "[S] ", "[S]x", "[S:EP] [S]", "[S:EP]]"})
        {
            assertFalse(ShapeV3Rules.problems(new String[] {"Name=R", "Version=3", "GateShape=", "Layer#1=", row}).isEmpty(), row);
        }
    }

    @Test
    void aNameLineThatGivesNoNameIsARuleProblemNotAnIndexError()
    {
        for (final String name : new String[] {"Name==", "Name=="})
        {
            final String[] lines = {name, "Version=3", "GateShape=", "Layer#1=", "[S:EP]"};
            assertTrue(mentions(ShapeV3Rules.problems(lines), "gives no name"), ShapeV3Rules.problems(lines).toString());
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new RingShape(lines));
            assertFalse(e.getMessage().contains("Index"), e.getMessage());
        }
    }

    @Test
    void aLayerHeaderWithATrailingSpaceIsRefusedByTheRulesNotJustTheReader()
    {
        final String[] dhd = {"Name=T", "Version=3", "Type=DHD", "Layer#1= ", "[S:A]"};
        assertTrue(mentions(ShapeV3Rules.problems(dhd), "not a layer header"), ShapeV3Rules.problems(dhd).toString());
        final String[] ring = {"Name=R", "Version=3", "GateShape=", "Layer#1= ", "[S:EP]"};
        assertFalse(ShapeV3Rules.problems(ring).isEmpty());
    }

    @Test
    void numericSettingsMustBeNumbersInRangeAndGivenOnce()
    {
        for (final String bad : new String[] {"WOOSH_TICKS=x", "LIGHT_TICKS=99999999999", "LIGHT_TICKS=-1", "WOOSH_TICKS=1.5",
            "LIGHT_TICKS=100001"})
        {
            final String[] lines = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "", bad};
            assertTrue(mentions(ShapeV3Rules.problems(lines), bad.split("=")[0] + "= must be"), bad + ShapeV3Rules.problems(lines));
            final RuntimeException e = assertThrows(RuntimeException.class, () -> new RingShape(lines));
            assertTrue(e instanceof IllegalArgumentException && !(e instanceof NumberFormatException), bad + " gave " + e);
        }
        final String[] ok = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "", "WOOSH_TICKS = 3;", "LIGHT_TICKS=100000"};
        assertEquals(List.of(), ShapeV3Rules.problems(ok));
        assertTrue(new RingShape(ok).getShapeWooshTicks() >= 0);
        final String[] twice = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "", "LIGHT_TICKS=2", "LIGHT_TICKS=3"};
        assertTrue(mentions(ShapeV3Rules.problems(twice), "more than one LIGHT_TICKS="));
    }

    @Test
    void aRepeatedRangeIsARuleProblem()
    {
        final List<String> problems = ShapeV3Rules.problems(
            new String[] {"Name=T", "Version=3", "Type=DHD", "RANGE=8", "RANGE=4", "Layer#1=", "[S:A]"});
        assertTrue(mentions(problems, "more than one RANGE="), problems.toString());
    }

    @Test
    void theLoadedShapeIsComparedCellByCellAndTheFirstDifferingCellIsNamed()
    {
        final String[] file = ring();
        final List<StargateShapeLayer> loaded = new ArrayList<>(new RingShape(file).getShapeLayers());
        assertNull(ShapeV3Rules.modelMismatch(file, loaded), "an honest load matches");

        // A layer 1 that lost its :EP, as a drifting reader might load it.
        loaded.set(1, new StargateShapeLayer(new String[] {"[S][S][S]", "[S][P][S]", "[S][S][S]"}, 3, 3));
        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ShapeV3Rules.requireModel(file, loaded));
        assertTrue(e.getMessage().contains("Layer#1 row 3, cell 2"), e.getMessage());
        assertTrue(e.getMessage().contains("[EP, S]") && e.getMessage().contains("[S]"), e.getMessage());

        final List<StargateShapeLayer> missing = new ArrayList<>(new RingShape(file).getShapeLayers());
        missing.set(2, null);
        assertTrue(ShapeV3Rules.modelMismatch(file, missing).contains("Layer#2 is in the file but was not loaded"));
        final List<StargateShapeLayer> extra = new ArrayList<>(new RingShape(file).getShapeLayers());
        extra.add(extra.get(1));
        assertTrue(ShapeV3Rules.modelMismatch(file, extra).contains("no such layer"));
    }

    @Test
    void everyKindOfCellIsCompared()
    {
        final String[] file = {"Name=R", "Version=3", "GateShape=", "Layer#1=",
            "[S:N][S:C][S:L#3][P][S:EM]", "[C:W#2][S:EP:L][P:W][I][S:C:L#2]", "", "Layer#2=",
            "[I][I][I][I:DHD][I]", "[I][I][I][I][I]", ""};
        assertEquals(List.of(), ShapeV3Rules.problems(file));
        final RingShape ring = new RingShape(file);
        assertNull(ShapeV3Rules.modelMismatch(file, ring.getShapeLayers()));

        for (final String drift : new String[] {"[S:N][S:C][S:L#3][P][S]", "[S:N][S:C][S:L#4][P][S:EM]", "[S:N][S][S:L#3][P][S:EM]"})
        {
            final List<StargateShapeLayer> layers = new ArrayList<>(ring.getShapeLayers());
            layers.set(1, new StargateShapeLayer(new String[] {drift, "[C:W#2][S:EP:L][P:W][I][S:C:L#2]"}, 2, 5));
            assertNotNull(ShapeV3Rules.modelMismatch(file, layers), drift);
        }
    }

    @Test
    void disablingTheCheckWouldLetADriftingReaderThrough()
    {
        // The seam stands between the loaded layers and the check; a ring loaded with a layer missing
        // its exit must be refused by the constructor, which only the check can do.
        final java.util.function.UnaryOperator<List<StargateShapeLayer>> before = ShapeV3Rules.loadedView;
        ShapeV3Rules.loadedView = layers ->
        {
            final List<StargateShapeLayer> copy = new ArrayList<>(layers);
            copy.set(1, new StargateShapeLayer(new String[] {"[S][S][S]", "[S][P][S]", "[S][S][S]"}, 3, 3));
            return copy;
        };
        try
        {
            final String[] aRing = ring();
            final String[] plain = {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"};
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new RingShape(aRing));
            assertTrue(e.getMessage().contains("does not match its file"), e.getMessage());
            assertThrows(IllegalArgumentException.class, () -> new DhdShape(plain));
        }
        finally
        {
            ShapeV3Rules.loadedView = before;
        }
    }

    // ---- fourth review ------------------------------------------------------------------------

    @Test
    void aVeryLongRowIsARuleMessageNotAStackOverflow()
    {
        final String[] longRow = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]" + "[S]".repeat(1000)};
        assertTrue(mentions(ShapeV3Rules.problems(longRow), "at most 512 cells"), ShapeV3Rules.problems(longRow).toString());
        final String[] huge = {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S]".repeat(200_000)};
        assertFalse(ShapeV3Rules.problems(huge).isEmpty());
        assertFalse(ShapeFileValidator.validate(longRow).isValid(), "the validator reports it rather than dying");
        assertFalse(ShapeFileValidator.validate(huge).isValid());
        final List<String> many = new ArrayList<>(List.of(ring()));
        for (int n = 0; n < ShapeV3Rules.MAX_LINES; n++)
        {
            many.add("# filler");
        }
        final String[] tooLong = many.toArray(new String[0]);
        assertTrue(mentions(ShapeV3Rules.problems(tooLong), "lines; at most"));
        assertFalse(ShapeFileValidator.validate(tooLong).isValid());
    }

    @Test
    void everySettingIsKnownExactAndOnceWithAValueTheLoaderWouldTakeAsWritten()
    {
        for (final String bad : new String[] {"STARGATE_MATERAL=OBSIDIAN", "OLD_PORTAL_MATERIAL=WATER", "XLIGHT_TICKS=7",
            "STARGATE_MATERIAL=minecraft:stone", "STARGATE_MATERIAL=nonsense", "CHEVRON_MATERIAL=", "SOUND_SCALE=big",
            "SOUND_SCALE=Infinity", "SOUND_SCALE=NaN", "SOUND_SCALE=0", "SOUND_SCALE=100000", "USE_COST=-1", "USE_COST=x",
            "REDSTONE_ACTIVATED=maybe", "MATERIAL_GROUPS=", "LIGHT_TICKS=2=3", "just some words"})
        {
            assertFalse(ShapeV3Rules.problems(ring(bad)).isEmpty(), bad);
        }
        for (final String twice : new String[] {"PORTAL_MATERIAL=WATER", "STARGATE_MATERIAL=OBSIDIAN", "Type=Ring", "Version=3",
            "SOUND_SCALE=2", "USE_COST=1", "REDSTONE_ACTIVATED=TRUE", "MATERIAL_GROUPS=a", "CHEVRON_MATERIAL=REDSTONE_LAMP"})
        {
            assertTrue(mentions(ShapeV3Rules.problems(ring(twice, twice)), "more than one"), twice + ShapeV3Rules.problems(ring(twice, twice)));
        }
        assertTrue(mentions(ShapeV3Rules.problems(dhd("LIGHT_TICKS=2")), "unknown setting"), "ring settings mean nothing in a DHD type");
    }

    @Test
    void everyHeaderValueOfALoadedRingIsComparedWithItsFile()
    {
        final String[] file = ring("STARGATE_MATERIAL=OBSIDIAN", "PORTAL_MATERIAL = water;", "IRIS_MATERIAL=GLASS", "ACTIVE_MATERIAL=GLOWSTONE",
            "SIGN_MATERIAL=OAK_SIGN", "CHEVRON_MATERIAL=REDSTONE_LAMP", "SOUND_SCALE=1.5", "USE_COST=2.5", "MATERIAL_GROUPS=standard, Atlantis",
            "LIGHT_TICKS=4", "WOOSH_TICKS=3");
        assertEquals(List.of(), ShapeV3Rules.problems(file));
        final RingShape ring = new RingShape(file);
        assertNull(ShapeV3Rules.settingsMismatch(file, ring));

        final String[] other = ring("LIGHT_TICKS=5");
        for (final String change : new String[] {"LIGHT_TICKS=5", "WOOSH_TICKS=9", "SOUND_SCALE=2", "USE_COST=9", "STARGATE_MATERIAL=STONE",
            "MATERIAL_GROUPS=other", "CHEVRON_MATERIAL=GLOWSTONE", "IRIS_MATERIAL=STONE"})
        {
            final String key = change.split("=")[0];
            final String[] drifted = java.util.Arrays.stream(file).map(l -> l.startsWith(key + "=") ? change : l).toArray(String[]::new);
            assertNotNull(ShapeV3Rules.settingsMismatch(drifted, ring), change);
        }
        assertNotNull(ShapeV3Rules.settingsMismatch(other, ring), "a reader that kept settings the file does not give");
        assertNotNull(ShapeV3Rules.settingsMismatch(ring(), ring), "and one that lost them");
    }

    @Test
    void whatTheValidatorReportsAlsoStopsTheLoad() throws IOException
    {
        final String[] gap = {"Name=Gap", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "", "Layer#3=", "[I]", ""};
        assertFalse(ShapeV3Rules.problems(gap).isEmpty(), "a hole between layers is a rule problem");
        assertThrows(IllegalArgumentException.class, () -> new RingShape(gap));
        final String[] waves = {"Name=Waves", "Version=3", "GateShape=", "Layer#1=", "[S:EP:L#1][S:L#3]", ""};
        assertFalse(ShapeV3Rules.problems(waves).isEmpty(), "light waves with a hole");
        assertThrows(IllegalArgumentException.class, () -> new RingShape(waves));

        final File rings = new File(tempDir, "gate");
        write(rings, "Gap.shape", gap);
        write(rings, "Waves.shape", waves);
        write(rings, "Ok.shape", ring());
        V3ShapeRegistry.load(rings, new File(tempDir, "dhd"));
        assertEquals(java.util.Set.of("TestRing"), V3ShapeRegistry.getRings().keySet(), "only what the validator passes loads");
        assertTrue(ShapeFileValidator.validate(ring()).isValid());
        assertFalse(ShapeFileValidator.validate(gap).isValid());
    }

    @Test
    void aByteOrderMarkDoesNotHideAVersionThreeFileAndIsARuleProblem()
    {
        final String[] bom = {"﻿Version=3", "Name=R", "GateShape=", "Layer#1=", "[S:EP]"};
        assertEquals(ShapeKind.RING, ShapeHeader.read(bom).kind(), "it is read as version 3, not slipped past as legacy");
        assertEquals("R", ShapeHeader.read(bom).name());
        assertTrue(mentions(ShapeV3Rules.problems(bom), "byte order mark"));
        final String[] first = ring();
        first[0] = "﻿" + first[0];
        assertTrue(mentions(ShapeV3Rules.problems(first), "byte order mark"));
        assertEquals(ShapeKind.LEGACY, ShapeHeader.read(new String[] {"﻿Version=2", "Name=A"}).kind(), "a version 2 file reads as before");
        assertEquals(ShapeKind.LEGACY, ShapeHeader.read(new String[] {"﻿Name=A"}).kind());
    }

    // ---- fifth review -------------------------------------------------------------------------

    @Test
    void aKeyInTheWrongCaseIsRefusedWithTheRightSpellingNotDropped()
    {
        for (final String bad : new String[] {"light_ticks=7", "Sound_Scale = 3;", "Light_Ticks=2", "stargate_material=OBSIDIAN"})
        {
            final List<String> problems = ShapeV3Rules.problems(ring(bad));
            assertTrue(mentions(problems, "case-sensitive", "write " + bad.split("[ =]")[0].toUpperCase(java.util.Locale.ROOT) + "="),
                bad + " " + problems);
        }
        assertTrue(mentions(ShapeV3Rules.problems(dhd("range=4")), "write RANGE="));
        assertTrue(mentions(ShapeV3Rules.problems(ring("name=X")), "write Name="));
    }

    @Test
    void aHugeLineOrFileIsRefusedBeforeAnythingIsParsed() throws IOException
    {
        final String spaces = " ".repeat(80_000);
        final String[] file = {"Name=R", "Version=3", "GateShape=", spaces, "Layer#1=", "[S:EP]"};
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () ->
        {
            assertEquals(ShapeKind.RING, ShapeHeader.read(file).kind());
            assertTrue(mentions(ShapeV3Rules.problems(file), "characters; at most"));
            assertFalse(ShapeFileValidator.validate(file).isValid());
        });

        final File rings = new File(tempDir, "gate");
        assertTrue(rings.mkdirs() || rings.isDirectory());
        Files.write(new File(rings, "Big.shape").toPath(), (String.join("\n", ring()) + "\n" + "# x\n".repeat(600_000))
            .getBytes(StandardCharsets.UTF_8));
        write(rings, "Ok.shape", ring());
        V3ShapeRegistry.load(rings, new File(tempDir, "dhd"));
        assertEquals(java.util.Set.of("TestRing"), V3ShapeRegistry.getRings().keySet(), "the oversized file is skipped, the rest load");
    }

    @Test
    void valuesTheLoaderWouldQuietlyChangeAreRefused()
    {
        for (final String bad : new String[] {"MATERIAL_GROUPS=,", "MATERIAL_GROUPS= , ", "USE_COST=" + "9".repeat(400), "USE_COST=2000000000",
            "STARGATE_MATERIAL=LEGACY_STONE", "STARGATE_MATERIAL=minecraft:stone", "PORTAL_MATERIAL=NOT_A_MATERIAL"})
        {
            assertFalse(ShapeV3Rules.problems(ring(bad)).isEmpty(), bad);
        }
        assertEquals(List.of(), ShapeV3Rules.problems(ring("USE_COST=2.5", "STARGATE_MATERIAL=OBSIDIAN", "PORTAL_MATERIAL=WATER")));
    }

    @Test
    void aDhdTypeHasNoChevronCells()
    {
        final List<String> problems = ShapeV3Rules.problems(
            new String[] {"Name=T", "Version=3", "Type=DHD", "Layer#1=", "[S:A][C]"});
        assertTrue(mentions(problems, ":C", "ring marker"), problems.toString());
    }

    @Test
    void aVersionThreeRingNamedLikeAVersionTwoShapeIsNotLoaded() throws IOException
    {
        final StargateShape legacy = new Stargate3DShape(new String[] {"Name=TestRing", "Version=2", "GateShape=", "", "Layer#1=",
            "[S][S][S]", "[S:EP][P][S]", "[S][S][S]", ""});
        StargateShapeRegistry.getStargateShapes().put("TestRing", legacy);
        final File rings = new File(tempDir, "gate");
        write(rings, "Ring.shape", ring());

        V3ShapeRegistry.load(rings, new File(tempDir, "dhd"));

        assertTrue(V3ShapeRegistry.getRings().isEmpty(), "a gate stores only a name, so two shapes may not share one");
    }

    @Test
    void aVersionLineThatTheLegacyFactoryWouldNotMatchIsNotTheVersion()
    {
        assertEquals(ShapeKind.LEGACY, ShapeHeader.read(new String[] {" Version = 3", "Version=2", "Name=A"}).kind(),
            "a version 2 file keeps its kind however an earlier line is spelt");
        assertEquals(ShapeKind.LEGACY, ShapeHeader.read(new String[] {"\tVersion=3", "Name=A"}).kind());
        assertEquals(ShapeKind.RING, ShapeHeader.read(new String[] {"Version=3", "Version=2", "Name=A"}).kind(), "the first one decides");
    }

    @Test
    void rulesAndReadersAgreeOnManyMutatedFiles()
    {
        // Whatever is done to a clean file, either the rules name a problem and the model refuses it,
        // or the model loads AND equals the model the rules read, cell by cell.
        final String[] pool = {"STARGATE_MATERIAL=OBSIDIAN", "STARGATE_MATERIAL=minecraft:stone", "STARGATE_MATERAL=OBSIDIAN",
            "PORTAL_MATERIAL=WATER", "PORTAL_MATERIAL=WATER", "OLD_PORTAL_MATERIAL=X", "XLIGHT_TICKS=7", "SOUND_SCALE=big",
            "SOUND_SCALE=Infinity", "SOUND_SCALE=1.5", "USE_COST=2.5", "REDSTONE_ACTIVATED=maybe", "MATERIAL_GROUPS=a,b",
            "Name=\u00dcn\u00efcode", "\u00e9 not a setting", "[S]".repeat(600), "[S:L#12:W#3]", "[I:w]", "[S:EM:N]", "[P:l#2]",
            "IRIS_MATERIAL=GLASS", "CHEVRON_MATERIAL=REDSTONE_LAMP", "\uFEFFVersion=3", "Layer#3=", "Layer#2=", "Layer#2=",
            "Layer#2=", "GateShape=", "Name=X", "Name==", "Name = Y", "[S: A]", "[I:DHD]", " Layer#1=", "Layer#1= ",
            "# c", "RANGE=3", "RANGE=3", "", "", "[S:A]", "[S:EP]", "[S:EP][]", "[]", "Layer#9=", "WOOSH_TICKS=2", "WOOSH_TICKS=x",
            "LIGHT_TICKS=99999999999", "LIGHT_TICKS=3", "LIGHT_TICKS=3", "SOUND_SCALE=2", "USE_COST=x", "Version=3", "Type=DHD",
            "Type=Ring", "type=DHD", "[S][S][S][S][S]", "[S][P][P][P][S", "[[S]]"};
        final java.util.Random random = new java.util.Random(46);
        int passed = 0;
        final int runs = 3000;
        for (int n = 0; n < runs; n++)
        {
            final boolean ring = n % 2 == 0;
            final List<String> lines = new ArrayList<>(List.of(ring ? ring() : dhd()));
            for (int m = random.nextInt(10) < 6 ? 1 : 2; m > 0; m--)
            {
                mutate(lines, random, pool);
            }
            final String[] file = lines.toArray(new String[0]);
            final List<String> problems = ShapeV3Rules.problems(file);
            RuntimeException thrown = null;
            Object shape = null;
            boolean kindMatches;
            try
            {
                kindMatches = ShapeHeader.read(file).kind() == (ring ? ShapeKind.RING : ShapeKind.DHD);
            }
            catch (final IllegalArgumentException badType)
            {
                assertFalse(problems.isEmpty(), "a header the reader refuses must be a rule problem: " + lines);
                continue;
            }
            if (kindMatches)
            {
                try
                {
                    shape = ring ? new RingShape(file) : new DhdShape(file);
                }
                catch (final RuntimeException e)
                {
                    thrown = e;
                }
            }
            if (!kindMatches)
            {
                continue;
            }
            if (problems.isEmpty())
            {
                passed++;
                assertEquals(null, thrown, "the rules passed but the model threw " + thrown + " for " + lines);
                final List<StargateShapeLayer> layers = ring ? ((RingShape) shape).getShapeLayers() : ((DhdShape) shape).getLayersForCheck();
                assertNull(ShapeV3Rules.modelMismatch(file, layers), "loaded model differs from the rules' for " + lines);
                if (ring)
                {
                    assertNull(ShapeV3Rules.settingsMismatch(file, (RingShape) shape), "header values differ for " + lines);
                }
            }
            else
            {
                assertTrue(thrown instanceof IllegalArgumentException, "the rules refused but the model gave " + thrown + " for " + lines);
            }
        }
        assertTrue(passed >= runs / 4, "only " + passed + " of " + runs + " mutated files passed the rules, so the property is barely tested");
    }

    private static void mutate(final List<String> lines, final java.util.Random random, final String[] pool)
    {
        final int at = lines.isEmpty() ? 0 : random.nextInt(lines.size());
        switch (random.nextInt(11))
        {
            case 0 -> { if (!lines.isEmpty()) { lines.remove(at); } }
            case 1 -> { if (!lines.isEmpty()) { lines.add(at, lines.get(at)); } }
            case 2 -> { if (!lines.isEmpty()) { lines.set(at, " " + lines.get(at)); } }
            case 3 -> lines.add(at, "");
            case 4 -> lines.add(at, pool[random.nextInt(pool.length)]);
            case 5 -> { if (lines.size() > 1) { java.util.Collections.swap(lines, at, random.nextInt(lines.size())); } }
            case 6 -> { if (!lines.isEmpty()) { lines.set(at, lines.get(at) + " "); } }
            case 7 -> { if (!lines.isEmpty()) { lines.set(at, lines.get(at).replaceFirst("=", "==")); } }
            case 8 -> { if (!lines.isEmpty()) { lines.set(at, lines.get(at).replaceFirst("\\]\\[", "][][")); } }
            case 9 -> { if (!lines.isEmpty()) { lines.set(at, lines.get(at).replaceFirst("\\[S", "[S:C")); } }
            default -> { if (!lines.isEmpty()) { lines.set(at, lines.get(at).replaceFirst(":", ": ")); } }
        }
    }

    @Test
    void oneSnapshotHoldsBothMapsSoTheyCannotComeFromDifferentLoads() throws IOException
    {
        final File dhds = new File(tempDir, "dhd");
        final File rings = new File(tempDir, "gate");
        write(dhds, "Sign.shape", dhd());
        write(rings, "Ring.shape", ring());
        V3ShapeRegistry.load(rings, dhds);
        final V3ShapeRegistry.Snapshot before = V3ShapeRegistry.snapshot();
        assertEquals(1, before.rings().size());
        assertEquals(1, before.dhds().size());

        assertTrue(new File(dhds, "Sign.shape").delete());
        V3ShapeRegistry.load(rings, dhds);

        assertEquals(1, before.dhds().size(), "a snapshot handed out is never changed");
        assertTrue(V3ShapeRegistry.snapshot().dhds().isEmpty());
        assertEquals(1, V3ShapeRegistry.snapshot().rings().size());
    }

    /** A marker is its layer and the content of its position, not the identity of the array (Sonar java:S6218). */
    @Test
    void twoMarkersOfTheSamePlaceAreEqual()
    {
        final DhdShape a = new DhdShape(dhd());
        final DhdShape b = new DhdShape(dhd());
        assertEquals(a.getActivation(), b.getActivation());
        assertEquals(a.getActivation().hashCode(), b.getActivation().hashCode());
        assertTrue(a.getActivation().toString().contains("position=[0, 1, 1]"), a.getActivation().toString());
        assertNotEquals(a.getActivation(), a.getDialSign().orElseThrow());
    }
}
