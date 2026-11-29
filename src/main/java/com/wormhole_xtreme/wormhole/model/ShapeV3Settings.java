package com.wormhole_xtreme.wormhole.model;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.bukkit.Material;

/**
 * The {@code KEY=value} lines of a {@code Version=3} file (everything outside the layers): which are known, that each
 * is given once, that its value is one the loader would take as written, and, after the load, that the shape holds
 * what the file said. Split from {@link ShapeV3Rules}, which reads the layers.
 *
 * <p>The legacy reader matches a key by containment and quietly defaults a value it cannot read, so a version 3 file
 * may use only a closed list of keys, matched exactly, with values that need no defaulting.
 */
final class ShapeV3Settings
{
    /** The most ticks a {@code LIGHT_TICKS=} or {@code WOOSH_TICKS=} may be (a proposal: about 83 minutes). */
    static final int MAX_TICKS = 100_000;

    /** The largest {@code SOUND_SCALE=} (a proposal; 1.0 is {@code Standard}). */
    static final double MAX_SOUND_SCALE = 1_000.0;

    /** The largest {@code USE_COST=} (a proposal). */
    static final double MAX_COST = 1_000_000_000.0;

    /** A line that is exactly this is the legacy reader's cue to measure the grid. */
    static final String GATE_SHAPE_LINE = "GateShape=";

    static final String NAME_LINE = "Name=";
    private static final String FILE_SAYS = "=: the file says ";
    static final String BOM = "\uFEFF";

    private static final String LIGHT_TICKS = "LIGHT_TICKS";
    private static final String WOOSH_TICKS = "WOOSH_TICKS";
    private static final String SOUND_SCALE = "SOUND_SCALE";
    private static final String USE_COST = "USE_COST";
    private static final String MATERIAL_GROUPS = "MATERIAL_GROUPS";
    private static final String REDSTONE_ACTIVATED = "REDSTONE_ACTIVATED";
    private static final String PORTAL_MATERIAL = "PORTAL_MATERIAL";
    private static final String IRIS_MATERIAL = "IRIS_MATERIAL";
    private static final String STARGATE_MATERIAL = "STARGATE_MATERIAL";
    private static final String ACTIVE_MATERIAL = "ACTIVE_MATERIAL";
    private static final String SIGN_MATERIAL = "SIGN_MATERIAL";
    private static final String CHEVRON_MATERIAL = "CHEVRON_MATERIAL";
    private static final String RANGE = "RANGE";

    private static final String READER_FOUND = ", the reader found ";
    private static final String NOT_VALUE = ", not \"";
    private static final String NOT_LISTED = "\u0000not-listed";

    /** The settings a ring file may carry, matched exactly; the legacy reader matches by containment. */
    private static final Set<String> RING_KEYS = Set.of("Name", "Version", "Type", LIGHT_TICKS, WOOSH_TICKS,
        REDSTONE_ACTIVATED, MATERIAL_GROUPS, SOUND_SCALE, USE_COST, PORTAL_MATERIAL, IRIS_MATERIAL, STARGATE_MATERIAL,
        ACTIVE_MATERIAL, CHEVRON_MATERIAL, SIGN_MATERIAL);

    /** The settings a DHD type file may carry. */
    private static final Set<String> DHD_KEYS = Set.of("Name", "Version", "Type", RANGE);

    private static final List<String> MATERIAL_KEYS = List.of(PORTAL_MATERIAL, IRIS_MATERIAL, STARGATE_MATERIAL,
        ACTIVE_MATERIAL, CHEVRON_MATERIAL, SIGN_MATERIAL);

    private ShapeV3Settings() {}

    // ---- what the rules check -------------------------------------------------------------

    /** One {@code Name=} line, and no other line that merely contains the text (the legacy reader would take it). */
    static void checkNameLines(final String[] fileLines, final List<String> problems)
    {
        int names = 0;
        for (final String raw : fileLines)
        {
            if (!raw.startsWith("#") && !raw.startsWith("["))
            {
                names += nameLine(raw, problems);
            }
        }
        if (names > 1)
        {
            problems.add("more than one Name= line (found " + names + ")");
        }
    }

    /** @return 1 if the line is the {@code Name=} line, else 0; adds what is wrong with it to the problems */
    private static int nameLine(final String raw, final List<String> problems)
    {
        final boolean isName = Stargate3DShape.normaliseSetting(raw).startsWith(NAME_LINE);
        final boolean mentionsName = raw.contains(NAME_LINE);
        if (mentionsName && raw.split("=").length < 2)
        {
            problems.add("\"" + raw.trim() + "\" gives no name (the legacy reader takes the text after the first =)");
        }
        if (mentionsName && !isName)
        {
            problems.add("\"" + raw.trim() + "\" contains Name= but is not the Name= line");
        }
        return isName ? 1 : 0;
    }

    /**
     * Every line outside the layers is a known {@code KEY=value} of its kind, once, with a value the loader would take
     * as written: a number where a number is wanted, a material the server knows (the loader silently defaults one it
     * does not, and {@code minecraft:stone} is one), {@code TRUE} or {@code FALSE}. Anything else is a rule message, so
     * nothing in a header is quietly dropped or changed.
     */
    static void check(final String[] fileLines, final ShapeKind kind, final List<String> problems)
    {
        final Set<String> known = kind == ShapeKind.RING ? RING_KEYS : DHD_KEYS;
        final Map<String, Integer> seen = new LinkedHashMap<>();
        for (final String raw : fileLines)
        {
            final String bare = raw.startsWith(BOM) ? raw.substring(1) : raw;
            if (isSettingLine(bare))
            {
                checkLine(bare, kind, known, seen, problems);
            }
        }
        seen.forEach((key, count) ->
        {
            if (count > 1 && !"Name".equals(key))
            {
                problems.add("more than one " + key + "= line (found " + count + ")");
            }
        });
    }

    /** Whether a line is neither a comment, blank, a row, a layer header nor the grid line. */
    private static boolean isSettingLine(final String bare)
    {
        return !(bare.startsWith("#") || bare.trim().isEmpty() || bare.trim().startsWith("[")
            || bare.startsWith(ShapeV3Rules.LAYER_PREFIX) || bare.equals(GATE_SHAPE_LINE));
    }

    private static void checkLine(final String bare, final ShapeKind kind, final Set<String> known,
        final Map<String, Integer> seen, final List<String> problems)
    {
        final String setting = Stargate3DShape.normaliseSetting(bare);
        final int eq = setting.indexOf('=');
        if (eq <= 0)
        {
            problems.add("\"" + bare.trim() + "\" is not a setting; write KEY=value, or start a comment with #");
            return;
        }
        final String key = setting.substring(0, eq);
        final String value = setting.substring(eq + 1);
        if (!known.contains(key))
        {
            problems.add(unknownKey(key, kind, known));
            return;
        }
        seen.merge(key, 1, Integer::sum);
        if (value.contains("="))
        {
            problems.add(key + "= has a second = in its value");
        }
        final String bad = valueProblem(key, value);
        if (bad != null)
        {
            problems.add(bad);
        }
    }

    private static String unknownKey(final String key, final ShapeKind kind, final Set<String> known)
    {
        final String spelt = known.stream().filter(k -> k.equalsIgnoreCase(key)).findFirst().orElse(null);
        if (spelt != null)
        {
            return "\"" + key + "=\" is not read: keys are case-sensitive, write " + spelt + "=";
        }
        final String what = kind == ShapeKind.RING ? "ring" : "DHD type";
        return "unknown setting \"" + key + "=\" in a " + what + " (known: " + new TreeSet<>(known) + ")";
    }

    /** @return what is wrong with a value, or null if the loader would take it as written */
    private static String valueProblem(final String key, final String value)
    {
        final String number = numberProblem(key, value);
        if (number != null)
        {
            return number;
        }
        if (MATERIAL_KEYS.contains(key))
        {
            return isPlaceable(StargateShape.parseMaterialName(value)) ? null
                : key + "= names no block this server knows (\"" + value + "\"); write the plain name of a block, such as OBSIDIAN";
        }
        if (REDSTONE_ACTIVATED.equals(key))
        {
            return "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value) ? null
                : "REDSTONE_ACTIVATED= must be TRUE or FALSE" + NOT_VALUE + value + "\"";
        }
        if (MATERIAL_GROUPS.equals(key) && Arrays.stream(value.split(",")).allMatch(g -> g.trim().isEmpty()))
        {
            return "MATERIAL_GROUPS= names no group";
        }
        return null;
    }

    /** @return what is wrong with a numeric value, or null if it is fine or the key is not numeric */
    private static String numberProblem(final String key, final String value)
    {
        if (LIGHT_TICKS.equals(key) || WOOSH_TICKS.equals(key))
        {
            return parseTicks(value) < 0 ? key + "= must be a whole number from 0 to " + MAX_TICKS + NOT_VALUE + value + "\"" : null;
        }
        if (SOUND_SCALE.equals(key))
        {
            final double scale = parseScale(value);
            return scale > 0 && scale <= MAX_SOUND_SCALE ? null
                : "SOUND_SCALE= must be a number above 0 and at most " + MAX_SOUND_SCALE + NOT_VALUE + value + "\"";
        }
        if (USE_COST.equals(key))
        {
            final Double cost = StargateShape.parseCost(value);
            return cost != null && Double.isFinite(cost) && cost <= MAX_COST ? null
                : "USE_COST= must be a plain amount from 0 to " + (long) MAX_COST + NOT_VALUE + value + "\"";
        }
        return null;
    }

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
            // The Bukkit API cannot say without a server, and on some versions throws; a server answers properly.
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

    /** A DHD type's {@code RANGE=} is one whole number from 1 to {@link ShapeV3Rules#MAX_RANGE}, and given once. */
    static void checkRange(final String[] fileLines, final List<String> problems)
    {
        for (final String raw : fileLines)
        {
            final String line = raw.trim();
            if (!line.startsWith("#"))
            {
                final String setting = Stargate3DShape.normaliseSetting(line);
                if (setting.startsWith(RANGE + "=") && parseRange(setting.substring(RANGE.length() + 1)) < 0)
                {
                    problems.add("RANGE= must be a whole number from 1 to " + ShapeV3Rules.MAX_RANGE);
                }
            }
        }
    }

    /**
     * Reads a {@code RANGE=} value.
     *
     * @return the range in blocks, or -1 if it is not a whole number from 1 to {@link ShapeV3Rules#MAX_RANGE}
     */
    static int parseRange(final String text)
    {
        try
        {
            final int range = Integer.parseInt(text.trim());
            return range >= 1 && range <= ShapeV3Rules.MAX_RANGE ? range : -1;
        }
        catch (final NumberFormatException e)
        {
            return -1;
        }
    }

    // ---- what the loaded shape is compared with ---------------------------------------------

    /** Every {@code KEY=value} a file gives, once each (the rules refuse a repeat). */
    private static Map<String, String> settingsOf(final String[] fileLines)
    {
        final Map<String, String> values = new LinkedHashMap<>();
        for (final String raw : fileLines)
        {
            final String bare = raw.startsWith(BOM) ? raw.substring(1) : raw;
            if (isSettingLine(bare))
            {
                final String setting = Stargate3DShape.normaliseSetting(bare);
                final int eq = setting.indexOf('=');
                if (eq > 0)
                {
                    values.putIfAbsent(setting.substring(0, eq), setting.substring(eq + 1));
                }
            }
        }
        return values;
    }

    /**
     * Compares every header value a loaded ring exposes with what its file says: ticks, materials, sound scale, cost,
     * material groups. A key the file does not give must leave the shape's own default.
     *
     * @return null if they agree, else the first value that differs
     */
    static String mismatch(final String[] fileLines, final Stargate3DShape shape)
    {
        final Map<String, String> v = settingsOf(fileLines);
        final String name = ShapeHeader.read(fileLines).name();
        if (!Objects.equals(name, shape.getShapeName()))
        {
            return "Name" + FILE_SAYS + "\"" + name + "\", the reader found \"" + shape.getShapeName() + "\"";
        }
        final String[] checks = {ticksMismatch(v, shape), materialMismatch(v, shape), scaleMismatch(v, shape, fileLines),
            costMismatch(v, shape), groupsMismatch(v, shape)};
        for (final String found : checks)
        {
            if (found != null)
            {
                return found;
            }
        }
        return null;
    }

    private static String ticksMismatch(final Map<String, String> v, final Stargate3DShape shape)
    {
        if (v.containsKey(LIGHT_TICKS) && shape.getShapeLightTicks() != Integer.parseInt(v.get(LIGHT_TICKS).trim()))
        {
            return LIGHT_TICKS + FILE_SAYS + v.get(LIGHT_TICKS) + READER_FOUND + shape.getShapeLightTicks();
        }
        if (v.containsKey(WOOSH_TICKS) && shape.getShapeWooshTicks() != Integer.parseInt(v.get(WOOSH_TICKS).trim()))
        {
            return WOOSH_TICKS + FILE_SAYS + v.get(WOOSH_TICKS) + READER_FOUND + shape.getShapeWooshTicks();
        }
        return null;
    }

    private static String scaleMismatch(final Map<String, String> v, final Stargate3DShape shape, final String[] fileLines)
    {
        final double wantScale = v.containsKey(SOUND_SCALE) ? parseScale(v.get(SOUND_SCALE))
            : ShapeV3Rules.expected(fileLines).width() / (double) Stargate3DShape.STANDARD_WIDTH;
        if (Math.abs(shape.getShapeSoundScale() - wantScale) > 1e-9)
        {
            return SOUND_SCALE + FILE_SAYS + wantScale + READER_FOUND + shape.getShapeSoundScale();
        }
        return null;
    }

    private static String costMismatch(final Map<String, String> v, final Stargate3DShape shape)
    {
        final Double wantCost = v.containsKey(USE_COST) ? StargateShape.parseCost(v.get(USE_COST)) : null;
        if (!Objects.equals(wantCost, shape.getShapeUseCost()))
        {
            return USE_COST + FILE_SAYS + wantCost + READER_FOUND + shape.getShapeUseCost();
        }
        return null;
    }

    private static String groupsMismatch(final Map<String, String> v, final Stargate3DShape shape)
    {
        final boolean restricted = !shape.acceptsMaterialGroup(NOT_LISTED);
        if (!v.containsKey(MATERIAL_GROUPS))
        {
            return restricted ? MATERIAL_GROUPS + "=: the file names none, the reader restricts them" : null;
        }
        for (final String group : v.get(MATERIAL_GROUPS).split(","))
        {
            if (!group.trim().isEmpty() && !shape.acceptsMaterialGroup(group.trim()))
            {
                return MATERIAL_GROUPS + "=: the file names " + group.trim() + ", the reader does not accept it";
            }
        }
        return restricted ? null : MATERIAL_GROUPS + "=: the file restricts the groups, the reader does not";
    }

    private static String materialMismatch(final Map<String, String> v, final Stargate3DShape shape)
    {
        final Object[][] each = {
            {PORTAL_MATERIAL, shape.hasExplicitPortalMaterial(), shape.getShapePortalMaterial()},
            {IRIS_MATERIAL, shape.hasExplicitIrisMaterial(), shape.getShapeIrisMaterial()},
            {STARGATE_MATERIAL, shape.hasExplicitStructureMaterial(), shape.getShapeStructureMaterial()},
            {ACTIVE_MATERIAL, shape.hasExplicitLightMaterial(), shape.getShapeLightMaterial()},
            {SIGN_MATERIAL, shape.hasExplicitSignMaterial(), shape.getShapeSignMaterial()}};
        for (final Object[] row : each)
        {
            final String found = oneMaterial(v, (String) row[0], Boolean.TRUE.equals(row[1]), row[2]);
            if (found != null)
            {
                return found;
            }
        }
        final Material chevron = v.containsKey(CHEVRON_MATERIAL) ? StargateShape.parseMaterialName(v.get(CHEVRON_MATERIAL)) : null;
        if (shape.getShapeChevronMaterial() != chevron)
        {
            return CHEVRON_MATERIAL + FILE_SAYS + chevron + READER_FOUND + shape.getShapeChevronMaterial();
        }
        return null;
    }

    private static String oneMaterial(final Map<String, String> v, final String key, final boolean explicit, final Object held)
    {
        if (!v.containsKey(key))
        {
            return explicit ? key + "=: the file gives none, but the reader has one" : null;
        }
        if (!explicit || held != StargateShape.parseMaterialName(v.get(key)))
        {
            return key + FILE_SAYS + v.get(key) + READER_FOUND + held;
        }
        return null;
    }
}
