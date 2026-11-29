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

import org.bukkit.Material;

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

    /** One cell: brackets round something, and nothing nested; the legacy readers' two patterns agree on it. */
    /** The longest file a version 3 shape may be, in lines (the deepest shipped shape is under 300). */
    public static final int MAX_LINES = 5_000;

    /** The most cells in a row (the widest shipped shape has 21). */
    public static final int MAX_ROW_CELLS = 512;

    /** The longest row, in characters. */
    private static final int MAX_ROW_CHARS = 8_192;

    private static final Pattern CELL = Pattern.compile("\\[([^\\[\\]]+)\\]");

    /**
     * Whether a line is a whole row: cells and nothing else, not even a trailing space. Read with a
     * loop, not a pattern that recurses once per cell, so a very long row cannot overflow the stack.
     */
    private static boolean isRow(final String raw)
    {
        final int n = raw.length();
        if (n == 0 || n > MAX_ROW_CHARS)
        {
            return false;
        }
        int cells = 0;
        int i = 0;
        while (i < n)
        {
            if (raw.charAt(i) != '[')
            {
                return false;
            }
            int j = i + 1;
            while (j < n && raw.charAt(j) != ']' && raw.charAt(j) != '[')
            {
                j++;
            }
            if (j >= n || raw.charAt(j) != ']' || j == i + 1)
            {
                return false;
            }
            cells++;
            i = j + 1;
        }
        return cells <= MAX_ROW_CELLS;
    }

    private static final Pattern LAYER_HEADER = Pattern.compile("Layer#(\\d+)=");

    /** Markers that belong to the DHD, and so may not appear in a ring. */
    private static final List<String> DHD_MARKERS = List.of("A", "D", "IA", "RA", "RD", "RS");

    /** Markers that belong to the ring, and so may not appear in a DHD type. */
    private static final List<String> RING_MARKERS = List.of("EP", "EM", "N", "P", "L", "W", "C", "DHD");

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

    /** One cell of one layer, ordered the way the file is read. */
    record CellKey(int layer, int row, int col) implements Comparable<CellKey>
    {
        @Override
        public int compareTo(final CellKey o)
        {
            return layer != o.layer ? Integer.compare(layer, o.layer)
                : row != o.row ? Integer.compare(row, o.row) : Integer.compare(col, o.col);
        }

        String where()
        {
            return "Layer#" + layer + " row " + (row + 1) + ", cell " + (col + 1);
        }
    }

    /**
     * The whole model a clean file describes, as the rules read it: every layer's rows, the grid
     * width, and each cell's markers. The models compare what they loaded with this, cell by cell, so
     * a reader that drifts from the rules becomes a rule-style error naming the first cell that differs
     * instead of a shape with a hole in it.
     *
     * @param rows
     *            rows in each layer, by layer number
     * @param width
     *            cells in each row
     * @param cells
     *            the markers of every cell that has any, in canonical form ({@code S}, {@code EP},
     *            {@code L#2}, ...; {@code I} is nothing)
     */
    record Expected(Map<Integer, Integer> rows, int width, Map<CellKey, Set<String>> cells) {}

    /**
     * What the rules read in a file.
     *
     * @param fileLines
     *            the file; meant for one that passed the rules
     * @return its model
     */
    static Expected expected(final String[] fileLines)
    {
        final Scan scan = scan(fileLines, new ArrayList<>());
        final Map<Integer, Integer> rows = new LinkedHashMap<>();
        scan.layerRows.forEach((name, count) -> rows.put(Integer.valueOf(name.substring("Layer#".length())), count));
        return new Expected(rows, scan.width, scan.cells);
    }

    /**
     * Where a test can stand between the loaded layers and the check, to prove the check is what
     * catches a reader that drifts. Identity in production.
     */
    static java.util.function.UnaryOperator<List<StargateShapeLayer>> loadedView = layers -> layers;

    /**
     * Compares the layers a model loaded with the file's model, cell by cell.
     *
     * @param fileLines
     *            the file, which passed the rules
     * @param layers
     *            what the model loaded, by layer number with null for an unused number
     * @throws IllegalArgumentException
     *             naming the first cell that differs, or the first layer that is missing or extra
     */
    static void requireModel(final String[] fileLines, final List<StargateShapeLayer> layers)
    {
        final String off = modelMismatch(fileLines, loadedView.apply(layers));
        if (off != null)
        {
            throw new IllegalArgumentException("the shape read does not match its file: " + off);
        }
    }

    /** Every {@code KEY=value} a file gives, once each (the rules refuse a repeat). */
    private static Map<String, String> settingsOf(final String[] fileLines)
    {
        final Map<String, String> values = new LinkedHashMap<>();
        for (final String raw : fileLines)
        {
            final String bare = raw.startsWith("\uFEFF") ? raw.substring(1) : raw;
            if (bare.startsWith("#") || bare.trim().startsWith("[") || bare.startsWith("Layer") || bare.equals("GateShape="))
            {
                continue;
            }
            final String setting = Stargate3DShape.normaliseSetting(bare);
            final int eq = setting.indexOf('=');
            if (eq > 0)
            {
                values.putIfAbsent(setting.substring(0, eq), setting.substring(eq + 1));
            }
        }
        return values;
    }

    /**
     * Compares every header value a loaded ring exposes with what its file says: ticks, materials, sound
     * scale, cost, material groups. A key the file does not give must leave the shape's own default.
     *
     * @return null if they agree, else the first value that differs
     */
    static String settingsMismatch(final String[] fileLines, final Stargate3DShape shape)
    {
        final Map<String, String> v = settingsOf(fileLines);
        final String name = ShapeHeader.read(fileLines).name();
        if (!java.util.Objects.equals(name, shape.getShapeName()))
        {
            return "Name=: the file says \"" + name + "\", the reader found \"" + shape.getShapeName() + "\"";
        }
        if (v.containsKey("LIGHT_TICKS") && shape.getShapeLightTicks() != Integer.parseInt(v.get("LIGHT_TICKS").trim()))
        {
            return "LIGHT_TICKS=: the file says " + v.get("LIGHT_TICKS") + ", the reader found " + shape.getShapeLightTicks();
        }
        if (v.containsKey("WOOSH_TICKS") && shape.getShapeWooshTicks() != Integer.parseInt(v.get("WOOSH_TICKS").trim()))
        {
            return "WOOSH_TICKS=: the file says " + v.get("WOOSH_TICKS") + ", the reader found " + shape.getShapeWooshTicks();
        }
        final String material = materialMismatch(v, shape);
        if (material != null)
        {
            return material;
        }
        final Expected expected = expected(fileLines);
        final double wantScale = v.containsKey("SOUND_SCALE") ? parseScale(v.get("SOUND_SCALE"))
            : expected.width() / (double) Stargate3DShape.STANDARD_WIDTH;
        if (Math.abs(shape.getShapeSoundScale() - wantScale) > 1e-9)
        {
            return "SOUND_SCALE=: the file says " + wantScale + ", the reader found " + shape.getShapeSoundScale();
        }
        final Double wantCost = v.containsKey("USE_COST") ? StargateShape.parseCost(v.get("USE_COST")) : null;
        if (!java.util.Objects.equals(wantCost, shape.getShapeUseCost()))
        {
            return "USE_COST=: the file says " + wantCost + ", the reader found " + shape.getShapeUseCost();
        }
        if (v.containsKey("MATERIAL_GROUPS"))
        {
            for (final String group : v.get("MATERIAL_GROUPS").split(","))
            {
                if (!group.trim().isEmpty() && !shape.acceptsMaterialGroup(group.trim()))
                {
                    return "MATERIAL_GROUPS=: the file names " + group.trim() + ", the reader does not accept it";
                }
            }
            if (shape.acceptsMaterialGroup("\u0000not-listed"))
            {
                return "MATERIAL_GROUPS=: the file restricts the groups, the reader does not";
            }
        }
        else if (!shape.acceptsMaterialGroup("\u0000not-listed"))
        {
            return "MATERIAL_GROUPS=: the file names none, the reader restricts them";
        }
        return null;
    }

    private static String materialMismatch(final Map<String, String> v, final Stargate3DShape shape)
    {
        final Object[][] each = {
            {"PORTAL_MATERIAL", shape.hasExplicitPortalMaterial(), shape.getShapePortalMaterial()},
            {"IRIS_MATERIAL", shape.hasExplicitIrisMaterial(), shape.getShapeIrisMaterial()},
            {"STARGATE_MATERIAL", shape.hasExplicitStructureMaterial(), shape.getShapeStructureMaterial()},
            {"ACTIVE_MATERIAL", shape.hasExplicitLightMaterial(), shape.getShapeLightMaterial()},
            {"SIGN_MATERIAL", shape.hasExplicitSignMaterial(), shape.getShapeSignMaterial()}};
        for (final Object[] row : each)
        {
            final String key = (String) row[0];
            if (v.containsKey(key))
            {
                if (!(Boolean) row[1] || row[2] != StargateShape.parseMaterialName(v.get(key)))
                {
                    return key + "=: the file says " + v.get(key) + ", the reader found " + row[2];
                }
            }
            else if ((Boolean) row[1])
            {
                return key + "=: the file gives none, but the reader has one";
            }
        }
        final Material chevron = v.containsKey("CHEVRON_MATERIAL") ? StargateShape.parseMaterialName(v.get("CHEVRON_MATERIAL")) : null;
        if (shape.getShapeChevronMaterial() != chevron)
        {
            return "CHEVRON_MATERIAL=: the file says " + chevron + ", the reader found " + shape.getShapeChevronMaterial();
        }
        return null;
    }

    /** @return null if the layers are exactly the file's model, else what differs first */
    static String modelMismatch(final String[] fileLines, final List<StargateShapeLayer> layers)
    {
        final Expected expected = expected(fileLines);
        final Map<CellKey, Set<String>> loaded = new java.util.TreeMap<>();
        for (int layerIdx = 0; layerIdx < layers.size(); layerIdx++)
        {
            final StargateShapeLayer layer = layers.get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            final Integer rows = expected.rows().get(layerIdx);
            if (rows == null)
            {
                return "Layer#" + layerIdx + " was loaded but the file has no such layer";
            }
            loadedCells(layer, layerIdx, rows, expected.width(), loaded);
        }
        for (final Integer number : expected.rows().keySet())
        {
            if (number >= layers.size() || layers.get(number) == null)
            {
                return "Layer#" + number + " is in the file but was not loaded";
            }
        }
        final java.util.TreeSet<CellKey> keys = new java.util.TreeSet<>(expected.cells().keySet());
        keys.addAll(loaded.keySet());
        for (final CellKey key : keys)
        {
            final Set<String> want = new java.util.TreeSet<>(expected.cells().getOrDefault(key, Set.of()));
            final Set<String> got = new java.util.TreeSet<>(loaded.getOrDefault(key, Set.of()));
            if (!want.equals(got))
            {
                return key.where() + ": the file says " + want + ", the reader found " + got;
            }
        }
        return null;
    }

    /** Reads a loaded layer back into cells: its row is the grid's height less one less its y, as the parser put it. */
    private static void loadedCells(final StargateShapeLayer layer, final int layerIdx, final int rows, final int width,
        final Map<CellKey, Set<String>> into)
    {
        final Set<String> lenient = new HashSet<>();
        for (final Integer[] p : layer.getLayerLenientChevronPositions())
        {
            lenient.add(p[1] + "," + p[2]);
        }
        for (final Integer[] p : layer.getLayerBlockPositions())
        {
            put(into, layerIdx, rows, width, p[1], p[2], "S");
        }
        for (final Integer[] p : layer.getLayerChevronPositions())
        {
            put(into, layerIdx, rows, width, p[1], p[2], "C");
            if (lenient.contains(p[1] + "," + p[2]))
            {
                put(into, layerIdx, rows, width, p[1], p[2], "S");
            }
        }
        for (final Integer[] p : layer.getLayerPortalPositions())
        {
            put(into, layerIdx, rows, width, p[1], p[2], "P");
        }
        single(into, layerIdx, rows, width, layer.getLayerNameSignPosition(), "N");
        single(into, layerIdx, rows, width, layer.getLayerPlayerExitPosition(), "EP");
        single(into, layerIdx, rows, width, layer.getLayerMinecartExitPosition(), "EM");
        single(into, layerIdx, rows, width, layer.getLayerActivationPosition(), "A");
        single(into, layerIdx, rows, width, layer.getLayerDialSignPosition(), "D");
        single(into, layerIdx, rows, width, layer.getLayerIrisActivationPosition(), "IA");
        single(into, layerIdx, rows, width, layer.getLayerRedstoneGateActivatedPosition(), "RA");
        single(into, layerIdx, rows, width, layer.getLayerRedstoneDialActivationPosition(), "RD");
        single(into, layerIdx, rows, width, layer.getLayerRedstoneSignActivationPosition(), "RS");
        single(into, layerIdx, rows, width, layer.getLayerDhdPosition(), "DHD");
        waves(into, layerIdx, rows, width, layer.getLayerLightPositions(), "L");
        waves(into, layerIdx, rows, width, layer.getLayerWooshPositions(), "W");
    }

    private static void waves(final Map<CellKey, Set<String>> into, final int layerIdx, final int rows, final int width,
        final List<List<Integer[]>> waves, final String letter)
    {
        for (int order = 0; order < waves.size(); order++)
        {
            if (waves.get(order) != null)
            {
                for (final Integer[] p : waves.get(order))
                {
                    put(into, layerIdx, rows, width, p[1], p[2], letter + "#" + order);
                }
            }
        }
    }

    private static void single(final Map<CellKey, Set<String>> into, final int layerIdx, final int rows, final int width,
        final int[] pos, final String token)
    {
        if (pos != null && pos.length == 3)
        {
            put(into, layerIdx, rows, width, pos[1], pos[2], token);
        }
    }

    private static void put(final Map<CellKey, Set<String>> into, final int layerIdx, final int rows, final int width,
        final int y, final int z, final String token)
    {
        into.computeIfAbsent(new CellKey(layerIdx, rows - 1 - y, width - 1 - z), k -> new java.util.TreeSet<>()).add(token);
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
        if (fileLines.length > MAX_LINES)
        {
            problems.add("the file has " + fileLines.length + " lines; at most " + MAX_LINES + " are read");
            return problems;
        }
        for (final String line : fileLines)
        {
            if (line.length() > MAX_ROW_CHARS)
            {
                problems.add("a line has " + line.length() + " characters; at most " + MAX_ROW_CHARS + " are read");
                return problems;
            }
        }
        if (fileLines.length > 0 && fileLines[0].startsWith("\uFEFF"))
        {
            problems.add("the file starts with a byte order mark; save it as UTF-8 without one");
        }
        if (header.name() == null)
        {
            problems.add("no Name= line");
        }
        checkNameLines(fileLines, problems);
        checkSettings(fileLines, header.kind(), problems);
        final Scan scan = scan(fileLines, problems);
        if (scan.layerRows.isEmpty())
        {
            problems.add("no Layer#N= with rows of cells");
        }
        checkLayerGaps(scan, problems);
        if (header.kind() == ShapeKind.RING)
        {
            checkGateShapeLine(fileLines, problems);
            checkRing(scan, problems);
            if (problems.isEmpty())
            {
                checkLoadedRing(fileLines, problems);
            }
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
        /** Every cell's markers in canonical form, as the reader should find them. */
        final Map<CellKey, Set<String>> cells = new LinkedHashMap<>();
        /** Cells in a row (the first row's count, which the legacy reader takes for them all). */
        int width = -1;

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
        int layerNo = -1;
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
                    if (isRow(raw))
                    {
                        width = scanRow(scan, raw, layer + " row " + row, width, layerNo, row - 1, problems);
                        scan.width = width;
                    }
                    else
                    {
                        problems.add(at + ": " + layer + " row " + row + " is not a row of cells: each cell is [markers] "
                            + "with something inside, with nothing else on the line, at most " + MAX_ROW_CELLS + " cells");
                    }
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
                final Matcher header = LAYER_HEADER.matcher(raw);
                if (header.matches())
                {
                    layer = "Layer#" + header.group(1);
                    layerNo = headerNumber(header.group(1));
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

    /** A layer's number, or -1 if it does not fit (which {@link #checkLayerNumber} reports). */
    private static int headerNumber(final String digits)
    {
        try
        {
            return Integer.parseInt(digits);
        }
        catch (final NumberFormatException e)
        {
            return -1;
        }
    }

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
            if (raw.contains("Name=") && raw.split("=").length < 2)
            {
                problems.add("\"" + raw.trim() + "\" gives no name (the legacy reader takes the text after the first =)");
            }
            if (Stargate3DShape.normaliseSetting(raw).startsWith("Name="))
            {
                continue;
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

    /** The most ticks a {@code LIGHT_TICKS=} or {@code WOOSH_TICKS=} may be (a proposal: about 83 minutes). */
    public static final int MAX_TICKS = 100_000;

    /** The settings a ring file may carry, matched exactly; the legacy reader matches by containment. */
    private static final Set<String> RING_KEYS = Set.of("Name", "Version", "Type", "LIGHT_TICKS", "WOOSH_TICKS",
        "REDSTONE_ACTIVATED", "MATERIAL_GROUPS", "SOUND_SCALE", "USE_COST", "PORTAL_MATERIAL", "IRIS_MATERIAL",
        "STARGATE_MATERIAL", "ACTIVE_MATERIAL", "CHEVRON_MATERIAL", "SIGN_MATERIAL");

    /** The settings a DHD type file may carry. */
    private static final Set<String> DHD_KEYS = Set.of("Name", "Version", "Type", "RANGE");

    private static final List<String> MATERIAL_KEYS = List.of("PORTAL_MATERIAL", "IRIS_MATERIAL", "STARGATE_MATERIAL",
        "ACTIVE_MATERIAL", "CHEVRON_MATERIAL", "SIGN_MATERIAL");

    /** The largest {@code SOUND_SCALE=} (a proposal; 1.0 is {@code Standard}). */
    public static final double MAX_SOUND_SCALE = 1_000.0;

    /**
     * Every line outside the layers is a known {@code KEY=value} of its kind, once, with a value the
     * loader would take as written: a number where a number is wanted, a material the server knows
     * (the loader silently defaults one it does not, and {@code minecraft:stone} is one), {@code TRUE} or
     * {@code FALSE}. Anything else is a rule message, so nothing in a header is quietly dropped or changed.
     */
    private static void checkSettings(final String[] fileLines, final ShapeKind kind, final List<String> problems)
    {
        final Set<String> known = kind == ShapeKind.RING ? RING_KEYS : DHD_KEYS;
        final Map<String, Integer> seen = new LinkedHashMap<>();
        for (final String raw : fileLines)
        {
            final String bare = raw.startsWith("\uFEFF") ? raw.substring(1) : raw;
            if (bare.startsWith("#") || bare.trim().isEmpty() || bare.trim().startsWith("[") || bare.startsWith("Layer")
                || bare.equals("GateShape="))
            {
                continue;
            }
            final String setting = Stargate3DShape.normaliseSetting(bare);
            final int eq = setting.indexOf('=');
            if (eq <= 0)
            {
                problems.add("\"" + bare.trim() + "\" is not a setting; write KEY=value, or start a comment with #");
                continue;
            }
            final String key = setting.substring(0, eq);
            final String value = setting.substring(eq + 1);
            if (!known.contains(key))
            {
                final String spelt = known.stream().filter(k -> k.equalsIgnoreCase(key)).findFirst().orElse(null);
                problems.add(spelt != null
                    ? "\"" + key + "=\" is not read: keys are case-sensitive, write " + spelt + "="
                    : "unknown setting \"" + key + "=\" in a " + (kind == ShapeKind.RING ? "ring" : "DHD type")
                        + " (known: " + new java.util.TreeSet<>(known) + ")");
                continue;
            }
            seen.merge(key, 1, Integer::sum);
            if (value.contains("="))
            {
                problems.add(key + "= has a second = in its value");
            }
            checkValue(key, value, problems);
        }
        seen.forEach((key, count) ->
        {
            if (count > 1 && !"Name".equals(key))
            {
                problems.add("more than one " + key + "= line (found " + count + ")");
            }
        });
    }

    private static void checkValue(final String key, final String value, final List<String> problems)
    {
        if ("LIGHT_TICKS".equals(key) || "WOOSH_TICKS".equals(key))
        {
            if (parseTicks(value) < 0)
            {
                problems.add(key + "= must be a whole number from 0 to " + MAX_TICKS + ", not \"" + value + "\"");
            }
        }
        else if (MATERIAL_KEYS.contains(key))
        {
            if (!isPlaceable(StargateShape.parseMaterialName(value)))
            {
                problems.add(key + "= names no block this server knows (\"" + value + "\"); write the plain name of a block, such as OBSIDIAN");
            }
        }
        else if ("SOUND_SCALE".equals(key))
        {
            final double scale = parseScale(value);
            if (!(scale > 0 && scale <= MAX_SOUND_SCALE))
            {
                problems.add("SOUND_SCALE= must be a number above 0 and at most " + MAX_SOUND_SCALE + ", not \"" + value + "\"");
            }
        }
        else if ("USE_COST".equals(key))
        {
            final Double cost = StargateShape.parseCost(value);
            if (cost == null || !Double.isFinite(cost) || cost > MAX_COST)
            {
                problems.add("USE_COST= must be a plain amount from 0 to " + (long) MAX_COST + ", not \"" + value + "\"");
            }
        }
        else if ("REDSTONE_ACTIVATED".equals(key))
        {
            if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value))
            {
                problems.add("REDSTONE_ACTIVATED= must be TRUE or FALSE, not \"" + value + "\"");
            }
        }
        else if ("MATERIAL_GROUPS".equals(key) && java.util.Arrays.stream(value.split(",")).allMatch(g -> g.trim().isEmpty()))
        {
            problems.add("MATERIAL_GROUPS= names no group");
        }
    }

    /** The largest {@code USE_COST=} (a proposal). */
    public static final double MAX_COST = 1_000_000_000.0;

    /** A block a gate can be built of: not legacy, and a block at all (the plain names of this server's own materials). */
    private static boolean isPlaceable(final Material material)
    {
        if (material == null)
        {
            return false;
        }
        try
        {
            return !material.isLegacy() && material.isBlock();
        }
        catch (final RuntimeException | LinkageError unreadable)
        {
            return !material.name().startsWith("LEGACY_");
        }
    }

    private static double parseScale(final String text)
    {
        try
        {
            final double scale = Double.parseDouble(text.trim());
            return Double.isFinite(scale) ? scale : -1;
        }
        catch (final NumberFormatException e)
        {
            return -1;
        }
    }

    private static int parseTicks(final String text)
    {
        try
        {
            final int ticks = Integer.parseInt(text.trim());
            return ticks >= 0 && ticks <= MAX_TICKS ? ticks : -1;
        }
        catch (final NumberFormatException e)
        {
            return -1;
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
        final int layerNo, final int rowIndex, final List<String> problems)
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
            final Set<String> tokens = tokensOf(cells.group(1));
            if (!tokens.isEmpty())
            {
                scan.cells.put(new CellKey(layerNo, rowIndex, count - 1), tokens);
            }
        }
        if (width >= 0 && count != width)
        {
            problems.add(where + " has " + count + " cells, expected " + width);
            return width;
        }
        return count;
    }

    /**
     * A cell's markers in the form a loaded layer reports them: upper-cased, a wave as {@code L#n} with
     * its number (1 if none), {@code I} dropped. A token that is not a marker is left out; it is reported
     * elsewhere.
     */
    private static Set<String> tokensOf(final String cell)
    {
        final Set<String> tokens = new java.util.TreeSet<>();
        for (final String mod : cell.split(":"))
        {
            if (WAVE.matcher(mod).matches())
            {
                final String letter = mod.substring(0, 1).toUpperCase(Locale.ROOT);
                tokens.add(letter + "#" + (mod.contains("#") ? Integer.parseInt(mod.split("#")[1]) : 1));
            }
            else if (KNOWN_MARKERS.contains(mod.toUpperCase(Locale.ROOT)) && !"I".equalsIgnoreCase(mod))
            {
                tokens.add(mod.toUpperCase(Locale.ROOT));
            }
        }
        return tokens;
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

    /**
     * What can only be seen on the parsed ring (a gap between layers, wave numbers with a hole, a name sign
     * whose holder is blocked), so the validator and the load say the same thing.
     */
    private static void checkLoadedRing(final String[] fileLines, final List<String> problems)
    {
        try
        {
            final String[] ended = java.util.Arrays.copyOf(fileLines, fileLines.length + 1);
            ended[fileLines.length] = "";
            final Stargate3DShape shape = new Stargate3DShape(ended);
            problems.addAll(com.wormhole_xtreme.wormhole.logic.ShapeFileValidator.checkLayerGaps(shape));
            problems.addAll(com.wormhole_xtreme.wormhole.logic.ShapeFileValidator.checkOrderSequencing(shape));
            problems.addAll(com.wormhole_xtreme.wormhole.logic.ShapeFileValidator.checkNameSignPlacement(shape));
        }
        catch (final RuntimeException | StackOverflowError e)
        {
            problems.add("the ring cannot be read: " + e.getMessage());
        }
    }

    /** Layers are numbered 1 to n with none missing, in a DHD type as in a ring. */
    private static void checkLayerGaps(final Scan scan, final List<String> problems)
    {
        final java.util.TreeSet<Integer> numbers = new java.util.TreeSet<>();
        for (final String name : scan.layerRows.keySet())
        {
            final int number = headerNumber(name.substring("Layer#".length()));
            if (number >= 1)
            {
                numbers.add(number);
            }
        }
        for (int expected = 1; !numbers.isEmpty() && expected < numbers.last(); expected++)
        {
            if (!numbers.contains(expected))
            {
                problems.add("Layer#" + expected + " is missing: layers run from 1 to " + numbers.last() + " with none skipped");
                return;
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
