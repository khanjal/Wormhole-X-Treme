package com.wormhole_xtreme.wormhole.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;

import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.utils.ChunkTickets;

/**
 * Keeps the chunks round an open gate's arrival point loaded for as long as the gate is open, so that what stands
 * in its opening, and what is sent out of it, has somewhere to be with nobody near.
 *
 * <p>Held through {@link ChunkTickets}, the plugin's own chunk tickets: counted, so a ring or a pet holding the same
 * chunk keeps it, and dropped by the server when the plugin is disabled. Not through {@code World.loadChunk}, whose
 * ticket nothing counts and only {@code unloadChunkRequest} removes.
 *
 * <p>Every hold has its release: a gate lets go in {@link StargateLifecycle#shutdownStargate} (which every failed
 * dial ends in), a second hold replaces the first, a world unloading forgets its holds, and a disable forgets
 * the rest. At most nine chunks a gate, and only while it is open.
 */
public final class GateChunkHolds
{
    /** The chunks each open gate holds. */
    private static final Map<Stargate, List<Chunk>> HELD = new ConcurrentHashMap<>();

    private GateChunkHolds() {}

    /**
     * Loads and holds the 3x3 chunks round a gate's arrival point (the neighbours only where already generated); what it held before is let go once the new
     * holds are in, so a re-dial never leaves a gap and never holds twice.
     *
     * @param gate
     *            the gate that is opening
     */
    public static void hold(final Stargate gate)
    {
        final Location at = gate.getGatePlayerTeleportLocation();
        if ((at == null) || (at.getWorld() == null))
        {
            return;
        }
        final World world = at.getWorld();
        final int centreX = at.getBlockX() >> 4;
        final int centreZ = at.getBlockZ() >> 4;
        final List<Chunk> chunks = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++)
        {
            for (int dz = -1; dz <= 1; dz++)
            {
                holdOne(world, centreX + dx, centreZ + dz, (dx == 0) && (dz == 0), chunks);
            }
        }
        final List<Chunk> before = chunks.isEmpty() ? HELD.remove(gate) : HELD.put(gate, chunks);
        letGo(before);
    }

    /**
     * Loads one chunk and holds it, and keeps going if it cannot: the eight round it are still wanted. The arrival
     * chunk is loaded whatever it takes, as a traveller must land somewhere; the eight round it only if they exist
     * already, so that dialling a gate never makes the world generate terrain nobody has been near.
     */
    private static void holdOne(final World world, final int chunkX, final int chunkZ, final boolean centre,
        final List<Chunk> into)
    {
        try
        {
            if (!centre && !world.isChunkLoaded(chunkX, chunkZ) && !world.isChunkGenerated(chunkX, chunkZ))
            {
                return;
            }
            final Chunk chunk = world.getChunkAt(chunkX, chunkZ);
            ChunkTickets.hold(chunk);
            into.add(chunk);
        }
        catch (final RuntimeException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.FINE,
                "Could not hold destination chunk (" + chunkX + "," + chunkZ + ") on: " + world.getName(), e);
        }
    }

    /**
     * Lets go of what a gate holds. Does nothing for a gate that holds nothing, so it may be called on every
     * shutdown.
     *
     * @param gate
     *            the gate that is closing
     */
    public static void release(final Stargate gate)
    {
        letGo(HELD.remove(gate));
    }

    private static void letGo(final List<Chunk> chunks)
    {
        if (chunks == null)
        {
            return;
        }
        for (final Chunk chunk : chunks)
        {
            try
            {
                ChunkTickets.release(chunk);
            }
            catch (final RuntimeException e)
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Could not release a destination chunk", e);
            }
        }
    }

    /**
     * Forgets what gates hold in a world that is unloading. Its tickets go with it, so nothing is released; only the
     * gates' own holds are dropped from the counts, and what pets and rings hold in that world is left to them.
     *
     * @param world
     *            the unloading world's id
     */
    public static void forgetWorld(final UUID world)
    {
        HELD.values().removeIf(chunks ->
        {
            if (chunks.stream().noneMatch(chunk -> chunk.getWorld().getUID().equals(world)))
            {
                return false;
            }
            chunks.forEach(ChunkTickets::forgetHold);
            return true;
        });
    }

    /** Forgets every hold, for a disable: the server drops a disabled plugin's tickets itself. */
    public static void clear()
    {
        HELD.clear();
    }

    /** @return how many gates hold chunks now */
    static int holders()
    {
        return HELD.size();
    }
}
