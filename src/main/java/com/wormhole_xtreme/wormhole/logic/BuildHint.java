package com.wormhole_xtreme.wormhole.logic;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * At most one "build first" hint per player a minute, for a press on what could be a DHD with nothing being built.
 * Remembered by player id, forgotten when the player leaves, and emptied when it grows past a bound.
 */
public final class BuildHint
{
    /** The least time between one player's hints, in milliseconds. */
    public static final long INTERVAL_MS = 60_000L;

    /** The most players remembered; past it the memo empties itself. */
    private static final int MAX_PLAYERS = 1_024;

    private static final ConcurrentHashMap<UUID, Long> LAST = new ConcurrentHashMap<>();

    /** Where the time comes from; a test sets it. */
    static LongSupplier clock = System::currentTimeMillis;

    private BuildHint() {}

    /**
     * Whether a hint would be allowed now, without counting one: the cheap check to make before the costly ones.
     *
     * @param player
     *            who pressed
     * @return true if {@link #tryAcquire} would say yes
     */
    public static boolean due(final UUID player)
    {
        if (player == null)
        {
            return false;
        }
        final Long before = LAST.get(player);
        return before == null || clock.getAsLong() - before >= INTERVAL_MS;
    }

    /**
     * @param player
     *            who pressed
     * @return true if they may be told now, and counts it
     */
    public static boolean tryAcquire(final UUID player)
    {
        if (player == null)
        {
            return false;
        }
        final long now = clock.getAsLong();
        if (LAST.size() >= MAX_PLAYERS)
        {
            LAST.clear();
        }
        final Long before = LAST.get(player);
        if (before != null && now - before < INTERVAL_MS)
        {
            return false;
        }
        LAST.put(player, now);
        return true;
    }

    /**
     * @param player
     *            who has quit
     */
    public static void clear(final UUID player)
    {
        if (player != null)
        {
            LAST.remove(player);
        }
    }

    /** Forgets everyone, for a test. */
    static void clearAll()
    {
        LAST.clear();
    }
}
