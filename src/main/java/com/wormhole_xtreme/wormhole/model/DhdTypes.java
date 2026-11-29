package com.wormhole_xtreme.wormhole.model;

/**
 * The names of the DHD types a gate can have (plan #46, "What the DHD type owns").
 *
 * <p>The two shipped types are {@link #PLAIN} (button or lever, dialled with {@code /dial}) and
 * {@link #SIGN} (button plus a dial sign). Kept in one place so the choice of names, and of how a
 * gate saved without one is classified, is a one-line change.
 */
public final class DhdTypes
{
    /** A button or lever; the gate is dialled with {@code /dial}. */
    public static final String PLAIN = "Plain";

    /** A button plus a dial sign that names the destination. */
    public static final String SIGN = "Sign";

    private DhdTypes() {}

    /**
     * The type of a gate saved before DHD types existed: {@link #SIGN} if its sign flag is set, else
     * {@link #PLAIN} (plan #46, "Data model, storage and migration").
     *
     * @param signPowered
     *            whether the gate dials from a sign
     * @return the type's name
     */
    public static String inferred(final boolean signPowered)
    {
        return signPowered ? SIGN : PLAIN;
    }
}
