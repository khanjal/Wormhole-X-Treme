package com.wormhole_xtreme.wormhole.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The grammar rules of a {@code Version=3} shape file, checked on the file's text.
 *
 * <p>One list of rules, read by the ring and DHD models (which refuse a file that breaks one) and
 * by {@code ShapeFileValidator} (which reports all of them). It looks at cells and settings only, so
 * it needs no plugin instance and says what is wrong in the order the file is written.
 *
 * <p>A ring describes the ring: it may not carry the DHD's markers, and may carry one optional
 * {@code :DHD}, the spot the preview and the build guide stand a DHD at. A DHD type holds the DHD's
 * cells and nothing of the ring's: one {@code :A}, optionally {@code :D}, {@code :IA} and the three
 * redstone cells.
 */
public final class ShapeV3Rules
{
    /** The hard ceiling on a DHD type's {@code RANGE=}, in blocks (plan #46, "Near"; a proposal). */
    public static final int MAX_RANGE = 32;

    private static final Pattern CELL = Pattern.compile("\\[(.+?)\\]");
    private static final Pattern LAYER_HEADER = Pattern.compile("Layer#(\\d+)=");

    /** Markers that belong to the DHD, and so may not appear in a ring. */
    private static final List<String> DHD_MARKERS = List.of("A", "D", "IA", "RA", "RD", "RS");

    /** Markers that belong to the ring, and so may not appear in a DHD type. */
    private static final List<String> RING_MARKERS = List.of("EP", "EM", "N", "P", "L", "W", "DHD");

    /** Of the DHD's markers, the three that name a block something hangs from. */
    private static final Set<String> HOLDER_MARKERS = Set.of("A", "D", "IA");

    private static final Set<String> REDSTONE_MARKERS = Set.of("RA", "RD", "RS");

    private ShapeV3Rules() {}

    /**
     * Every rule a file breaks, whatever its version.
     *
     * @param fileLines
     *            the whole file
     * @return the problems, empty for a legacy file (not judged here) and for a clean v3 file
     */
    public static List<String> problems(final String[] fileLines)
    {
        final ShapeHeader header;
        try
        {
            header = ShapeHeader.read(fileLines);
        }
        catch (final IllegalArgumentException e)
        {
            return List.of(e.getMessage());
        }
        return header.kind() == ShapeKind.LEGACY
            ? List.of()
            : problems(fileLines, header);
    }

    /**
     * Returns the lines if they break no rule for this kind, so a constructor can take them in one go.
     *
     * @param kind
     *            {@link ShapeKind#RING} or {@link ShapeKind#DHD}
     * @return the same array
     * @throws IllegalArgumentException
     *             naming every rule broken, or if the header says the file is not of this kind
     */
    static String[] requireValid(final String[] fileLines, final ShapeKind kind)
    {
        final ShapeHeader header = ShapeHeader.read(fileLines);
        if (header.kind() != kind)
        {
            throw new IllegalArgumentException("not a Version=3 " + kind + " file (Version=" + header.version()
                + ", kind " + header.kind() + ")");
        }
        final List<String> found = problems(fileLines, header);
        if (!found.isEmpty())
        {
            throw new IllegalArgumentException(String.join("; ", found));
        }
        return fileLines;
    }

    private static List<String> problems(final String[] fileLines, final ShapeHeader header)
    {
        final List<String> problems = new ArrayList<>();
        if (header.name() == null)
        {
            problems.add("no Name= line");
        }
        final Scan scan = scan(fileLines, problems);
        if (scan.layerRows.isEmpty())
        {
            problems.add("no Layer#N= with rows of cells");
        }
        if (header.kind() == ShapeKind.RING)
        {
            checkRing(scan, problems);
        }
        else
        {
            checkDhd(scan, problems);
            checkRange(fileLines, problems);
        }
        return problems;
    }

    /** What one pass over the file's cells found. */
    private static final class Scan
    {
        /** Rows in each layer, in file order. */
        final Map<String, Integer> layerRows = new LinkedHashMap<>();
        /** How many cells carry each marker (upper-cased, wave number dropped). */
        final Map<String, Integer> counts = new LinkedHashMap<>();
        /** Where a cell breaks a rule about sharing. */
        final List<String> sharing = new ArrayList<>();

        int count(final String marker)
        {
            return counts.getOrDefault(marker, 0);
        }
    }

    private static Scan scan(final String[] fileLines, final List<String> problems)
    {
        final Scan scan = new Scan();
        String layer = null;
        int row = 0;
        int width = -1;
        int firstLayerRows = -1;
        for (final String raw : fileLines)
        {
            final String line = raw.trim();
            if (line.startsWith("#"))
            {
                continue;
            }
            final Matcher header = LAYER_HEADER.matcher(line);
            if (header.matches())
            {
                firstLayerRows = closeLayer(scan, layer, row, firstLayerRows, problems);
                layer = "Layer#" + header.group(1);
                row = 0;
            }
            else if (line.startsWith("[") && layer != null)
            {
                row++;
                width = scanRow(scan, line, layer + " row " + row, width, problems);
            }
        }
        closeLayer(scan, layer, row, firstLayerRows, problems);
        return scan;
    }

    private static int closeLayer(final Scan scan, final String layer, final int rows, final int firstLayerRows,
        final List<String> problems)
    {
        if (layer == null)
        {
            return firstLayerRows;
        }
        scan.layerRows.put(layer, rows);
        if (rows == 0)
        {
            problems.add(layer + " has no rows of cells");
            return firstLayerRows;
        }
        if (firstLayerRows >= 0 && rows != firstLayerRows)
        {
            problems.add(layer + " has " + rows + " rows, the first layer has " + firstLayerRows);
        }
        return firstLayerRows < 0 ? rows : firstLayerRows;
    }

    private static int scanRow(final Scan scan, final String line, final String where, final int width,
        final List<String> problems)
    {
        final Matcher cells = CELL.matcher(line);
        int count = 0;
        while (cells.find())
        {
            count++;
            final List<String> markers = markersOf(cells.group(1));
            for (final String marker : markers)
            {
                scan.counts.merge(marker, 1, Integer::sum);
            }
            checkSharing(markers, where + ", cell " + count, scan.sharing);
        }
        if (width >= 0 && count != width)
        {
            problems.add(where + " has " + count + " cells, expected " + width);
            return width;
        }
        return count;
    }

    /** A cell's markers, upper-cased, with a wave number ({@code L#2}) dropped. */
    private static List<String> markersOf(final String cell)
    {
        final List<String> markers = new ArrayList<>();
        for (final String mod : cell.split(":"))
        {
            final String base = mod.split("#")[0].trim().toUpperCase(Locale.ROOT);
            if (!base.isEmpty())
            {
                markers.add(base);
            }
        }
        return markers;
    }

    private static void checkSharing(final List<String> markers, final String where, final List<String> out)
    {
        final long holders = markers.stream().filter(HOLDER_MARKERS::contains).count();
        if (holders > 1)
        {
            out.add(where + " puts more than one of :A, :D and :IA on one block");
        }
        for (final String marker : markers)
        {
            if (REDSTONE_MARKERS.contains(marker) && markers.size() > 1)
            {
                out.add(where + ": [" + marker + "] must be a cell of its own, not shared with another marker");
            }
        }
    }

    private static void checkRing(final Scan scan, final List<String> problems)
    {
        for (final String marker : DHD_MARKERS)
        {
            if (scan.count(marker) > 0)
            {
                problems.add(display(marker) + " belongs to a DHD type, not a ring (found " + scan.count(marker)
                    + "); a ring file describes the ring only");
            }
        }
        if (scan.count("DHD") > 1)
        {
            problems.add("more than one :DHD (found " + scan.count("DHD") + "); a ring has at most one");
        }
    }

    private static void checkDhd(final Scan scan, final List<String> problems)
    {
        for (final String marker : RING_MARKERS)
        {
            if (scan.count(marker) > 0)
            {
                problems.add(display(marker) + " is a ring marker and means nothing in a DHD type");
            }
        }
        if (scan.count("A") == 0)
        {
            problems.add("a DHD type needs one :A, the block the button hangs on");
        }
        for (final String marker : DHD_MARKERS)
        {
            if (scan.count(marker) > 1)
            {
                problems.add("more than one " + display(marker) + " (found " + scan.count(marker) + "); a DHD type has at most one");
            }
        }
        for (final String redstone : List.of("RD", "RS"))
        {
            if (scan.count(redstone) > 0 && scan.count("D") == 0)
            {
                problems.add(display(redstone) + " needs a :D: it acts on the dial sign");
            }
        }
        problems.addAll(scan.sharing);
    }

    private static void checkRange(final String[] fileLines, final List<String> problems)
    {
        for (final String raw : fileLines)
        {
            final String line = raw.trim();
            if (line.startsWith("#"))
            {
                continue;
            }
            final String setting = Stargate3DShape.normaliseSetting(line);
            if (setting.startsWith("RANGE=") && parseRange(setting.substring("RANGE=".length())) < 0)
            {
                problems.add("RANGE= must be a whole number from 1 to " + MAX_RANGE);
            }
        }
    }

    /**
     * Reads a {@code RANGE=} value.
     *
     * @return the range in blocks, or -1 if it is not a whole number from 1 to {@link #MAX_RANGE}
     */
    static int parseRange(final String text)
    {
        try
        {
            final int range = Integer.parseInt(text.trim());
            return range >= 1 && range <= MAX_RANGE ? range : -1;
        }
        catch (final NumberFormatException e)
        {
            return -1;
        }
    }

    private static String display(final String marker)
    {
        return REDSTONE_MARKERS.contains(marker) ? "[" + marker + "]" : ":" + marker;
    }
}
