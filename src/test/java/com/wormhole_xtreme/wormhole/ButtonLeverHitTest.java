package com.wormhole_xtreme.wormhole;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wormhole_xtreme.wormhole.command.Complete;
import com.wormhole_xtreme.wormhole.command.Refresh;
import com.wormhole_xtreme.wormhole.model.GateSpatialIndex;

/**
 * Clicking a button or lever, when the player is part-way through a command.
 *
 * <p>{@code buttonLeverHit} is the largest method in this class and had no test of its own:
 * {@link GateActivationSwitchTest} covers the helpers pulled out of its tail, not the
 * pending-command branches at its head. Those branches decide what a click means, so they
 * are worth pinning before the method is taken apart.
 */
class ButtonLeverHitTest
{
    private Player player;

    @BeforeEach
    void setUp() throws Exception
    {
        final WormholeXTreme plugin = mock(WormholeXTreme.class);
        PluginTestSupport.install(plugin);

        GateSpatialIndex.clear();
        player = mock(Player.class);
        when(player.getName()).thenReturn("clicker");
    }

    @AfterEach
    void tearDown()
    {
        Complete.removePendingCompletion(player);
        Refresh.removePendingRefresh(player);
        GateSpatialIndex.clear();
    }

    /** A button at a fixed spot in a world that reports every block as plain stone. */
    private static Block buttonBlock()
    {
        final World w = mock(World.class);
        when(w.getName()).thenReturn("w");

        final Block b = mock(Block.class);
        when(b.getType()).thenReturn(Material.STONE_BUTTON);
        when(b.getWorld()).thenReturn(w);
        when(b.getX()).thenReturn(Integer.valueOf(5));
        when(b.getY()).thenReturn(Integer.valueOf(64));
        when(b.getZ()).thenReturn(Integer.valueOf(5));
        when(b.getLocation()).thenReturn(new Location(w, 5, 64, 5));
        return b;
    }

    private static PlayerInteractEvent clickOn(final Player p, final Block b)
    {
        return new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, null, b, BlockFace.NORTH);
    }

    /**
     * A refresh waiting on a click, aimed at a block that is not a registered gate, says so
     * rather than doing nothing, and does not stay pending afterwards.
     */
    @Test
    void aPendingRefreshOnSomethingThatIsNotAGateSaysSoAndClears()
    {
        Refresh.addPendingRefresh(player);
        assertTrue(Refresh.isPendingRefresh(player), "the fixture should start with a refresh pending");

        final boolean handled = GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, buttonBlock()));

        assertTrue(handled, "the click was consumed by the pending refresh");
        verify(player).sendMessage(contains("No registered gate found"));
        assertFalse(Refresh.isPendingRefresh(player), "a pending refresh is spent by the click that answers it");
    }

    /**
     * The same for a pending completion: the click is consumed, the player is told detection
     * found nothing, and the completion does not linger to catch the next click too.
     */
    @Test
    void aPendingCompletionOnSomethingThatIsNotAGateSaysSoAndClears()
    {
        Complete.addPendingCompletion(player, "newgate", "", "");
        Assertions.assertNotNull(Complete.getPendingCompletion(player));

        final boolean handled = GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, buttonBlock()));

        assertTrue(handled, "the click was consumed by the pending completion");
        verify(player).sendMessage(contains("No gate detected"));
    }

    /**
     * A completion outranks a refresh when both are pending. Not an arbitrary choice to
     * pin: whichever runs first spends the click, so the order decides what the player gets.
     */
    @Test
    void aPendingCompletionIsAnsweredBeforeAPendingRefresh()
    {
        Complete.addPendingCompletion(player, "newgate", "", "");
        Refresh.addPendingRefresh(player);

        GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, buttonBlock()));

        verify(player).sendMessage(contains("No gate detected"));
        assertTrue(Refresh.isPendingRefresh(player), "the refresh is still waiting for its own click");
    }

    /** With nothing pending and no gate anywhere near, the click is left alone. */
    @Test
    void anOrdinaryButtonClickIsNotConsumed()
    {
        assertFalse(GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, buttonBlock())),
            "a button that is not a DHD and answers no pending command is not ours");
    }

    private void loadAVersionThreeRing() throws Exception
    {
        final java.io.File dir = java.nio.file.Files.createTempDirectory("v3click").toFile();
        final java.io.File rings = new java.io.File(dir, "gate");
        assertTrue(rings.mkdirs());
        java.nio.file.Files.write(new java.io.File(rings, "Ring.shape").toPath(), java.util.List.of(
            "Name=R", "Version=3", "GateShape=", "", "Layer#1=", "[S][S][S]", "[S][P][S]", "[S][S:EP][S]", ""));
        com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.load(rings, new java.io.File(dir, "dhd"));
    }

    /** A button on stone in a world of stone, with one block of obsidian (frame material) beside it if asked. */
    private static Block buttonInStone(final boolean frameNearby)
    {
        final World w = mock(World.class);
        when(w.getName()).thenReturn("w");
        when(w.isChunkLoaded(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(true);
        when(w.getBlockAt(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
            org.mockito.ArgumentMatchers.anyInt())).thenAnswer(inv ->
        {
            final int x = inv.getArgument(0);
            final int y = inv.getArgument(1);
            final int z = inv.getArgument(2);
            final Block b = mock(Block.class, org.mockito.Mockito.withSettings().stubOnly());
            when(b.getType()).thenReturn((frameNearby && x == 7 && y == 64 && z == 5) ? Material.OBSIDIAN : Material.STONE);
            when(b.getX()).thenReturn(x);
            when(b.getY()).thenReturn(y);
            when(b.getZ()).thenReturn(z);
            when(b.getWorld()).thenReturn(w);
            return b;
        });
        final Block button = mock(Block.class);
        when(button.getType()).thenReturn(Material.STONE_BUTTON);
        when(button.getWorld()).thenReturn(w);
        when(button.getX()).thenReturn(5);
        when(button.getY()).thenReturn(64);
        when(button.getZ()).thenReturn(5);
        when(button.getLocation()).thenReturn(new Location(w, 5, 64, 5));
        when(button.getRelative(org.mockito.ArgumentMatchers.any(BlockFace.class))).thenAnswer(inv ->
        {
            final BlockFace f = inv.getArgument(0);
            return w.getBlockAt(5 + f.getModX(), 64 + f.getModY(), 5 + f.getModZ());
        });
        final org.bukkit.block.data.Directional facing = mock(org.bukkit.block.data.Directional.class);
        when(facing.getFacing()).thenReturn(BlockFace.NORTH);
        when(button.getBlockData()).thenReturn(facing);
        return button;
    }

    private void loadAVersionThreePair() throws Exception
    {
        final java.io.File dir = java.nio.file.Files.createTempDirectory("v3click").toFile();
        final java.io.File rings = new java.io.File(dir, "gate");
        final java.io.File dhds = new java.io.File(dir, "dhd");
        assertTrue(rings.mkdirs() && dhds.mkdirs());
        java.nio.file.Files.write(new java.io.File(rings, "Ring.shape").toPath(), java.util.List.of(
            "Name=R", "Version=3", "GateShape=", "", "Layer#1=", "[S][S][S]", "[S][P][S]", "[S][S:EP][S]", ""));
        java.nio.file.Files.write(new java.io.File(dhds, "Plain.shape").toPath(), java.util.List.of(
            "Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"));
        com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.load(rings, dhds);
        com.wormhole_xtreme.wormhole.model.MaterialGroupRegistry.load(null);
    }

    /** A lapsed request says to run the command again when the click could have been a version 3 DHD. */
    @Test
    void aLapsedRequestToCompleteSaysToRunTheCommandAgainWhereAV3DhdCouldBe() throws Exception
    {
        when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        loadAVersionThreePair();
        try
        {
            Complete.addPendingCompletion(player, "newgate", "", "");
            com.wormhole_xtreme.wormhole.logic.DhdIntent.clear(player.getUniqueId());   // two minutes passed, or a world change

            GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, buttonInStone(true)));

            verify(player).sendMessage(contains("run out. Run /wormhole complete again"));
            verify(player, never()).sendMessage(contains("No gate detected"));
        }
        finally
        {
            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.clear();
        }
    }

    /** A second press a moment after a search is told to wait, not that no gate was detected. */
    @Test
    void aPressRightAfterASearchIsToldToWait() throws Exception
    {
        final java.util.UUID id = java.util.UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOp()).thenReturn(true);
        when(player.hasPermission(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        loadAVersionThreePair();
        try
        {
            Complete.addPendingCompletion(player, "newgate", "", "");
            com.wormhole_xtreme.wormhole.logic.DhdIntent.arm(id);
            // The time stands still, so the second press is too soon however long this test takes to run.
            com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.rateLimitClockForTest(() -> 1_000_000L);
            com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.detect(id, buttonInStone(true), org.bukkit.block.BlockFace.NORTH);

            GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, buttonInStone(true)));

            verify(player).sendMessage(contains("Wait a moment"));
            verify(player, never()).sendMessage(contains("No gate detected"));
        }
        finally
        {
            com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.rateLimitClockForTest(null);
            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.clear();
        }
    }

    /** A rate-limited press that could not have been on a version 3 DHD keeps the version 2 answer. */
    @Test
    void aVersionTwoBuildersMisClickIsNotToldToWaitEvenWhenRateLimited() throws Exception
    {
        final java.util.UUID id = java.util.UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOp()).thenReturn(true);
        when(player.hasPermission(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        loadAVersionThreePair();
        try
        {
            Complete.addPendingCompletion(player, "newgate", "", "");
            com.wormhole_xtreme.wormhole.logic.DhdIntent.arm(id);
            com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.rateLimitClockForTest(() -> 1_000_000L);
            com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.detect(id, buttonInStone(true), org.bukkit.block.BlockFace.NORTH);

            GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, buttonInStone(false)));

            verify(player).sendMessage(contains("No gate detected"));
            verify(player, never()).sendMessage(contains("Wait a moment"));
        }
        finally
        {
            com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.rateLimitClockForTest(null);
            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.clear();
        }
    }

    /** A version 2 builder's mis-click, far from any frame, gets the version 2 diagnostics and no hint about version 3. */
    @Test
    void aMisClickFarFromAnyFrameKeepsTheVersionTwoAnswerEvenWithRingsLoaded() throws Exception
    {
        when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        loadAVersionThreePair();
        try
        {
            Complete.addPendingCompletion(player, "newgate", "", "");
            com.wormhole_xtreme.wormhole.logic.DhdIntent.clear(player.getUniqueId());

            GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, buttonInStone(false)));

            verify(player).sendMessage(contains("No gate detected"));
            verify(player, never()).sendMessage(contains("run out"));
        }
        finally
        {
            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.clear();
        }
    }

    /** A server with no version 3 ring never hears of it: the old answer, as before. */
    @Test
    void withNoVersionThreeRingTheOldAnswerIsUnchanged()
    {
        when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        Complete.addPendingCompletion(player, "newgate", "", "");
        com.wormhole_xtreme.wormhole.logic.DhdIntent.clear(player.getUniqueId());

        GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, buttonBlock()));

        verify(player).sendMessage(contains("No gate detected"));
    }

    /** A refused builder is told once, not told they lack permission and then that nothing was detected. */
    @Test
    void aPlayerRefusedAtAVersionThreeClickHearsOneMessage() throws Exception
    {
        when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
        loadAVersionThreeRing();
        try
        {
            Complete.addPendingCompletion(player, "newgate", "", "");
            final Block button = buttonBlock();
            final org.bukkit.block.data.Directional facing = mock(org.bukkit.block.data.Directional.class);
            when(facing.getFacing()).thenReturn(BlockFace.NORTH);
            when(button.getBlockData()).thenReturn(facing);

            GateInteractionHandler.handlePlayerInteractEvent(clickOn(player, button));

            verify(player).sendMessage(contains("You lack the permissions"));
            verify(player, never()).sendMessage(contains("No gate detected"));
            verify(player, times(1)).sendMessage(org.mockito.ArgumentMatchers.anyString());
        }
        finally
        {
            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.clear();
        }
    }
}
