package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.utils.ChunkTickets;

/**
 * An open gate holds the nine chunks round its arrival point with the plugin's counted tickets, and every hold has its
 * release: a leak of these is chunks ticking after everybody has gone, which a disabled plugin does not undo for tickets
 * that nothing counts.
 */
class GateChunkHoldsTest
{
    private WormholeXTreme plugin;
    private World world;
    private final Map<Long, Chunk> chunks = new HashMap<>();

    @BeforeEach
    void setUp() throws Exception
    {
        plugin = mock(WormholeXTreme.class);
        PluginTestSupport.install(plugin);
        world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(world.getName()).thenReturn("w");
        when(world.getChunkAt(anyInt(), anyInt())).thenAnswer(call -> chunkAt(call.getArgument(0), call.getArgument(1)));
        when(world.isChunkGenerated(anyInt(), anyInt())).thenReturn(true);
        ChunkTickets.clear();
        GateChunkHolds.clear();
    }

    @AfterEach
    void tearDown() throws Exception
    {
        GateChunkHolds.clear();
        ChunkTickets.clear();
        PluginTestSupport.remove();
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

    private Stargate gateAt(final int x, final int z)
    {
        final Stargate gate = new Stargate();
        gate.setGatePlayerTeleportLocation(new Location(world, x, 64, z));
        return gate;
    }

    private void verifyEveryChunk(final int centreX, final int centreZ, final int adds, final int removes)
    {
        for (int dx = -1; dx <= 1; dx++)
        {
            for (int dz = -1; dz <= 1; dz++)
            {
                final Chunk chunk = chunkAt(centreX + dx, centreZ + dz);
                verify(chunk, times(adds)).addPluginChunkTicket(plugin);
                verify(chunk, times(removes)).removePluginChunkTicket(plugin);
            }
        }
    }

    @Test
    void anOpenGateHoldsNineChunksAndShuttingItReleasesAllNine()
    {
        final Stargate gate = gateAt(40, -20);

        GateChunkHolds.hold(gate);
        verifyEveryChunk(2, -2, 1, 0);

        GateChunkHolds.release(gate);
        verifyEveryChunk(2, -2, 1, 1);
        assertEquals(0, GateChunkHolds.holders());
    }

    @Test
    void releasingAGateThatHoldsNothingDoesNothing()
    {
        GateChunkHolds.release(gateAt(0, 0));

        verify(chunkAt(0, 0), never()).removePluginChunkTicket(plugin);
    }

    @Test
    void aSecondHoldReplacesTheFirstSoOneReleaseLetsGoOfEverything()
    {
        final Stargate gate = gateAt(8, 8);

        GateChunkHolds.hold(gate);
        GateChunkHolds.hold(gate);
        GateChunkHolds.release(gate);

        verifyEveryChunk(0, 0, 2, 1);
        assertEquals(0, GateChunkHolds.holders());
    }

    @Test
    void aChunkThatWillNotLoadCostsOnlyItselfAndTheRestAreStillReleased()
    {
        when(world.getChunkAt(0, 0)).thenThrow(new IllegalStateException("chunk is being generated"));
        final Stargate gate = gateAt(8, 8);

        GateChunkHolds.hold(gate);
        GateChunkHolds.release(gate);

        verify(chunkAt(1, 1)).addPluginChunkTicket(plugin);
        verify(chunkAt(1, 1)).removePluginChunkTicket(plugin);
        verify(chunkAt(-1, -1)).removePluginChunkTicket(plugin);
        verify(chunkAt(0, 0), never()).addPluginChunkTicket(plugin);
    }

    @Test
    void twoGatesSharingAChunkEachKeepItUntilTheLastLetsGo()
    {
        final Stargate near = gateAt(8, 8);
        final Stargate beside = gateAt(40, 8);
        GateChunkHolds.hold(near);
        GateChunkHolds.hold(beside);

        GateChunkHolds.release(near);
        verify(chunkAt(1, 0), never()).removePluginChunkTicket(plugin);

        GateChunkHolds.release(beside);
        verify(chunkAt(1, 0)).removePluginChunkTicket(plugin);
    }

    @Test
    void aWorldUnloadingForgetsItsHoldsWithoutReleasingTicketsThatWentWithIt()
    {
        final Stargate gate = gateAt(8, 8);
        GateChunkHolds.hold(gate);

        GateChunkHolds.forgetWorld(world.getUID());

        assertEquals(0, GateChunkHolds.holders());
        verifyEveryChunk(0, 0, 1, 0);
    }

    @Test
    void aWorldUnloadingLeavesWhatAPetHoldsCountedSoAStaleReleaseCannotDropANewHoldersTicket()
    {
        final Chunk shared = chunkAt(0, 0);
        ChunkTickets.hold(shared);
        GateChunkHolds.hold(gateAt(8, 8));

        GateChunkHolds.forgetWorld(world.getUID());
        // The world loads again under the same id and something takes the chunk; then the pet lets go.
        ChunkTickets.hold(shared);
        ChunkTickets.release(shared);

        verify(shared, never()).removePluginChunkTicket(plugin);
        ChunkTickets.release(shared);
        verify(shared).removePluginChunkTicket(plugin);
    }

    @Test
    void theEightNeighboursAreHeldOnlyWhereTheyAlreadyExistAndNeverGenerated()
    {
        when(world.isChunkGenerated(anyInt(), anyInt())).thenReturn(false);
        when(world.isChunkGenerated(1, 0)).thenReturn(true);
        final Stargate gate = gateAt(8, 8);

        GateChunkHolds.hold(gate);

        verify(world).getChunkAt(0, 0);
        verify(world).getChunkAt(1, 0);
        verify(world, times(2)).getChunkAt(anyInt(), anyInt());
        verify(chunkAt(0, 0)).addPluginChunkTicket(plugin);
        verify(chunkAt(1, 0)).addPluginChunkTicket(plugin);
        GateChunkHolds.release(gate);
        verify(chunkAt(1, 0)).removePluginChunkTicket(plugin);
        assertEquals(0, GateChunkHolds.holders());
    }

    @Test
    void aNeighbourAlreadyLoadedIsHeldEvenIfItsGeneratedFlagIsNotSet()
    {
        when(world.isChunkGenerated(anyInt(), anyInt())).thenReturn(false);
        when(world.isChunkLoaded(-1, -1)).thenReturn(true);

        GateChunkHolds.hold(gateAt(8, 8));

        verify(chunkAt(-1, -1)).addPluginChunkTicket(plugin);
    }

    @Test
    void aGateWithNoArrivalPointHoldsNothing()
    {
        GateChunkHolds.hold(new Stargate());

        assertEquals(0, GateChunkHolds.holders());
    }
}
