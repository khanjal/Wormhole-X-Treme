package com.wormhole_xtreme.wormhole.utils;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Chunk;

import com.wormhole_xtreme.wormhole.WormholeXTreme;

/**
 * Keeps chunks loaded for as long as anything in the plugin still needs them.
 *
 * <p>Bukkit gives a plugin one ticket per chunk, not a count, so a ring letting go of its end
 * would also let go of a pet waiting to follow from the same chunk. Every holder goes through
 * here, and the ticket goes only when the last of them has let go.
 */
public final class ChunkTickets
{
    /** A chunk by world and position; Bukkit hands out a new Chunk object for the same chunk. */
    private record Key(UUID world, int x, int z) {}

    /** How many holders each ticketed chunk has. Main thread only. */
    private static final Map<Key, Integer> HOLDERS = new HashMap<>();

    private ChunkTickets() {}

    /**
     * Holds a chunk loaded, with the plugin's ticket.
     *
     * <p>The ticket is added on every hold, not only the first: adding one already there does
     * nothing, and a ticket that went with its world, unloaded and loaded again under the same
     * UID while counted here, is taken again rather than trusted to the count.
     */
    public static void hold(final Chunk chunk)
    {
        final Key key = keyOf(chunk);
        chunk.addPluginChunkTicket(WormholeXTreme.getThisPlugin());
        HOLDERS.merge(key, Integer.valueOf(1), Integer::sum);
    }

    /**
     * Lets go of one hold on a chunk, and of the ticket once nothing holds it.
     *
     * @param chunk
     *            a chunk {@link #hold} was given
     */
    public static void release(final Chunk chunk)
    {
        final Key key = keyOf(chunk);
        final Integer holders = HOLDERS.get(key);
        if (holders == null)
        {
            return;
        }
        if (holders.intValue() > 1)
        {
            HOLDERS.put(key, Integer.valueOf(holders.intValue() - 1));
            return;
        }
        HOLDERS.remove(key);
        chunk.removePluginChunkTicket(WormholeXTreme.getThisPlugin());
    }

    /**
     * Forgets every hold, for shutdown; Bukkit drops a disabled plugin's tickets itself.
     */
    public static void clear()
    {
        HOLDERS.clear();
    }

    /**
     * Forgets one hold on a chunk whose world is unloading: the ticket goes with the world, so none is removed,
     * and the other holders of the chunk (a pet, a ring) keep their counts, so that a world loaded again under the
     * same id does not see a stale release of theirs drop a ticket a new holder has just taken.
     *
     * @param chunk
     *            a chunk {@link #hold} was given
     */
    public static void forgetHold(final Chunk chunk)
    {
        final Key key = keyOf(chunk);
        final Integer holders = HOLDERS.get(key);
        if (holders == null)
        {
            return;
        }
        if (holders.intValue() > 1)
        {
            HOLDERS.put(key, Integer.valueOf(holders.intValue() - 1));
            return;
        }
        HOLDERS.remove(key);
    }

    /**
     * Which chunk this is.
     *
     * @return its key
     */
    private static Key keyOf(final Chunk chunk)
    {
        return new Key(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
    }
}
