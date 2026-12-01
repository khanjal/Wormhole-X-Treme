package com.wormhole_xtreme.wormhole.logic;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Whether a player has just asked to complete a gate, which is what lets a button press search for a version
 * 3 gate (plan #46, piece 3). Kept by player id, expires after {@link #TTL_MS}, and is cleared when the player
 * quits or changes world, so it never outlives the request and never holds a player object.
 *
 * <p>Separate from {@code Complete}'s own pending completion, which keeps its lifetime as it always had.
 */
public final class DhdIntent
{
    /** How long a request to complete a gate lets a press search, in milliseconds. */
    public static final long TTL_MS = 120_000L;

    private static final ConcurrentHashMap<UUID, Long> ARMED = new ConcurrentHashMap<>();

    /** Where the time comes from; a test sets it. */
    static LongSupplier clock = System::currentTimeMillis;

    private DhdIntent() {}

    /**
     * @param player
     *            who asked to complete a gate
     */
    public static void arm(final UUID player)
    {
        if (player == null)
        {
            return;
        }
        ARMED.put(player, clock.getAsLong() + TTL_MS);
    }

    /**
     * @param player
     *            who pressed a button
     * @return true if they asked to complete a gate a moment ago and have not left or changed world since
     */
    public static boolean active(final UUID player)
    {
        if (player == null)
        {
            return false;
        }
        final Long until = ARMED.get(player);
        if (until == null)
        {
            return false;
        }
        if (until < clock.getAsLong())
        {
            ARMED.remove(player);
            return false;
        }
        return true;
    }

    /**
     * @param player
     *            who is done, has quit or has changed world
     */
    public static void clear(final UUID player)
    {
        if (player == null)
        {
            return;
        }
        ARMED.remove(player);
    }
}
