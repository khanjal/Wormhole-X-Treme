package com.wormhole_xtreme.wormhole.model;

import java.util.Locale;

/**
 * The header of a shape file: its format version, what kind of shape it is, and its name.
 *
 * <p>Read from plain lines, with no Bukkit and no plugin instance, so the factory, the validator
 * and the folder loaders all decide the same way. A file whose {@code Version=} is not 3 is
 * {@link ShapeKind#LEGACY}, however odd the rest of it is: those files are judged by the code that
 * has always judged them.
 *
 * @param version
 *            the number after {@code Version=}, or 0 if the file has none or it is not a number
 * @param kind
 *            {@link ShapeKind#LEGACY} unless {@code Version=3}; then {@code Type=} decides
 * @param name
 *            the value of {@code Name=}, or null if the file has none
 */
public record ShapeHeader(int version, ShapeKind kind, String name)
{
    /** The format that adds {@code Type=}, rings without a DHD and DHD types. */
    public static final int V3 = 3;

    /**
     * Reads a file's header.
     *
     * @param fileLines
     *            the whole file, one line per element
     * @return the header; never null
     * @throws IllegalArgumentException
     *             for a {@code Version=3} file whose {@code Type=} is neither {@code Ring} nor {@code DHD}
     */
    public static ShapeHeader read(final String[] fileLines)
    {
        int version = 0;
        String type = null;
        String name = null;
        for (int n = 0; n < fileLines.length; n++)
        {
            // A byte order mark must not hide the header (the rules then refuse the file for it).
            final String raw = (n == 0 && fileLines[n].startsWith("\uFEFF")) ? fileLines[n].substring(1) : fileLines[n];
            final String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#"))
            {
                continue;
            }
            final String setting = Stargate3DShape.normaliseSetting(line);
            if (version == 0 && setting.startsWith("Version="))
            {
                version = parseVersion(setting.substring("Version=".length()));
            }
            else if (type == null && setting.startsWith("Type="))
            {
                type = setting.substring("Type=".length()).trim();
            }
            else if (name == null && setting.startsWith("Name=") && setting.length() > "Name=".length())
            {
                name = setting.substring("Name=".length()).trim();
            }
        }
        return new ShapeHeader(version, kindOf(version, type), name);
    }

    private static int parseVersion(final String text)
    {
        try
        {
            return Integer.parseInt(text.trim());
        }
        catch (final NumberFormatException e)
        {
            return 0;
        }
    }

    private static ShapeKind kindOf(final int version, final String type)
    {
        if (version != V3)
        {
            return ShapeKind.LEGACY;
        }
        if (type == null || type.isEmpty() || "ring".equals(type.toLowerCase(Locale.ROOT)))
        {
            return ShapeKind.RING;
        }
        if ("dhd".equals(type.toLowerCase(Locale.ROOT)))
        {
            return ShapeKind.DHD;
        }
        throw new IllegalArgumentException("Type= must be Ring or DHD, not \"" + type + "\"");
    }

    /** @return true for a {@code Version=3} file, a ring or a DHD type */
    public boolean isV3()
    {
        return kind != ShapeKind.LEGACY;
    }
}
