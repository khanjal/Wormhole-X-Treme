package com.wormhole_xtreme.wormhole.logic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.wormhole_xtreme.wormhole.model.DhdShape;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.ShapeHeader;
import com.wormhole_xtreme.wormhole.model.ShapeKind;
import com.wormhole_xtreme.wormhole.model.ShapeV3Rules;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;
import com.wormhole_xtreme.wormhole.model.StargateShape;
import com.wormhole_xtreme.wormhole.model.StargateShapeLayer;

/**
 * Checks a {@code .shape} file for the problems that {@link StargateShapeFactory} does not
 * itself catch, so a shape author gets a full list of what is wrong rather than a stack trace
 * for the first thing the parser happened to trip over -- or, worse for the row-width and
 * layer-gap checks below, nothing at all.
 *
 * <p>{@link Stargate3DShape} derives one width and height from {@code Layer#1} and trusts
 * every later row and layer number to match it. A row one cell short of that width does not
 * throw; it just shifts every column after the gap. A skipped {@code Layer#N=} does not throw
 * either; it leaves a {@code null} in the middle of the layer array, a silent dead gap in the
 * woosh recession. Both mistakes shipped in this project's own gate shapes before being caught
 * by hand -- this exists so the next one is caught by running a command instead.
 *
 * <p>Pure with respect to Bukkit except for the material lookups in
 * {@link StargateShape#parseMaterialName}, which need no live server to call -- everything
 * else here operates on plain file lines and the already-parsed shape object, the same split
 * this project's other shape-parsing tests already rely on.
 */
public final class ShapeFileValidator
{
    private static final Pattern CELL = Pattern.compile("\\[(.+?)\\]");
    private static final Pattern LAYER_HEADER = Pattern.compile("Layer#(\\d+)=");
    private static final Pattern MATERIAL_LINE = Pattern.compile(
        "^(PORTAL_MATERIAL|IRIS_MATERIAL|STARGATE_MATERIAL|ACTIVE_MATERIAL|CHEVRON_MATERIAL)=(.+)$");

    private ShapeFileValidator() {}

    /** The outcome of validating one shape file. */
    public static final class Result
    {
        private final boolean parsed;
        private final String shapeName;
        private final List<String> problems;

        private Result(final boolean parsed, final String shapeName, final List<String> problems)
        {
            this.parsed = parsed;
            this.shapeName = shapeName;
            this.problems = problems;
        }

        /** @return true if the file parsed and every check below found nothing wrong */
        public boolean isValid()
        {
            return parsed && problems.isEmpty();
        }

        /** @return true if {@link StargateShapeFactory#createShapeFromFile} did not throw */
        public boolean isParsed()
        {
            return parsed;
        }

        /** @return the shape's declared name, or null if it never parsed far enough to have one */
        public String getShapeName()
        {
            return shapeName;
        }

        /** @return every problem found, empty if none; never null */
        public List<String> getProblems()
        {
            return problems;
        }

        /**
         * A result for when the file itself could not even be read -- missing, unreadable,
         * whatever the reason -- so a caller with no lines to hand {@link #validate} still has
         * one {@link Result} type to report through.
         *
         * @param reason what went wrong, already worded for display
         * @return an invalid, unparsed result carrying just that one problem
         */
        public static Result unreadable(final String reason)
        {
            return new Result(false, null, Collections.singletonList(reason));
        }
    }

    /**
     * Validates one shape file's lines.
     *
     * @param fileLines
     *            the file, one line per element, the same input {@link StargateShapeFactory}
     *            itself takes
     * @return what was wrong, if anything
     */
    public static Result validate(final String[] fileLines)
    {
        final ShapeHeader header;
        try
        {
            header = ShapeHeader.read(fileLines);
        }
        catch (final IllegalArgumentException e)
        {
            return new Result(false, null, new ArrayList<>(List.of(e.getMessage())));
        }
        if (header.isV3())
        {
            return validateV3(fileLines, header);
        }
        final List<String> problems = new ArrayList<>();
        problems.addAll(checkRowWidths(fileLines));
        problems.addAll(checkMaterialsResolve(fileLines));
        problems.addAll(checkSingletonMarkerCounts(fileLines));

        final StargateShape shape;
        try
        {
            shape = StargateShapeFactory.createShapeFromFile(fileLines);
        }
        catch (final RuntimeException e)
        {
            problems.add(0, "Failed to parse: " + e.getMessage());
            return new Result(false, null, problems);
        }

        // The 3D constructor already refuses to parse without an :EP; the 2D one does not,
        // so this only ever fires for that path -- but it costs nothing to check either way.
        if (shape.getShapeEnterPosition().length != 3)
        {
            problems.add("no :EP block -- there is nowhere for a player to arrive");
        }

        if (shape instanceof Stargate3DShape shape3d)
        {
            problems.addAll(checkLayerGaps(shape3d));
            problems.addAll(checkOrderSequencing(shape3d));
            problems.addAll(checkRedstonePlacement(shape3d));
            problems.addAll(checkNameSignPlacement(shape3d));
        }

        return new Result(true, shape.getShapeName(), problems);
    }

    /**
     * Validates a {@code Version=3} file: the grammar rules of {@link ShapeV3Rules}, then, once those
     * hold, the checks of a ring or the parse of a DHD type.
     */
    private static Result validateV3(final String[] fileLines, final ShapeHeader header)
    {
        final List<String> problems = new ArrayList<>();
        try
        {
            // Everything a ring or DHD type may not be, text and shape alike, is in the rules, which the
            // models run too: what is reported here is exactly what stops the load.
            problems.addAll(ShapeV3Rules.problems(fileLines));
        }
        catch (final RuntimeException | StackOverflowError e)
        {
            problems.add("could not be checked: " + e);
            return new Result(false, header.name(), problems);
        }
        if (!problems.isEmpty())
        {
            return new Result(true, header.name(), problems);
        }
        try
        {
            if (header.kind() == ShapeKind.RING)
            {
                new RingShape(fileLines);
            }
            else
            {
                new DhdShape(fileLines);
            }
        }
        catch (final RuntimeException | StackOverflowError e)
        {
            problems.add(0, "Failed to parse: " + e.getMessage());
            return new Result(false, header.name(), problems);
        }
        return new Result(true, header.name(), problems);
    }

    /**
     * Every row within a {@code Layer#N=} block has to have as many {@code [cell]}s as the
     * width {@code Layer#1} established -- the same lazy-bracket count
     * {@link com.wormhole_xtreme.wormhole.model.Stargate3DShape}'s own parser uses, so a
     * malformed cell (a stray {@code [} merging two cells into one match) is judged the exact
     * way the real parser would see it, not by a stricter reading that would flag things the
     * game itself lets through.
     */
    private static List<String> checkRowWidths(final String[] fileLines)
    {
        final List<String> problems = new ArrayList<>();
        Integer width = null;
        String currentLayer = null;
        int rowInLayer = 0;

        for (final String rawLine : fileLines)
        {
            final String line = rawLine.trim();
            if (line.startsWith("#"))
            {
                continue;
            }
            final Matcher headerMatch = LAYER_HEADER.matcher(line);
            if (headerMatch.matches())
            {
                currentLayer = "Layer#" + headerMatch.group(1);
                rowInLayer = 0;
            }
            else if (line.startsWith("["))
            {
                final int count = cellsOn(line);
                if (width == null)
                {
                    width = count;
                }
                else if (count != width)
                {
                    problems.add(raggedRow(currentLayer, rowInLayer, count, width.intValue()));
                }
                rowInLayer++;
            }
        }
        return problems;
    }

    /**
     * How many cells one row line declares.
     *
     * @param line
     *            the trimmed row line
     * @return the cell count
     */
    private static int cellsOn(final String line)
    {
        final Matcher m = CELL.matcher(line);
        int count = 0;
        while (m.find())
        {
            count++;
        }
        return count;
    }

    /**
     * What to say about a row that is not the width the rest of the shape is.
     *
     * @param currentLayer
     *            the layer being read, or null for a ring shape with no layers
     * @param rowInLayer
     *            which row of that layer
     * @param count
     *            how many cells this row has
     * @param width
     *            how many the shape is
     * @return the problem to report
     */
    private static String raggedRow(final String currentLayer, final int rowInLayer,
        final int count, final int width)
    {
        return (currentLayer == null ? "the ring shape" : currentLayer) + " row "
            + rowInLayer + " has " + count + " cells, not " + width
            + " -- a block was likely dropped or added while editing, and every "
            + "column after the gap is shifted for the rest of that row";
    }

    /** No {@code Layer#N=} between 1 and the highest one declared may be missing. */
    public static List<String> checkLayerGaps(final Stargate3DShape shape)
    {
        final List<String> problems = new ArrayList<>();
        for (int i = 1; i < shape.getShapeLayers().size(); i++)
        {
            if (shape.getShapeLayers().get(i) == null)
            {
                problems.add("Layer#" + i + " is missing -- a layer number was skipped, "
                    + "leaving a silent dead gap in the woosh recession at that depth");
            }
        }
        return problems;
    }

    /** The markers a gate may carry exactly one of. */
    private static final String[] SINGLETON_MARKERS = { "EP", "EM", "A", "IA", "D", "N" };

    /**
     * {@code :EP}, {@code :EM}, {@code :A}, {@code :IA}, {@code :D} and {@code :N} are each
     * documented as "1 per gate," but nothing enforces it -- a second one silently overwrites
     * the first with no error either way, including two on the very same layer (a single field
     * on {@code StargateShapeLayer}, last write wins). That last case is invisible to anything
     * reading the already-parsed model, since only the field's final value survives -- this
     * has to count raw occurrences in the text instead, the same reason {@link #checkRowWidths}
     * does.
     */
    private static List<String> checkSingletonMarkerCounts(final String[] fileLines)
    {
        final Map<String, Integer> counts = countMarkers(fileLines);

        final List<String> problems = counts.entrySet().stream()
            .filter(entry -> entry.getValue() > 1)
            .map(entry -> "found " + entry.getValue() + " :" + entry.getKey()
                + " blocks, only 1 per gate is supported -- all but the last one parsed "
                + "are silently ignored rather than rejected")
            .collect(Collectors.toCollection(ArrayList::new));
        if (counts.get("A") == 0)
        {
            problems.add("no :A block -- there is nowhere for the activation switch to attach, "
                + "so a gate built from this shape could never be dialed");
        }
        return problems;
    }

    /**
     * How many times each one-per-gate marker appears in the file's cells.
     *
     * <p>Counted from the text rather than the parsed shape because that is the whole point:
     * a second {@code :EP} overwrites the first on the model, so only the last one survives
     * to be looked at.
     *
     * @param fileLines
     *            the shape file
     * @return each marker against its count, every marker present even at zero
     */
    private static Map<String, Integer> countMarkers(final String[] fileLines)
    {
        final Map<String, Integer> counts = new LinkedHashMap<>();
        for (final String tag : SINGLETON_MARKERS)
        {
            counts.put(tag, 0);
        }
        for (final String rawLine : fileLines)
        {
            // A commented row is skipped by this too, without needing to say so: a line that
            // starts with # cannot also start with [, so testing for the comment separately
            // could never change the answer.
            final String line = rawLine.trim();
            if (line.startsWith("["))
            {
                countMarkersOn(line, counts);
            }
        }
        return counts;
    }

    /**
     * Adds one row's markers to the running counts.
     *
     * @param line
     *            a trimmed row line
     * @param counts
     *            the running counts, updated in place
     */
    private static void countMarkersOn(final String line, final Map<String, Integer> counts)
    {
        final Matcher m = CELL.matcher(line);
        while (m.find())
        {
            for (final String token : m.group(1).split(":"))
            {
                counts.computeIfPresent(token, (tag, seen) -> seen + 1);
            }
        }
    }

    /** {@code :L#} and {@code :W#} orders each have to run 1..N with no gap. */
    public static List<String> checkOrderSequencing(final Stargate3DShape shape)
    {
        final List<String> problems = new ArrayList<>();
        final Set<Integer> lightOrders = new TreeSet<>();
        final Set<Integer> wooshOrders = new TreeSet<>();
        for (final StargateShapeLayer layer : shape.getShapeLayers())
        {
            if (layer == null)
            {
                continue;
            }
            collectPresentOrders(layer.getLayerLightPositions(), lightOrders);
            collectPresentOrders(layer.getLayerWooshPositions(), wooshOrders);
        }
        checkNoGap(problems, ":L", lightOrders);
        checkNoGap(problems, ":W", wooshOrders);
        return problems;
    }

    private static void collectPresentOrders(final List<List<Integer[]>> positions, final Set<Integer> into)
    {
        for (int order = 0; order < positions.size(); order++)
        {
            if (positions.get(order) != null)
            {
                into.add(order);
            }
        }
    }

    /**
     * A gap here is not fatal -- both {@code StargateAnimator.lightStargate} and
     * {@code animateOpening}'s woosh loop step through orders by plain index and just draw
     * nothing for one that has no blocks, then carry on to the next -- but it is still worth
     * flagging: a skipped order is a wasted, visibly empty tick in what should be a smooth
     * sequence, not a real second phase of anything.
     */
    private static void checkNoGap(final List<String> problems, final String label, final Set<Integer> orders)
    {
        if (orders.isEmpty())
        {
            return;
        }
        int expected = orders.iterator().next();
        for (final int order : orders)
        {
            if (order != expected)
            {
                final String missing = (order - 1 == expected)
                    ? ("#" + expected)
                    : ("#" + expected + " through #" + (order - 1));
                problems.add(label + " " + missing + " " + ((order - 1 == expected) ? "is" : "are")
                    + " never used, between #" + (expected - 1) + " and #" + order
                    + " -- that tick draws nothing rather than the sequence skipping cleanly to #" + order);
                expected = order;
            }
            expected++;
        }
    }

    /**
     * Every {@code [RD]}/{@code [RS]}/{@code [RA]} marker has to resolve to a cell nothing is
     * built in -- land it on a frame block and the redstone there can never fire, silently.
     * Mirrors {@code RedstoneBlockPlacementTest}'s check on the shipped shapes, run here for
     * one shape on demand instead of the whole directory at test time.
     */
    private static List<String> checkRedstonePlacement(final Stargate3DShape shape)
    {
        final List<String> problems = new ArrayList<>();
        boolean hasDialMarker = false;
        boolean hasDialSign = false;

        for (final StargateShapeLayer layer : shape.getShapeLayers())
        {
            if (layer == null)
            {
                continue;
            }
            hasDialMarker |= layer.getLayerRedstoneDialActivationPosition().length >= 3;
            hasDialSign |= layer.getLayerDialSignPosition().length >= 3;

            final int[][] markers = {
                layer.getLayerRedstoneDialActivationPosition(),
                layer.getLayerRedstoneSignActivationPosition(),
                layer.getLayerRedstoneGateActivatedPosition(),
            };
            final String[] labels = { "[RD]", "[RS]", "[RA]" };
            for (int i = 0; i < markers.length; i++)
            {
                if (markers[i].length < 3)
                {
                    continue;
                }
                final int resolvedY = StargateHelper.redstoneComponentY(layer, markers[i], markers[i][1]);
                if (isFrameAt(layer, resolvedY, markers[i][2]))
                {
                    problems.add(labels[i] + " resolves to a cell the frame already occupies, "
                        + "so redstone placed there can never fire");
                }
            }
        }

        if (hasDialMarker && !hasDialSign)
        {
            problems.add("[RD] is defined but there is no :D block for it to dial");
        }
        return problems;
    }

    /**
     * The name sign hangs on the face of its {@code :N} block, one layer further along, so that
     * cell has to be empty -- on a frame, chevron or portal cell the sign lands inside the gate.
     */
    public static List<String> checkNameSignPlacement(final Stargate3DShape shape)
    {
        final List<String> problems = new ArrayList<>();
        final List<StargateShapeLayer> layers = shape.getShapeLayers();
        for (int layerIdx = 1; layerIdx < layers.size() - 1; layerIdx++)
        {
            final StargateShapeLayer layer = layers.get(layerIdx);
            final StargateShapeLayer front = layers.get(layerIdx + 1);
            if (layer == null || front == null || layer.getLayerNameSignPosition().length < 3)
            {
                continue;
            }
            final int y = layer.getLayerNameSignPosition()[1];
            final int col = layer.getLayerNameSignPosition()[2];
            if (isFrameAt(front, y, col) || isPortalAt(front, y, col))
            {
                problems.add(":N on Layer#" + layerIdx + " hangs its sign on Layer#" + (layerIdx + 1)
                    + ", where the gate already has a block -- move :N to a cell with nothing in front of it");
            }
        }
        return problems;
    }

    private static boolean isPortalAt(final StargateShapeLayer layer, final int y, final int col)
    {
        for (final Integer[] p : layer.getLayerPortalPositions())
        {
            if ((p[1].intValue() == y) && (p[2].intValue() == col))
            {
                return true;
            }
        }
        return false;
    }

    private static boolean isFrameAt(final StargateShapeLayer layer, final int y, final int col)
    {
        for (final Integer[] p : layer.getLayerBlockPositions())
        {
            if ((p[1].intValue() == y) && (p[2].intValue() == col))
            {
                return true;
            }
        }
        // A chevron cell is a block a player has to build too, just not from the frame
        // material. Asking only about frame blocks would call a [C] cell empty and pass a
        // redstone marker that lands inside it.
        for (final Integer[] p : layer.getLayerChevronPositions())
        {
            if ((p[1].intValue() == y) && (p[2].intValue() == col))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code PORTAL_MATERIAL}, {@code IRIS_MATERIAL}, {@code STARGATE_MATERIAL} and
     * {@code ACTIVE_MATERIAL} are plain text resolved at runtime -- a name that does not exist
     * in this server's Minecraft version compiles fine and then either falls back silently or
     * fails when the gate is actually built.
     *
     * <p>Resolved through {@link StargateShape#parseMaterialName}, the same method the real
     * parser uses, rather than {@link Material#matchMaterial} directly: the parser accepts the
     * legacy {@code STATIONARY_WATER}/{@code STATIONARY_LAVA} aliases pre-1.13 shape files
     * still use, and a stricter check here would reject a shape that loads and runs fine.
     */
    private static List<String> checkMaterialsResolve(final String[] fileLines)
    {
        final List<String> problems = new ArrayList<>();
        for (final String rawLine : fileLines)
        {
            final String problem = unresolvableMaterialOn(rawLine);
            if (problem != null)
            {
                problems.add(problem);
            }
        }
        return problems;
    }

    /**
     * What is wrong with one line's material, if the line names one at all.
     *
     * @param rawLine
     *            the line as read
     * @return the problem to report, or null if there is nothing wrong with this line
     */
    private static String unresolvableMaterialOn(final String rawLine)
    {
        final String line = rawLine.trim();
        if (line.startsWith("#"))
        {
            return null;
        }
        final Matcher m = MATERIAL_LINE.matcher(line);
        if (!m.matches())
        {
            return null;
        }
        final String value = m.group(2).trim();
        if (StargateShape.parseMaterialName(value) != null)
        {
            return null;
        }
        return m.group(1) + "=" + value + " does not name a material that exists "
            + "in this server's Minecraft version";
    }
}
