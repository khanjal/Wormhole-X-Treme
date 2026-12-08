package com.wormhole_xtreme.wormhole.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.config.ConfigManager;
import com.wormhole_xtreme.wormhole.config.ConfigTestSupport;
import com.wormhole_xtreme.wormhole.model.DhdShape;
import com.wormhole_xtreme.wormhole.model.MaterialGroup;
import com.wormhole_xtreme.wormhole.model.MaterialGroupRegistry;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.model.preview.GatePreviews;

/**
 * {@code /wormhole gate build} once version 3 rings are loaded (plan #46, piece 5b): a ring and a DHD type,
 * the old paired names, the DHD options, and the permission on the DHD type. With no ring loaded it is
 * what it was in 1.x.
 */
class RingBuildCommandTest
{
    private static final String[] RING = {
        "Name=Ring5", "Version=3", "GateShape=", "",
        "Layer#1=",
        "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", "",
        "Layer#2=",
        "[I][I][I][I][I]", "[I][I:W#1][I:W#1][I:W#1][I]", "[I][I:W#1][I:W#1][I:W#1][I]", "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I][I][I][I]", ""};

    private static final String[] PLAIN = {"Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"};

    private static final String[] SIGN = {"Name=Sign", "Version=3", "Type=DHD", "Layer#1=", "[S:D]", "[S:A]"};

    @TempDir
    File tempDir;

    private final Wormhole command = new Wormhole();
    private Player player;
    private Stargate3DShape legacy;

    @BeforeEach
    void setUp() throws Exception
    {
        final WormholeXTreme plugin = mock(WormholeXTreme.class);
        when(plugin.getDataFolder()).thenReturn(tempDir);
        PluginTestSupport.install(plugin);
        V3ShapeRegistry.clear();
        legacy = new Stargate3DShape(Files.readAllLines(Paths.get("src/test/resources/shapes/legacy/Standard.shape"))
            .toArray(new String[0]));
        final Map<String, Object> groups = new LinkedHashMap<>();
        groups.put("Standard", Map.of("structure", "OBSIDIAN", "chevron", "REDSTONE_LAMP"));
        groups.put("Atlantis", Map.of("structure", "LAPIS_BLOCK"));
        MaterialGroupRegistry.load(groups);
        player = mock(Player.class);
        when(player.getName()).thenReturn("builder");
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.hasPermission(anyString())).thenReturn(false);
        when(player.hasPermission("wormhole.build.preview")).thenReturn(true);
        ConfigTestSupport.set(ConfigManager.ConfigKeys.CLICKABLE_CHAT, false);
    }

    @AfterEach
    void tearDown() throws Exception
    {
        StargateManager.forgetPlayer(player);
        StargateShapeRegistry.getStargateShapes().remove("Standard");
        V3ShapeRegistry.clear();
        MaterialGroupRegistry.load(null);
        ConfigTestSupport.clear();
        PluginTestSupport.remove();
    }

    /** Loads the ring (also as {@code Standard}, for the old names) and both DHD types, as a server on 2.0 has them. */
    private void loadRings() throws Exception
    {
        final File rings = new File(tempDir, "ring");
        final File dhds = new File(tempDir, "dhd");
        assertTrue(rings.mkdirs() && dhds.mkdirs());
        Files.write(new File(rings, "Ring5.shape").toPath(), List.of(RING));
        Files.write(new File(rings, "Standard.shape").toPath(), standardCopy());
        Files.write(new File(dhds, "Plain.shape").toPath(), List.of(PLAIN));
        Files.write(new File(dhds, "Sign.shape").toPath(), List.of(SIGN));
        V3ShapeRegistry.load(rings, dhds);
    }

    private static List<String> standardCopy()
    {
        final String[] copy = RING.clone();
        copy[0] = "Name=Standard";
        return List.of(copy);
    }

    private static String saying(final String words)
    {
        return argThat((String line) -> (line != null) && line.replaceAll("§.", "").contains(words));
    }

    private void run(final String... args)
    {
        command.onCommand(player, null, "wormhole", args);
    }

    // ---- inert while no ring is loaded ---------------------------------------------------------

    @Test
    void withNoRingLoadedAThirdWordIsTheUsageItAlwaysWas()
    {
        StargateShapeRegistry.getStargateShapes().put("Standard", legacy);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            run("gate", "build", "Standard", "atlantis", "dhd=Sign");

            previews.verifyNoInteractions();
        }
        verify(player).sendMessage(saying("/wormhole gate build <shape> [group]"));
        assertNull(StargateManager.getPlayerBuilderShape(player));
    }

    @Test
    void withNoRingLoadedFourWordsEndingInADhdOptionAreTheCoordinateAttemptTheyAlwaysWere()
    {
        when(player.hasPermission("wormhole.config")).thenReturn(true);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            run("gate", "build", "Standard", "Abydos", "world", "dhd=Sign");

            previews.verifyNoInteractions();
        }
        verify(player).sendMessage(saying("Those words are not a gate to build at coordinates"));
        verify(player, never()).sendMessage(saying("/wormhole gate build <shape> [group]"));
    }

    @Test
    void withNoRingLoadedAVersion2ShapeIsBuiltAsBefore()
    {
        StargateShapeRegistry.getStargateShapes().put("Standard", legacy);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.show(any(), any(), any())).thenReturn(GatePreviews.Shown.SHOWN);

            run("gate", "build", "Standard");

            previews.verify(() -> GatePreviews.show(eq(player), eq(legacy), any()));
        }
        assertSame(legacy, StargateManager.getPlayerBuilderShape(player));
        assertNull(StargateManager.getPlayerBuilderDhd(player));
    }

    @Test
    void aVersion2ShapeOfTheSameNameStillWinsOverARingWhenRingsAreLoaded() throws Exception
    {
        loadRings();
        StargateShapeRegistry.getStargateShapes().put("Standard", legacy);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.show(any(), any(), any())).thenReturn(GatePreviews.Shown.SHOWN);

            run("gate", "build", "Standard");

            previews.verify(() -> GatePreviews.show(eq(player), eq(legacy), any()));
            previews.verify(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt()), never());
        }
        assertSame(legacy, StargateManager.getPlayerBuilderShape(player));
    }

    @Test
    void aDhdOptionOnAVersion2ShapeIsRefusedWithTheReason() throws Exception
    {
        loadRings();
        StargateShapeRegistry.getStargateShapes().put("Standard", legacy);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            run("gate", "build", "Standard", "dhd=Sign");

            previews.verifyNoInteractions();
        }
        verify(player).sendMessage(saying("version 2 shape with its DHD built in"));
        assertNull(StargateManager.getPlayerBuilderShape(player));
    }

    // ---- a ring and a DHD type -----------------------------------------------------------------

    @Test
    void aRingIsPreviewedWithAPlainDhdFourBlocksBehindItAndRememberedForTheNextPress() throws Exception
    {
        loadRings();
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt())).thenReturn(GatePreviews.Shown.SHOWN);

            run("gate", "build", "Ring5");

            previews.verify(() -> GatePreviews.showRing(eq(player), eq(V3ShapeRegistry.getRings().get("Ring5")),
                eq(V3ShapeRegistry.getDhds().get("Plain")), argThat((MaterialGroup g) -> "Standard".equals(g.getName())), eq(4)));
        }
        verify(player).sendMessage(saying("Previewing Ring5 in Standard"));
        assertSame(V3ShapeRegistry.getRings().get("Ring5"), StargateManager.getPlayerBuilderShape(player));
        assertEquals("Plain", StargateManager.getPlayerBuilderDhd(player));
    }

    @Test
    void theDhdTypeTheDistanceAndTheGroupFollowInAnyOrder() throws Exception
    {
        loadRings();
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt())).thenReturn(GatePreviews.Shown.SHOWN);

            run("gate", "build", "Ring5", "dhd-distance=6", "atlantis", "dhd=sign");

            previews.verify(() -> GatePreviews.showRing(eq(player), eq(V3ShapeRegistry.getRings().get("Ring5")),
                eq(V3ShapeRegistry.getDhds().get("Sign")), argThat((MaterialGroup g) -> "Atlantis".equals(g.getName())), eq(6)));
        }
        assertEquals("Sign", StargateManager.getPlayerBuilderDhd(player));
    }

    @Test
    void anOldPairedNameIsItsRingAndItsDhdType() throws Exception
    {
        loadRings();
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt())).thenReturn(GatePreviews.Shown.SHOWN);

            run("gate", "build", "standardsigndial");

            previews.verify(() -> GatePreviews.showRing(eq(player), eq(V3ShapeRegistry.getRings().get("Standard")),
                eq(V3ShapeRegistry.getDhds().get("Sign")), any(), eq(4)));
        }
        assertEquals("Sign", StargateManager.getPlayerBuilderDhd(player));
    }

    @Test
    void anOldPairedNameWithADifferentDhdTypeIsRefusedAndSaysWhatToTypeInstead() throws Exception
    {
        loadRings();
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            run("gate", "build", "StandardSignDial", "dhd=Plain");

            previews.verifyNoInteractions();
        }
        verify(player).sendMessage(saying("already means a Sign DHD"));
        verify(player).sendMessage(saying("build Standard dhd=Plain instead"));
        assertNull(StargateManager.getPlayerBuilderShape(player));
    }

    @Test
    void aSignGateIsRefusedToAPlayerWhoseSignDhdNodeIsSetFalse() throws Exception
    {
        loadRings();
        when(player.isPermissionSet("wormhole.build-dhd.sign")).thenReturn(true);
        when(player.hasPermission("wormhole.build-dhd.sign")).thenReturn(false);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            run("gate", "build", "Ring5", "dhd=Sign");
            run("gate", "build", "StandardSignDial");

            previews.verifyNoInteractions();
        }
        verify(player, times(2)).sendMessage(saying("You lack the permissions"));
        assertNull(StargateManager.getPlayerBuilderShape(player), "nothing is remembered for the next press");
    }

    @Test
    void thePlainDhdIsStillBuildableWhenTheSignNodeIsWithheld() throws Exception
    {
        loadRings();
        when(player.isPermissionSet("wormhole.build-dhd.sign")).thenReturn(true);
        when(player.hasPermission("wormhole.build-dhd.sign")).thenReturn(false);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt())).thenReturn(GatePreviews.Shown.SHOWN);

            run("gate", "build", "Ring5");

            previews.verify(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt()));
        }
    }

    @Test
    void anUnknownDhdTypeAndABadDistanceAndAnUnknownShapeAreEachRefusedInWords() throws Exception
    {
        loadRings();
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            run("gate", "build", "Ring5", "dhd=Nope");
            run("gate", "build", "Ring5", "dhd-distance=0");
            run("gate", "build", "Ring5", "dhd-distance=far");
            run("gate", "build", "Nothing");

            previews.verifyNoInteractions();
        }
        verify(player).sendMessage(saying("no DHD type called Nope is loaded"));
        verify(player).sendMessage(saying("dhd-distance is a whole number of blocks, at least 1; not 0"));
        verify(player).sendMessage(saying("not far"));
        verify(player).sendMessage(saying("No shape called Nothing"));
        assertNull(StargateManager.getPlayerBuilderShape(player));
    }

    @Test
    void aSecondGroupIsTheUsageWithTheOptions() throws Exception
    {
        loadRings();
        run("gate", "build", "Ring5", "atlantis", "standard");

        verify(player).sendMessage(saying("/wormhole gate build <shape> [group] [dhd=<type>] [dhd-distance=<blocks>]"));
    }

    @Test
    void aDhdThatCannotStandThereIsToldItHasNoRoom() throws Exception
    {
        loadRings();
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt())).thenReturn(GatePreviews.Shown.NO_DHD);

            run("gate", "build", "Ring5", "dhd-distance=99");
        }
        verify(player).sendMessage(saying("Ring5 cannot be previewed with a Plain DHD here"));
        assertNull(StargateManager.getPlayerBuilderDhd(player), "no preview stands, so no choice is remembered");
    }

    @Test
    void aRefusedRingPreviewEndsAnEarlierChoiceForAnotherRing() throws Exception
    {
        loadRings();
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt()))
                .thenReturn(GatePreviews.Shown.SHOWN, GatePreviews.Shown.OVER_LIMIT);

            run("gate", "build", "Ring5");
            assertEquals("Plain", StargateManager.getPlayerBuilderDhd(player), "the first preview stands");
            run("gate", "build", "Standard");

            assertNull(StargateManager.getPlayerBuilderDhd(player), "the refused one ends the earlier choice");
            previews.verify(() -> GatePreviews.clearAll(player));
        }
    }

    @Test
    void aPreviewOverTheLimitRemembersNoRingChoice() throws Exception
    {
        loadRings();
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt()))
                .thenReturn(GatePreviews.Shown.OVER_LIMIT);

            run("gate", "build", "Ring5");
        }
        assertNull(StargateManager.getPlayerBuilderDhd(player));
    }

    @Test
    void aRingTurnedOffIsRefusedLikeAnyShape() throws Exception
    {
        loadRings();
        assertTrue(new File(tempDir, "shapes" + File.separator + "gate").mkdirs());
        StargateShapeRegistry.setEnabled("Ring5", false);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            run("gate", "build", "Ring5");

            previews.verifyNoInteractions();
        }
        finally
        {
            StargateShapeRegistry.setEnabled("Ring5", true);
        }
        verify(player).sendMessage(saying("Ring5 is turned off on this server."));
    }

    @Test
    void aTurnedOffOldPairedNameKeepsSignGatesOffForItsRingHoweverTheyAreAskedFor() throws Exception
    {
        loadRings();
        assertTrue(new File(tempDir, "shapes" + File.separator + "gate").mkdirs());
        StargateShapeRegistry.setEnabled("StandardSignDial", false);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt())).thenReturn(GatePreviews.Shown.SHOWN);

            run("gate", "build", "StandardSignDial");
            run("gate", "build", "Standard", "dhd=Sign");
            previews.verifyNoInteractions();

            run("gate", "build", "Standard");
            previews.verify(() -> GatePreviews.showRing(eq(player), any(RingShape.class), any(DhdShape.class), any(), anyInt()));
            assertTrue(!complete("gate", "build", "StandardS").contains("StandardSignDial"), "and it is not offered");
        }
        finally
        {
            StargateShapeRegistry.setEnabled("StandardSignDial", true);
        }
        verify(player, times(2)).sendMessage(saying("StandardSignDial is turned off on this server."));
    }

    @Test
    void anOldPairedNameCanBeTurnedOffAndOnThroughGateShapes() throws Exception
    {
        loadRings();
        assertTrue(new File(tempDir, "shapes" + File.separator + "gate").mkdirs());
        when(player.hasPermission("wormhole.config")).thenReturn(true);
        try
        {
            run("gate", "shapes", "disable", "standardsigndial");
            assertTrue(!StargateShapeRegistry.isEnabled("StandardSignDial"), "the old name is a switch of its own");
            assertTrue(!StargateShapeRegistry.isEnabled("Standard", "Sign"));
            assertTrue(StargateShapeRegistry.isEnabled("Standard", "Plain"));
            assertTrue(!complete("gate", "build", "StandardS").contains("StandardSignDial"));

            run("gate", "shapes", "enable", "StandardSignDial");
            assertTrue(StargateShapeRegistry.isEnabled("Standard", "Sign"));
        }
        finally
        {
            StargateShapeRegistry.setEnabled("StandardSignDial", true);
        }
    }

    @Test
    void aBuilderWithoutThePreviewNodeIsToldToPressTheButtonAndTheChoiceIsRemembered() throws Exception
    {
        loadRings();
        when(player.hasPermission("wormhole.build.preview")).thenReturn(false);
        when(player.hasPermission("wormhole.config")).thenReturn(true);
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            run("gate", "build", "Ring5", "dhd=Sign");

            previews.verifyNoInteractions();
        }
        verify(player).sendMessage(saying("Building Ring5 with a Sign DHD. Press the button on its DHD when it is done."));
        assertEquals("Sign", StargateManager.getPlayerBuilderDhd(player));
    }

    @Test
    void fourWordsEndingInADhdOptionAreThePlayerFormNotACoordinateAttempt() throws Exception
    {
        loadRings();
        try (MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            previews.when(() -> GatePreviews.showRing(any(), any(), any(), any(), anyInt())).thenReturn(GatePreviews.Shown.SHOWN);
            when(player.hasPermission("wormhole.config")).thenReturn(true);

            run("gate", "build", "Ring5", "atlantis", "dhd=Sign");

            previews.verify(() -> GatePreviews.showRing(eq(player), any(RingShape.class), any(DhdShape.class), any(), eq(4)));
        }
    }

    // ---- tab completion ------------------------------------------------------------------------

    private static List<String> complete(final String... args)
    {
        return SubCommands.find("gate").completeArgs(null, args);
    }

    @Test
    void theShapesOfferedToBuildAreTheRingsAndTheOldPairedNamesThatCanBeBuilt() throws Exception
    {
        loadRings();

        final List<String> offered = complete("gate", "build", "");

        assertTrue(offered.containsAll(List.of("Ring5", "Standard", "StandardSignDial")), offered.toString());
        assertEquals(List.of("StandardSignDial"), complete("gate", "build", "StandardS"));
        assertEquals(List.of(), complete("gate", "build", "MinimalS"), "an old name whose ring is not loaded is not offered");
    }

    @Test
    void aVersion2PairedShapeIsOfferedByItsOwnSwitchWhileNoRingStandsInForIt()
    {
        assertTrue(new File(tempDir, "shapes" + File.separator + "gate").mkdirs());
        StargateShapeRegistry.getStargateShapes().put("Standard", legacy);
        StargateShapeRegistry.getStargateShapes().put("StandardSignDial", legacy);
        try
        {
            StargateShapeRegistry.setEnabled("StandardSignDial", false);
            final List<String> signDialOff = complete("gate", "build", "Standard");
            assertEquals(List.of("Standard"), signDialOff, "StandardSignDial is off, and Standard on does not turn it on");

            StargateShapeRegistry.setEnabled("StandardSignDial", true);
            StargateShapeRegistry.setEnabled("Standard", false);
            final List<String> standardOff = complete("gate", "build", "Standard");
            assertEquals(List.of("StandardSignDial"), standardOff, "Standard is off, and StandardSignDial on stays on offer");
        }
        finally
        {
            StargateShapeRegistry.setEnabled("Standard", true);
            StargateShapeRegistry.setEnabled("StandardSignDial", true);
            StargateShapeRegistry.getStargateShapes().remove("StandardSignDial");
        }
    }

    @Test
    void afterARingTheGroupsTheDhdTypesAndTheDistanceAreOfferedAndNotTwice() throws Exception
    {
        loadRings();

        final List<String> next = complete("gate", "build", "Ring5", "");
        assertTrue(next.containsAll(List.of("Standard", "Atlantis", "dhd=Plain", "dhd=Sign", "dhd-distance=")), next.toString());
        assertEquals(List.of("dhd=Sign"), complete("gate", "build", "Ring5", "dhd=S"));
        final List<String> after = complete("gate", "build", "Ring5", "dhd=Sign", "");
        assertTrue(after.contains("dhd-distance="));
        assertTrue(after.stream().noneMatch(w -> w.startsWith("dhd=")), "a type already named is not offered again");
    }

    @Test
    void anOldPairedNameIsOfferedNoDhdTypeBecauseItAlreadyNamesOne() throws Exception
    {
        loadRings();

        assertEquals(List.of(), complete("gate", "build", "StandardSignDial", "dhd="));
        assertTrue(complete("gate", "build", "StandardSignDial", "dhd-").contains("dhd-distance="));
    }

    @Test
    void withNoRingLoadedBuildIsCompletedAsBefore()
    {
        StargateShapeRegistry.getStargateShapes().put("Standard", legacy);

        assertEquals(List.of("Standard"), complete("gate", "build", ""));
        assertEquals(List.of(), complete("gate", "build", "Standard", "Standard", ""));
        assertTrue(complete("gate", "build", "Standard", "").contains("Standard"));
        assertTrue(complete("gate", "build", "Standard", "").stream().noneMatch(w -> w.startsWith("dhd")));
    }
}
