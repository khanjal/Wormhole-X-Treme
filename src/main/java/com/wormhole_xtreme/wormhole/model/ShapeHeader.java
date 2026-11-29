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
            // The first line that starts exactly "Version=" decides, as the legacy factory reads "Version=2": a
            // spaced or indented line is not one, and a long line is never a header (and is never scanned, which
            // is what keeps a huge line of spaces from costing seconds).
            if (raw.length() > MAX_HEADER_LINE)
            {
                continue;
            }
            if (version == 0 && raw.startsWith("Version="))
            {
                version = parseVersion(valueOf(raw, "Version="));
            }
            else if (type == null && raw.startsWith("Type="))
            {
                type = valueOf(raw, "Type=");
            }
            else if (name == null && raw.startsWith(NAME_KEY) && raw.length() > NAME_KEY.length())
            {
                name = valueOf(raw, NAME_KEY);
            }
        }
        return new ShapeHeader(version, kindOf(version, type), name);
    }

    private static final String NAME_KEY = "Name=";

    /** The longest line the header is read from; a name, a version and a type are short. */
    static final int MAX_HEADER_LINE = 1_024;

    /** What follows the key, without a trailing {@code ;} or spaces, as the settings are written. */
    private static String valueOf(final String raw, final String key)
    {
        String value = raw.substring(key.length()).trim();
        if (value.endsWith(";"))
        {
            value = value.substring(0, value.length() - 1).trim();
        }
        return value;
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
