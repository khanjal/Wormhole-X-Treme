package com.wormhole_xtreme.wormhole;

import static com.wormhole_xtreme.wormhole.utils.ChatMatchers.plainContains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.wormhole_xtreme.wormhole.logic.DhdFirstDetection;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.permissions.WXPermissions;

/**
 * Pressing a DHD button after {@code /wormhole gate build <ring>} looks for that ring and no other, and a DHD type a
 * server withholds is not built (plan #46, piece 5b). A version 2 gate is never held to the DHD node.
 */
class RingBuildPressTest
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

    private Player player;
    private Block clicked;
    private RingShape ring;

    @BeforeEach
    void setUp() throws Exception
    {
        final WormholeXTreme plugin = PluginTestSupport.install();
        when(plugin.getDataFolder()).thenReturn(tempDir);
        final File rings = new File(tempDir, "ring");
        final File dhds = new File(tempDir, "dhd");
        rings.mkdirs();
        dhds.mkdirs();
        Files.write(new File(rings, "Ring5.shape").toPath(), List.of(RING));
        Files.write(new File(dhds, "Plain.shape").toPath(), List.of(PLAIN));
        Files.write(new File(dhds, "Sign.shape").toPath(), List.of(SIGN));
        V3ShapeRegistry.load(rings, dhds);
        ring = V3ShapeRegistry.getRings().get("Ring5");

        player = mock(Player.class);
        when(player.getName()).thenReturn("builder");
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOp()).thenReturn(true);
        final World world = mock(World.class, org.mockito.Mockito.withSettings().stubOnly());
        when(world.getName()).thenReturn("w");
        final Switch data = mock(Switch.class);
        when(data.getFacing()).thenReturn(BlockFace.NORTH);
        clicked = mock(Block.class);
        when(clicked.getType()).thenReturn(Material.STONE_BUTTON);
        when(clicked.getBlockData()).thenReturn(data);
        when(clicked.getWorld()).thenReturn(world);
        when(clicked.getLocation()).thenReturn(new Location(world, 5, 64, 5));
        when(clicked.getX()).thenReturn(5);
        when(clicked.getY()).thenReturn(64);
        when(clicked.getZ()).thenReturn(5);
    }

    @AfterEach
    void tearDown()
    {
        StargateManager.forgetPlayer(player);
        StargateManager.removeIncompleteStargate(player);
        V3ShapeRegistry.clear();
    }

    private boolean press()
    {
        return GateInteractionHandler.handlePlayerInteractEvent(
            new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, clicked, BlockFace.NORTH));
    }

    private static Stargate found(final String type)
    {
        final Stargate gate = new Stargate();
        gate.setGateName("");
        gate.setGateFacing(BlockFace.NORTH);
        gate.setDhdType(type);
        return gate;
    }

    @Test
    void aBuilderWhoChoseARingHasOnlyThatRingAndDhdTypeSearchedForOnTheNextPress()
    {
        StargateManager.addPlayerBuilderRing(player, ring, "Sign");
        final Stargate gate = found("Sign");
        gate.setGateShape(ring);
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            detection.when(() -> DhdFirstDetection.detectIn(any(), any(), any(), any(), any()))
                .thenReturn(new DhdFirstDetection.Outcome(gate, null));
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(true);
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), eq(gate), any())).thenReturn(true);

            press();

            detection.verify(() -> DhdFirstDetection.detectIn(player.getUniqueId(), clicked, BlockFace.NORTH, ring, "Sign"));
        }
        assertSame(gate, StargateManager.getIncompleteStargate(player), "the gate found is held for the builder to name");
        assertNull(StargateManager.getPlayerBuilderShape(player), "the choice is spent by the press, as a version 2 choice is");
        assertNull(StargateManager.getPlayerBuilderDhd(player));
    }

    @Test
    void aPressThatFindsNothingTellsTheBuilderWhichRingWasLookedFor()
    {
        StargateManager.addPlayerBuilderRing(player, ring, "Plain");
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            detection.when(() -> DhdFirstDetection.detectIn(any(), any(), any(), any(), any())).thenReturn(new DhdFirstDetection.Outcome(null, null));
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(true);

            press();
        }
        verify(player).sendMessage(plainContains("No finished Ring5 gate was found from that DHD"));
        verify(player).sendMessage(plainContains("/wormhole gate complete -cancel"));
        assertNull(StargateManager.getIncompleteStargate(player));
    }

    @Test
    void anAmbiguityAndAWaitAreToldAndNothingIsHeld()
    {
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(true);
            detection.when(() -> DhdFirstDetection.detectIn(any(), any(), any(), any(), any()))
                .thenReturn(new DhdFirstDetection.Outcome(null, "Two gates fit equally."));
            StargateManager.addPlayerBuilderRing(player, ring, "Plain");
            press();
            detection.when(() -> DhdFirstDetection.detectIn(any(), any(), any(), any(), any())).thenReturn(DhdFirstDetection.Outcome.WAIT);
            StargateManager.addPlayerBuilderRing(player, ring, "Plain");
            press();
        }
        verify(player).sendMessage(plainContains("Two gates fit equally."));
        verify(player).sendMessage(plainContains("only just searched"));
        assertNull(StargateManager.getIncompleteStargate(player));
    }

    @Test
    void aPressThatWaitedOrFoundNothingIsFollowedByOneSearchingForTheSameRingAndDhdType()
    {
        StargateManager.addPlayerBuilderRing(player, ring, "Sign");
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(true);
            detection.when(() -> DhdFirstDetection.detectIn(any(), any(), any(), any(), any())).thenReturn(DhdFirstDetection.Outcome.WAIT);
            press();
            detection.when(() -> DhdFirstDetection.detectIn(any(), any(), any(), any(), any())).thenReturn(new DhdFirstDetection.Outcome(null, null));
            press();
            press();

            detection.verify(() -> DhdFirstDetection.detectIn(player.getUniqueId(), clicked, BlockFace.NORTH, ring, "Sign"), times(3));
        }
        assertSame(ring, StargateManager.getPlayerBuilderShape(player), "the choice outlives presses that found no gate");
        assertEquals("Sign", StargateManager.getPlayerBuilderDhd(player));
    }

    @Test
    void aRingChoiceLapsesAfterTwoMinutesLikeARequestToComplete()
    {
        final long[] now = {1_000L};
        StargateManager.setBuilderClockForTest(() -> now[0]);
        try
        {
            StargateManager.addPlayerBuilderRing(player, ring, "Sign");

            now[0] += com.wormhole_xtreme.wormhole.logic.DhdIntent.TTL_MS - 1;
            assertEquals("Sign", StargateManager.getPlayerBuilderDhd(player), "still the builder's a moment before");

            now[0] += 2;
            assertNull(StargateManager.getPlayerBuilderDhd(player));
            assertNull(StargateManager.getPlayerBuilderShape(player), "and a press is searched for every shape again");
        }
        finally
        {
            StargateManager.setBuilderClockForTest(null);
        }
    }

    @Test
    void aRingChoiceEndsWhenItsRingIsTurnedOff()
    {
        StargateManager.addPlayerBuilderRing(player, ring, "Sign");
        StargateShapeRegistry.setEnabled(ring.getShapeName(), false);
        try
        {
            assertNull(StargateManager.getPlayerBuilderShape(player));
            assertNull(StargateManager.getPlayerBuilderDhd(player), "the choice does not stand with nothing to find");
        }
        finally
        {
            StargateShapeRegistry.setEnabled(ring.getShapeName(), true);
        }
    }

    @Test
    void aRingChoiceEndsWhenItsRingIsNoLongerLoaded()
    {
        StargateManager.addPlayerBuilderRing(player, ring, "Sign");
        V3ShapeRegistry.clear();

        assertNull(StargateManager.getPlayerBuilderShape(player));
        assertNull(StargateManager.getPlayerBuilderDhd(player));
    }

    // ---- a press with nothing being built -----------------------------------------------------------

    private void pressWithNothingBeingBuilt(final boolean couldBeADhd, final int times)
    {
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            detection.when(() -> DhdFirstDetection.mightBeDhd(any(), any())).thenReturn(couldBeADhd);
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(true);
            for (int i = 0; i < times; i++)
            {
                press();
            }
        }
    }

    @Test
    void aPressOnWhatCouldBeADhdWithNothingBeingBuiltSaysHowToStartOnceAMinute()
    {
        com.wormhole_xtreme.wormhole.logic.BuildHint.clear(player.getUniqueId());

        pressWithNothingBeingBuilt(true, 3);

        verify(player, times(1)).sendMessage(plainContains("/wormhole gate build <ring>"));
        verify(player, times(1)).sendMessage(plainContains("/wormhole complete"));
    }

    @Test
    void repeatPressesInTheSameMinuteDoNotPayForTheBlockReadsAtAll()
    {
        com.wormhole_xtreme.wormhole.logic.BuildHint.clear(player.getUniqueId());
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            detection.when(() -> DhdFirstDetection.mightBeDhd(any(), any())).thenReturn(true);
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(true);
            for (int i = 0; i < 3; i++)
            {
                press();
            }

            detection.verify(() -> DhdFirstDetection.mightBeDhd(any(), any()), times(1));
        }
    }

    @Test
    void aPlayerWhoMayNotBuildNeverPaysForTheBlockReads()
    {
        com.wormhole_xtreme.wormhole.logic.BuildHint.clear(player.getUniqueId());
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            detection.when(() -> DhdFirstDetection.mightBeDhd(any(), any())).thenReturn(true);
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(false);

            press();

            detection.verify(() -> DhdFirstDetection.mightBeDhd(any(), any()), never());
        }
    }

    @Test
    void aPressBesideAGateJustAnnouncedGetsNoBuildFirstHintAsWell()
    {
        com.wormhole_xtreme.wormhole.logic.BuildHint.clear(player.getUniqueId());
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<GateInteractionHandler> handler = mockStatic(GateInteractionHandler.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            detection.when(() -> DhdFirstDetection.mightBeDhd(any(), any())).thenReturn(true);
            handler.when(() -> GateInteractionHandler.findGateFromNearbyDial(any(), any())).thenReturn(true);
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(true);

            press();
        }

        verify(player, never()).sendMessage(plainContains("/wormhole gate build <ring>"));
    }

    @Test
    void aPressOnAnOrdinaryButtonFarFromAnyFrameIsNeverRemarkedOn()
    {
        pressWithNothingBeingBuilt(false, 2);

        verify(player, never()).sendMessage(plainContains("/wormhole gate build <ring>"));
    }

    @Test
    void aPressWhileBuildingGetsTheRingMessageNotTheHint()
    {
        com.wormhole_xtreme.wormhole.logic.BuildHint.clear(player.getUniqueId());
        StargateManager.addPlayerBuilderRing(player, ring, "Plain");
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            detection.when(() -> DhdFirstDetection.mightBeDhd(any(), any())).thenReturn(true);
            detection.when(() -> DhdFirstDetection.detectIn(any(), any(), any(), any(), any())).thenReturn(new DhdFirstDetection.Outcome(null, null));
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(true);

            press();
        }

        verify(player, never()).sendMessage(plainContains("nothing is being built"));
        verify(player).sendMessage(plainContains("No finished Ring5 gate was found"));
    }

    @Test
    void theChoiceEndsWhenTheBuildDoes()
    {
        StargateManager.addPlayerBuilderRing(player, ring, "Sign");

        StargateManager.finishPlayerBuild(player);

        assertNull(StargateManager.getPlayerBuilderShape(player));
        assertNull(StargateManager.getPlayerBuilderDhd(player));
    }

    @Test
    void aVersion2ChoiceIsStillSpentByTheFirstAsk()
    {
        StargateManager.addPlayerBuilderShape(player, ring);

        assertSame(ring, StargateManager.getPlayerBuilderShape(player));
        assertNull(StargateManager.getPlayerBuilderShape(player));
    }

    @Test
    void aBuilderWithoutTheBuildPermissionIsRefusedBeforeAnythingIsSearched()
    {
        StargateManager.addPlayerBuilderRing(player, ring, "Plain");
        try (MockedStatic<DhdFirstDetection> detection = mockStatic(DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            perms.when(() -> WXPermissions.checkWXPermissions(eq(player), any(WXPermissions.PermissionType.class))).thenReturn(false);

            press();

            detection.verify(() -> DhdFirstDetection.detectIn(any(), any(), any(), any(), any()), never());
        }
        verify(player).sendMessage(plainContains("You lack the permissions"));
    }

    // ---- the DHD type is the server's to restrict ------------------------------------------------

    private boolean offered(final Stargate gate)
    {
        try (MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class))
        {
            perms.when(() -> WXPermissions.checkWXPermissions(player, gate, WXPermissions.PermissionType.BUILD)).thenReturn(true);
            GateInteractionHandler.offerNewGate(player, clicked, gate);
        }
        final boolean held = StargateManager.getIncompleteStargate(player) != null;
        StargateManager.removeIncompleteStargate(player);
        return held;
    }

    @Test
    void aRingGateWithAWithheldDhdTypeIsNotOfferedAndIsToldWhy()
    {
        when(player.isPermissionSet("wormhole.build-dhd.sign")).thenReturn(true);
        when(player.hasPermission("wormhole.build-dhd.sign")).thenReturn(false);
        final Stargate gate = found("Sign");
        gate.setGateShape(ring);

        assertNull(offeredOrNull(gate));
        verify(player).sendMessage(plainContains("You lack the permissions"));
    }

    private Stargate offeredOrNull(final Stargate gate)
    {
        return offered(gate) ? gate : null;
    }

    @Test
    void aRingGateWithAnAllowedDhdTypeIsOffered()
    {
        when(player.isPermissionSet("wormhole.build-dhd.sign")).thenReturn(true);
        when(player.hasPermission("wormhole.build-dhd.sign")).thenReturn(false);
        when(player.isPermissionSet("wormhole.build-dhd.plain")).thenReturn(false);
        final Stargate gate = found("Plain");
        gate.setGateShape(ring);

        assertNotNull(offeredOrNull(gate));
    }

    @Test
    void aVersion2SignGateIsNeverHeldToTheDhdNode()
    {
        when(player.isPermissionSet("wormhole.build-dhd.sign")).thenReturn(true);
        when(player.hasPermission("wormhole.build-dhd.sign")).thenReturn(false);
        final Stargate gate = new Stargate();
        gate.setGateName("");
        gate.setGateShapeName("Legacy");
        gate.setGateSignPowered(true);

        assertNotNull(offeredOrNull(gate), "a version 2 shape has its DHD built in, so the node does not apply to it");
    }
}
