package com.wormhole_xtreme.wormhole.model;

import java.util.ArrayList;
import java.util.HashSet;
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

    /** The highest {@code Layer#N} a version 3 file may use (a proposal; the deepest shipped shape has 15). */
    public static final int MAX_LAYER = 32;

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
     * What a clean file says it holds, as the rules counted it: the number of layers and how many
     * cells carry each marker. The models compare what they loaded with this, so a reader that
     * drifts from the rules becomes a rule-style error instead of a shape with a hole in it.
     *
     * @param layers
     *            how many {@code Layer#N=} blocks
     * @param markers
     *            cells per marker, upper-cased, wave numbers dropped
     */
    record Expected(int layers, Map<String, Integer> markers)
    {
        int count(final String marker)
        {
            return markers.getOrDefault(marker, 0);
        }
    }

    /** @return what the rules counted in a file (call on a file that passed them) */
    static Expected expected(final String[] fileLines)
    {
        final Scan scan = scan(fileLines, new ArrayList<>());
        return new Expected(scan.layerRows.size(), scan.counts);
    }

    /**
     * Turns a mismatch between a loaded shape and {@link #expected} into the exception a rule would give.
     *
     * @param loaded
     *            what the model found, marker by upper-cased name
     * @param layers
     *            how many layers the model holds
     */
    static void requireMatches(final String[] fileLines, final int layers, final Map<String, Integer> loaded)
    {
        final Expected expected = expected(fileLines);
        final List<String> off = new ArrayList<>();
        if (expected.layers() != layers)
        {
            off.add("the file has " + expected.layers() + " layers, the reader found " + layers);
        }
        for (final Map.Entry<String, Integer> e : loaded.entrySet())
        {
            if (expected.count(e.getKey()) != e.getValue())
            {
                off.add(e.getKey() + ": the file has " + expected.count(e.getKey()) + ", the reader found " + e.getValue());
            }
        }
        if (!off.isEmpty())
        {
            throw new IllegalArgumentException("the shape read does not match its file (" + String.join("; ", off) + ")");
        }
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
        checkKeyCase(fileLines, problems);
        checkNameLines(fileLines, problems);
        final Scan scan = scan(fileLines, problems);
        if (scan.layerRows.isEmpty())
        {
            problems.add("no Layer#N= with rows of cells");
        }
        if (header.kind() == ShapeKind.RING)
        {
            checkGateShapeLine(fileLines, problems);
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
        final Set<Integer> numbers = new HashSet<>();
        String layer = null;
        boolean open = false;
        int row = 0;
        int width = -1;
        int firstLayerRows = -1;
        for (int n = 0; n < fileLines.length; n++)
        {
            final String raw = fileLines[n];
            final String line = raw.trim();
            final String at = "line " + (n + 1);
            if (raw.startsWith("["))
            {
                if (open)
                {
                    row++;
                    width = scanRow(scan, line, layer + " row " + row, width, problems);
                }
                else
                {
                    problems.add(at + ": a row of cells outside a layer; rows must follow their Layer#N= line directly");
                }
            }
            else if (line.startsWith("["))
            {
                problems.add(at + ": a row of cells must start in the first column");
            }
            else if (line.startsWith("Layer") && !raw.startsWith("Layer"))
            {
                problems.add(at + ": a Layer#N= header must start in the first column");
            }
            else if (raw.startsWith("Layer"))
            {
                if (open)
                {
                    if (row > 0)
                    {
                        problems.add(at + ": " + LINE_AFTER_ROWS);
                    }
                    firstLayerRows = closeLayer(scan, layer, row, firstLayerRows, problems);
                }
                final Matcher header = LAYER_HEADER.matcher(line);
                if (header.matches())
                {
                    layer = "Layer#" + header.group(1);
                    checkLayerNumber(header.group(1), numbers, at, problems);
                    open = true;
                    row = 0;
                }
                else
                {
                    problems.add(at + ": \"" + line + "\" is not a layer header; write Layer#N=");
                    open = false;
                }
            }
            else if (open)
            {
                if (raw.startsWith("#"))
                {
                    problems.add(at + ": a comment inside " + layer + "; put it before the Layer#N= line or after a blank line");
                }
                else
                {
                    if (!line.isEmpty() && row > 0)
                    {
                        problems.add(at + ": " + LINE_AFTER_ROWS);
                    }
                    firstLayerRows = closeLayer(scan, layer, row, firstLayerRows, problems);
                    open = false;
                }
            }
        }
        if (open)
        {
            closeLayer(scan, layer, row, firstLayerRows, problems);
        }
        return scan;
    }

    /** The legacy layer reader steps over the line that ends a layer, so that line has to say nothing. */
    private static final String LINE_AFTER_ROWS =
        "the line after a layer's last row must be blank (the reader skips it, and what it says is lost)";

    private static void checkLayerNumber(final String digits, final Set<Integer> numbers, final String at,
        final List<String> problems)
    {
        int number = -1;
        try
        {
            number = Integer.parseInt(digits);
        }
        catch (final NumberFormatException e)
        {
            // Left at -1: out of range.
        }
        if (number < 1 || number > MAX_LAYER)
        {
            problems.add(at + ": Layer#" + digits + "= is out of range; layers are numbered 1 to " + MAX_LAYER);
        }
        else if (!numbers.add(number))
        {
            problems.add(at + ": Layer#" + number + "= appears more than once");
        }
    }

    /** Keys a version 3 header reads, which like every key in a shape file are case-sensitive. */
    private static final List<String> HEADER_KEYS = List.of("Name", "Version", "Type", "RANGE", "GateShape");

    private static void checkKeyCase(final String[] fileLines, final List<String> problems)
    {
        for (final String raw : fileLines)
        {
            if (raw.startsWith("#") || raw.trim().startsWith("["))
            {
                continue;
            }
            final String setting = Stargate3DShape.normaliseSetting(raw);
            final int eq = setting.indexOf('=');
            if (eq > 0)
            {
                final String key = setting.substring(0, eq);
                for (final String known : HEADER_KEYS)
                {
                    if (known.equalsIgnoreCase(key) && !known.equals(key))
                    {
                        problems.add("\"" + key + "=\" is not read: keys are case-sensitive, write " + known + "=");
                    }
                }
            }
        }
    }

    /** One {@code Name=} line, and no other line that merely contains the text (the legacy reader would take it). */
    private static void checkNameLines(final String[] fileLines, final List<String> problems)
    {
        int names = 0;
        for (final String raw : fileLines)
        {
            if (raw.startsWith("#") || raw.startsWith("["))
            {
                continue;
            }
            if (Stargate3DShape.normaliseSetting(raw).startsWith("Name="))
            {
                names++;
            }
            else if (raw.contains("Name="))
            {
                problems.add("\"" + raw.trim() + "\" contains Name= but is not the Name= line");
            }
        }
        if (names > 1)
        {
            problems.add("more than one Name= line (found " + names + ")");
        }
    }

    /** A ring's grid is measured from a line that reads exactly {@code GateShape=}, ahead of the layers. */
    private static void checkGateShapeLine(final String[] fileLines, final List<String> problems)
    {
        int gateShape = -1;
        int firstLayer = -1;
        for (int i = 0; i < fileLines.length; i++)
        {
            if (fileLines[i].equals("GateShape="))
            {
                if (gateShape >= 0)
                {
                    problems.add("more than one GateShape= line");
                }
                else
                {
                    gateShape = i;
                }
            }
            if (firstLayer < 0 && fileLines[i].startsWith("Layer"))
            {
                firstLayer = i;
            }
        }
        if (gateShape < 0)
        {
            problems.add("no GateShape= line; a ring needs one, reading exactly GateShape= with nothing after the =");
        }
        else if (firstLayer >= 0 && gateShape > firstLayer)
        {
            problems.add("GateShape= comes after the first layer; it must come before Layer#1=");
        }
    }

    private static int closeLayer(final Scan scan, final String layer, final int rows, final int firstLayerRows,
        final List<String> problems)
    {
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
            final List<String> markers = markersOf(cells.group(1), where + ", cell " + count, problems);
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

    /** The markers a cell may carry; anything else is refused in version 3 rather than silently ignored. */
    private static final Set<String> KNOWN_MARKERS = Set.of("S", "I", "P", "C", "N", "EP", "EM", "A", "D", "IA",
        "RA", "RD", "RS", "DHD");

    /** {@code L} and {@code W} take an optional wave number, and only they do. */
    private static final Pattern WAVE = Pattern.compile("[LlWw](#\\d{1,4})?");

    /**
     * A cell's markers, upper-cased, read the way {@link StargateShapeLayer} reads them: split on
     * {@code :} and compared exactly, with no trimming. A token it would not recognise is reported.
     */
    private static List<String> markersOf(final String cell, final String where, final List<String> problems)
    {
        final List<String> markers = new ArrayList<>();
        for (final String mod : cell.split(":"))
        {
            if (WAVE.matcher(mod).matches())
            {
                markers.add(mod.substring(0, 1).toUpperCase(Locale.ROOT));
            }
            else if (KNOWN_MARKERS.contains(mod.toUpperCase(Locale.ROOT)))
            {
                markers.add(mod.toUpperCase(Locale.ROOT));
            }
            else
            {
                problems.add(where + ": unknown marker \"" + mod + "\"");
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
        if (scan.count("EP") == 0)
        {
            problems.add("a ring needs one :EP, where players arrive");
        }
        for (final String once : List.of("EP", "EM", "N"))
        {
            if (scan.count(once) > 1)
            {
                problems.add("more than one :" + once + " (found " + scan.count(once) + "); a ring has at most one");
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
