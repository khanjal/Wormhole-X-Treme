package com.wormhole_xtreme.wormhole.logic;

import com.wormhole_xtreme.wormhole.model.DhdShape;
import com.wormhole_xtreme.wormhole.model.ShapeV3Rules;

/**
 * How far a DHD may stand from its ring (plan #46, "Near").
 *
 * <p>The plan recommends a server setting {@code dhd-range}, default 12, hard ceiling 32, with a
 * DHD type's own {@code RANGE=} allowed to lower it. The setting is not added yet: it needs the
 * config key, its documentation and tests, and the owner has not decided the numbers. Until it is,
 * {@link #serverRange()} is the one place that answers for it.
 */
public final class DhdRange
{
    /** The plan's recommended default, in blocks. */
    public static final int DEFAULT = 12;

    /** The hard ceiling, in blocks; the same number a DHD type's {@code RANGE=} is held to. */
    public static final int MAX = ShapeV3Rules.MAX_RANGE;

    private DhdRange() {}

    /** @return the server-wide range: where a {@code dhd-range} setting will be read from */
    public static int serverRange()
    {
        return DEFAULT;
    }

    /**
     * @param dhd
     *            a DHD type
     * @return the type's own {@code RANGE=} if it set one lower than the server's, else the server's; never above {@link #MAX}
     */
    public static int of(final DhdShape dhd)
    {
        final int server = Math.min(serverRange(), MAX);
        return dhd.getRange() > 0 ? Math.min(dhd.getRange(), server) : server;
    }
}
