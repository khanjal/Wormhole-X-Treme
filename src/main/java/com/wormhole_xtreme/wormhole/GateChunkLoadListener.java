package com.wormhole_xtreme.wormhole;

import org.bukkit.Chunk;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;

import com.wormhole_xtreme.wormhole.model.GateChunkHolds;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.mirror.MirrorFollow;

/**
 * Reads a gate's material group off its frame when the frame's chunk loads, so bStats counts
 * gates nobody has used since startup without loading a chunk to do it.
 */
public class GateChunkLoadListener implements Listener
{
    /**
     * A world unloading takes the chunk tickets held in it with it, and nothing keeps counting them.
     *
     * @param event
     *            the unload
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(final WorldUnloadEvent event)
    {
        GateChunkHolds.forgetWorld(event.getWorld().getUID());
    }

    /**
     * Resolves the group of every gate whose first frame block is in the chunk that loaded.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(final ChunkLoadEvent event)
    {
        // A freshly generated chunk cannot hold a gate.
        if (event.isNewChunk())
        {
            return;
        }
        final Chunk chunk = event.getChunk();
        for (final Stargate gate : StargateManager.getAllGatesUnsorted())
        {
            gate.resolveGroupIfFrameIn(chunk);
        }
        // A following mirror's banner whose look was chosen while this chunk was unloaded (#613).
        MirrorFollow.chunkLoaded(chunk);
    }
}
