package com.wormhole_xtreme.wormhole.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The old paired shape names as a ring plus a DHD type (plan #46, "Data model, storage and migration").
 *
 * <p>{@code StandardSignDial} is {@code Standard} with a {@code Sign} DHD, and likewise for the other
 * two. One table serves every place an old name turns up: a stored {@code GateShape}, {@code gate
 * build <old name>}, the permission nodes, the exporter, the importer and the bStats names. The files
 * go at the switch; the names stay as presets through 2.x (decision 5).
 *
 * <p>Unused until the shipped shapes switch to version 3: nothing calls it yet.
 */
public final class ShapeAliases
{
    /**
     * An old name's meaning.
     *
     * @param ring
     *            the ring's name
     * @param dhdType
     *            the DHD type's name, from {@link DhdTypes}
     */
    public record Alias(String ring, String dhdType) {}

    private static final Map<String, Alias> BY_NAME = new LinkedHashMap<>();

    static
    {
        BY_NAME.put("StandardSignDial", new Alias("Standard", DhdTypes.SIGN));
        BY_NAME.put("MinimalSignDial", new Alias("Minimal", DhdTypes.SIGN));
        BY_NAME.put("HorizontalSignDial", new Alias("Horizontal", DhdTypes.SIGN));
    }

    private ShapeAliases() {}

    /**
     * @param name
     *            a shape name as a gate file, a command or a permission gave it, whatever the capitals
     * @return what the old name means, or empty if it is not an alias
     */
    public static Optional<Alias> resolve(final String name)
    {
        if (name == null)
        {
            return Optional.empty();
        }
        return BY_NAME.entrySet().stream()
            .filter(e -> e.getKey().equalsIgnoreCase(name.trim()))
            .map(Map.Entry::getValue)
            .findFirst();
    }

    /**
     * The old name of a ring with a DHD type, which the exporter writes so an older plugin can read it.
     *
     * @return the alias, or empty if no old name stands for the pair (a {@code Large} with a sign has none)
     */
    public static Optional<String> nameFor(final String ring, final String dhdType)
    {
        return BY_NAME.entrySet().stream()
            .filter(e -> e.getValue().ring().equalsIgnoreCase(ring) && e.getValue().dhdType().equalsIgnoreCase(dhdType))
            .map(Map.Entry::getKey)
            .findFirst();
    }

    /** @return every alias, in the order they were shipped */
    public static Set<String> names()
    {
        return java.util.Collections.unmodifiableSet(BY_NAME.keySet());
    }

    /**
     * @param name
     *            any shape name
     * @return the ring it names: the ring of an alias, else the name itself
     */
    public static String ringOf(final String name)
    {
        return resolve(name).map(Alias::ring).orElse(name);
    }
}
