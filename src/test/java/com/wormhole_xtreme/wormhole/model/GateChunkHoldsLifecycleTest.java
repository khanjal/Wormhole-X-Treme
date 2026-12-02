package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.events.GateEvents;
import com.wormhole_xtreme.wormhole.events.StargateShutdownEvent;
import com.wormhole_xtreme.wormhole.utils.ChunkTickets;

/**
 * The chunks a wormhole holds are let go of on every way it can end: the guard against the leak that bare
 * {@code World.loadChunk} tickets were, which nothing counts and a disabled plugin does not drop.
 */
class GateChunkHoldsLifecycleTest
{
    private WormholeXTreme plugin;
    private World world;
    private int taskId = 42;
    private final Map<Long, Chunk> chunks = new HashMap<>();

    @BeforeEach
    void setUp() throws Exception
    {
        plugin = mock(WormholeXTreme.class);
        PluginTestSupport.install(plugin);
        final BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(scheduler.scheduleSyncDelayedTask(any(Plugin.class), any(Runnable.class), anyLong())).thenAnswer(call -> taskId);
        PluginTestSupport.scheduler(scheduler);
        world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(world.getName()).thenReturn("w");
        when(world.getChunkAt(anyInt(), anyInt())).thenAnswer(call -> chunkAt(call.getArgument(0), call.getArgument(1)));
        when(world.isChunkGenerated(anyInt(), anyInt())).thenReturn(true);
        GateEvents.setDispatcherForTest(event -> { });
        ChunkTickets.clear();
        GateChunkHolds.clear();
    }

    @AfterEach
    void tearDown() throws Exception
    {
        GateEvents.setDispatcherForTest(null);
        GateChunkHolds.clear();
        ChunkTickets.clear();
        PluginTestSupport.scheduler(null);
        PluginTestSupport.remove();
        PluginTestSupport.forgetAllGates();
    }

    private Chunk chunkAt(final int x, final int z)
    {
        return chunks.computeIfAbsent((((long) x) << 32) ^ (z & 0xffffffffL), key ->
        {
            final Chunk chunk = mock(Chunk.class);
            when(chunk.getWorld()).thenReturn(world);
            when(chunk.getX()).thenReturn(x);
            when(chunk.getZ()).thenReturn(z);
            return chunk;
        });
    }

    private Stargate quietGate(final String name, final int x)
    {
        final Stargate gate = spy(new Stargate());
        gate.setGateName(name);
        doReturn(new Location(world, x, 64, 0)).when(gate).getGatePlayerTeleportLocation();
        doNothing().when(gate).toggleDialLeverState(anyBoolean());
        doNothing().when(gate).toggleRedstoneGateActivatedPower();
        doNothing().when(gate).relightChevrons();
        doNothing().when(gate).lightStargate(anyBoolean());
        doNothing().when(gate).fillGateInterior(any(Material.class));
        return gate;
    }

    private static long calls(final Chunk chunk, final String method)
    {
        return org.mockito.Mockito.mockingDetails(chunk).getInvocations().stream()
            .filter(call -> call.getMethod().getName().equals(method)).count();
    }

    /** Every chunk that was ticketed has been let go of exactly as often as it was held. */
    private void assertNothingStillHeld(final int expectedChunks)
    {
        int held = 0;
        for (final Chunk chunk : chunks.values())
        {
            final long added = calls(chunk, "addPluginChunkTicket");
            assertEquals(added > 0 ? 1 : 0, calls(chunk, "removePluginChunkTicket"), "a chunk held is released once");
            held += (added > 0) ? 1 : 0;
        }
        assertEquals(expectedChunks, held, "the chunks that were held");
        assertEquals(0, GateChunkHolds.holders());
    }

    @Test
    void closingAWormholeLetsGoOfBothEndsChunks()
    {
        final Stargate near = quietGate("near", 8);
        final Stargate far = quietGate("far", 400);

        assertTrue(StargateDialManager.dialStargate(near, far, true));
        assertEquals(2, GateChunkHolds.holders(), "each end holds its own nine");

        near.shutdownStargate(true, StargateShutdownEvent.Reason.TIMEOUT);

        assertNothingStillHeld(18);
    }

    @Test
    void aShutdownThatThrowsPartWayStillLetsGoOfTheChunks()
    {
        final Stargate near = quietGate("near", 8);
        final Stargate far = quietGate("far", 400);
        assertTrue(StargateDialManager.dialStargate(near, far, true));
        doThrow(new IllegalStateException("block write failed")).when(near).lightStargate(false);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> near.shutdownStargate(true, StargateShutdownEvent.Reason.TIMEOUT));

        assertEquals(0, GateChunkHolds.holders(), "the far end shut first and the near end in a finally");
    }

    @Test
    void removingAnOpenGateLetsGoOfItsChunks()
    {
        final Stargate near = quietGate("near", 8);
        final Stargate far = quietGate("far", 400);
        assertTrue(StargateDialManager.dialStargate(near, far, true));

        StargateManager.removeStargate(near, null, false);

        assertEquals(1, GateChunkHolds.holders(), "the far end's hold is its own; the removed gate's is gone");
    }

    @Test
    void aDialThatCannotOpenTheLocalEndLeavesNothingHeld()
    {
        taskId = 0;
        final Stargate near = quietGate("near", 8);
        final Stargate far = quietGate("far", 400);

        assertEquals(false, StargateDialManager.dialStargate(near, far, true));

        assertNothingStillHeld(9);
    }
}
