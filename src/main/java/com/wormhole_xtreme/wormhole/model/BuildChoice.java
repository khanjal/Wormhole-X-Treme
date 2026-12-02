package com.wormhole_xtreme.wormhole.model;

import java.util.Locale;
import java.util.Map;

/**
 * What a shape name given to a build command means: a version 2 shape (its DHD built in), or a version 3
 * ring with a DHD type (plan #46, piece 5).
 *
 * <p>A version 2 shape of that name wins, so a server whose own file is called {@code Standard} builds
 * that file exactly as before; then an old paired name ({@code StandardSignDial}, see {@link ShapeAliases})
 * is its ring plus its DHD type; then a ring, with the type asked for or {@link DhdTypes#PLAIN}.
 * While no ring is loaded every name is a version 2 shape or unknown, as it always was.
 */
public final class BuildChoice
{
    /** The option that names a DHD type: {@code dhd=<type>}. */
    public static final String DHD_OPTION = "dhd=";

    /** The option that says how far behind its DHD the ring stands: {@code dhd-distance=<blocks>}. */
    public static final String DISTANCE_OPTION = "dhd-distance=";

    /**
     * The answer. Exactly one of {@code legacy}, {@code ring} or {@code refusal} is set.
     *
     * @param legacy
     *            a version 2 shape, or null
     * @param ring
     *            the ring, or null
     * @param dhd
     *            the DHD type, set with a ring
     * @param distance
     *            blocks between the DHD and the ring; {@code 0} for the ring's own default
     * @param refusal
     *            why the name cannot be built, in English for a log or a message key's argument, or null
     * @param unknown
     *            true when the refusal is that no shape has the name (the caller says it in its own words)
     */
    public record Choice(StargateShape legacy, RingShape ring, DhdShape dhd, int distance, String refusal,
        boolean unknown)
    {
        /** @return true if a ring and a DHD type were chosen */
        public boolean isRing()
        {
            return ring != null;
        }
    }

    private BuildChoice() {}

    /**
     * @param word
     *            one word of a build command
     * @return true if it is one of the DHD options
     */
    public static boolean isOption(final String word)
    {
        return word != null && (startsWith(word, DHD_OPTION) || startsWith(word, DISTANCE_OPTION));
    }

    private static boolean startsWith(final String word, final String prefix)
    {
        return word.toLowerCase(Locale.ROOT).startsWith(prefix);
    }

    /**
     * Resolves a name and the options given with it.
     *
     * @param name
     *            the shape name as typed
     * @param dhdType
     *            the type from {@code dhd=}, or null if none was given
     * @param distance
     *            the blocks from {@code dhd-distance=}, or 0 if none was given
     * @return what it means; never null
     */
    public static Choice resolve(final String name, final String dhdType, final int distance)
    {
        if (StargateShapeRegistry.isStargateShape(name))
        {
            if (dhdType != null || distance != 0)
            {
                return refused(name + " is a version 2 shape with its DHD built in, so it takes no dhd= or dhd-distance=");
            }
            return new Choice(StargateShapeRegistry.getStargateShape(name), null, null, 0, null, false);
        }
        final Map<String, RingShape> rings = V3ShapeRegistry.getRings();
        String ringName = name;
        String typeName = dhdType;
        if (ShapeAliases.resolve(name).isPresent() && !rings.containsKey(name))
        {
            final ShapeAliases.Resolution expanded = ShapeAliases.expand(name);
            final String conflict = expanded.alias() == null ? expanded.refusal() : conflictWith(expanded.alias(), name, dhdType);
            if (conflict != null)
            {
                return refused(conflict);
            }
            ringName = expanded.alias().ring();
            typeName = expanded.alias().dhdType();
        }
        final RingShape ring = rings.get(ringName);
        if (ring == null)
        {
            return new Choice(null, null, null, 0, "no shape called " + name, true);
        }
        final String wanted = typeName == null ? DhdTypes.PLAIN : typeName;
        final DhdShape dhd = dhdNamed(V3ShapeRegistry.getDhds(), wanted);
        if (dhd == null)
        {
            return refused("no DHD type called " + wanted + " is loaded");
        }
        return new Choice(null, ring, dhd, distance, null, false);
    }

    /** Why an old paired name cannot also take a different {@code dhd=}, or null. */
    private static String conflictWith(final ShapeAliases.Alias alias, final String name, final String dhdType)
    {
        if (dhdType != null && !dhdType.equalsIgnoreCase(alias.dhdType()))
        {
            return name.trim() + " already means a " + alias.dhdType() + " DHD, so dhd=" + dhdType
                + " does not apply; build " + alias.ring() + " dhd=" + dhdType + " instead";
        }
        return null;
    }

    /** The loaded type of that name, whatever the capitals, or null. */
    private static DhdShape dhdNamed(final Map<String, DhdShape> dhds, final String name)
    {
        final DhdShape exact = dhds.get(name);
        if (exact != null)
        {
            return exact;
        }
        return dhds.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst()
            .orElse(null);
    }

    private static Choice refused(final String why)
    {
        return new Choice(null, null, null, 0, why, false);
    }
}
