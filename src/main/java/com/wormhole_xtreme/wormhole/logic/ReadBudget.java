package com.wormhole_xtreme.wormhole.logic;

/**
 * The most blocks one detection click may read, counted in one place (plan #46, piece 3).
 *
 * <p>Every read a version 3 search makes, its own scans and the ring checks it runs through
 * {@code GateFrame}, is charged here, so the limit holds for the whole click and not per step.
 */
final class ReadBudget
{
    /** Thrown the moment a click would read one block more than it may. */
    static final class Exceeded extends RuntimeException
    {
        private static final long serialVersionUID = 1L;

        Exceeded()
        {
            super("block read budget spent", null, false, false);
        }
    }

    private final int limit;
    private int reads;

    ReadBudget(final int limit)
    {
        this.limit = limit;
    }

    /** Charges one block read. */
    void charge()
    {
        if (++reads > limit)
        {
            throw new Exceeded();
        }
    }

    /** @return blocks read so far */
    int reads()
    {
        return reads;
    }
}
