package com.wormhole_xtreme.wormhole.logic;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * At most one version 3 search per player in a short while, so nobody can spend the main thread on them.
 * The search runs only for a player who asked to complete a gate, but asking is one command away.
 */
final class DhdRateLimit
{
    /** The least time between one player's searches, in milliseconds. */
    static final long INTERVAL_MS = 2_000L;

    /** The most players remembered; past it the memo empties itself. */
    private static final int MAX_PLAYERS = 1_024;

    private static final ConcurrentHashMap<UUID, Long> LAST = new ConcurrentHashMap<>();

    /** Where the time comes from; a test sets it. */
    static LongSupplier clock = System::currentTimeMillis;

    private DhdRateLimit() {}

    /**
     * @param player
     *            who is asking
     * @return true if a search may run now, and counts it
     */
    static boolean tryAcquire(final UUID player)
    {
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

    /** Forgets everyone. */
    static void clear()
    {
        LAST.clear();
    }
}
