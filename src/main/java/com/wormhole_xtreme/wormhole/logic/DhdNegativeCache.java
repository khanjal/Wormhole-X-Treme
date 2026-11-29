package com.wormhole_xtreme.wormhole.logic;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.bukkit.World;
import org.bukkit.block.BlockFace;

/**
 * A short-lived memo of "no ring near this DHD block", so a builder pressing the same button
 * again does not pay for the search again (plan #46, piece 3).
 *
 * <p>An entry lasts {@link #TTL_MS} and is dropped as soon as a block changes near it, because the
 * ring may just have been finished. Bounded: past {@link #MAX_ENTRIES} the memo empties itself.
 *
 * <p>It is told of block changes by the block place and break listeners only. A piston, an explosion, flowing
 * fluid or a world editor that changes blocks without them does not reach it, and no listener is added for those:
 * the {@link #TTL_MS} expiry bounds how long such a change can go unseen, and a shape reload clears the memo.
 */
final class DhdNegativeCache
{
    /** How long a miss is believed, in milliseconds. */
    static final long TTL_MS = 30_000L;

    /** The most misses remembered at once. */
    static final int MAX_ENTRIES = 512;

    /** A block change this near (in blocks, each axis) can finish a ring a DHD was looking for. */
    static final int SPAN = DhdRange.MAX + 20;

    private record Entry(String world, int x, int y, int z, long expires) {}

    /** Misses are kept per block and per facing: a multi-cell DHD type can match one way and not another. */

    private static final ConcurrentHashMap<String, Entry> MISSES = new ConcurrentHashMap<>();

    /** Where the time comes from; a test sets it. */
    static LongSupplier clock = System::currentTimeMillis;

    private DhdNegativeCache() {}

    private static String key(final World w, final int x, final int y, final int z, final BlockFace facing)
    {
        return w.getName() + ':' + x + ':' + y + ':' + z + ':' + facing;
    }

    /** @return true if a search from this block found nothing a moment ago and nothing nearby has changed since */
    static boolean missed(final World world, final int x, final int y, final int z, final BlockFace facing)
    {
        final Entry e = MISSES.get(key(world, x, y, z, facing));
        if (e == null)
        {
            return false;
        }
        if (e.expires() < clock.getAsLong())
        {
            MISSES.remove(key(world, x, y, z, facing));
            return false;
        }
        return true;
    }

    /** Remembers that a search from this block found nothing. */
    static void remember(final World world, final int x, final int y, final int z, final BlockFace facing)
    {
        if (MISSES.size() >= MAX_ENTRIES)
        {
            MISSES.clear();
        }
        MISSES.put(key(world, x, y, z, facing), new Entry(world.getName(), x, y, z, clock.getAsLong() + TTL_MS));
    }

    /**
     * Forgets every miss a change at this block could have undone.
     *
     * @param world
     *            where the block is
     */
    static void blockChanged(final World world, final int x, final int y, final int z)
    {
        blockChanged(world, x, y, z, SPAN);
    }

    /**
     * Forgets every miss a change at this block could have undone, with the span of what a search reads.
     *
     * @param span
     *            blocks, each axis, within which a change counts: the DHD range plus the biggest loaded ring's reach
     */
    static void blockChanged(final World world, final int x, final int y, final int z, final int span)
    {
        if (MISSES.isEmpty())
        {
            return;
        }
        final String name = world.getName();
        MISSES.values().removeIf(e -> e.world().equals(name) && Math.abs(e.x() - x) <= span
            && Math.abs(e.y() - y) <= span && Math.abs(e.z() - z) <= span);
    }

    /** Forgets everything, as when the shapes are reloaded. */
    static void clear()
    {
        MISSES.clear();
    }

    /** @return how many misses are held */
    static int size()
    {
        return MISSES.size();
    }
}
