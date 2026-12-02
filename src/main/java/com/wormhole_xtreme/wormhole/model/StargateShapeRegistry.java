/*
 * Registry and loader for .shape files. Extracted from StargateHelper.
 */
package com.wormhole_xtreme.wormhole.model;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.bukkit.Material;

import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.config.ConfigManager;
import com.wormhole_xtreme.wormhole.logic.ShapeFileValidator;
import com.wormhole_xtreme.wormhole.logic.StargateShapeFactory;
import com.wormhole_xtreme.wormhole.permissions.ShapePermissions;
import com.wormhole_xtreme.wormhole.utils.DataLayout;

public final class StargateShapeRegistry
{
    private static final ConcurrentHashMap<String, StargateShape> stargateShapes = new ConcurrentHashMap<>();

    /** What makes a file in the shapes folder a shape rather than somebody's notes. */
    private static final String SHAPE_SUFFIX = ".shape";

    /**
     * Where the shapes an admin turned off are listed, one name a line, beside the shape files.
     * Not in a shape file: an update replaces an unedited shipped shape, and an edited one would
     * stop updating.
     */
    static final String DISABLED_FILE = "disabled-shapes.txt";

    /** Shapes that cannot be built, lower-cased. */
    private static final Set<String> disabledShapes = ConcurrentHashMap.newKeySet();

    private StargateShapeRegistry() {}

    /**
     * The directory gate shapes are read from.
     *
     * <p>{@code shapes/gate} rather than {@code GateShapes}, so that a quantum mirror -- which
     * is also a built construct a {@code .shape} file can describe -- has somewhere to go that
     * is neither a folder named for gates nor a second top-level folder beside it.
     *
     * <p>Package-private rather than private so a test can check it lands under the folder
     * the server names, which is the whole point of resolving it through the plugin.
     *
     * @return the directory, which may not exist yet
     */
    static File shapeDirectory()
    {
        return DataLayout.gateShapes();
    }

    /**
     * Where gate shapes used to live.
     *
     * <p>Read on startup only to empty it into {@link #shapeDirectory()}. Nothing loads from
     * here any more.
     *
     * @return the old directory, which on a new install never exists
     */
    static File legacyShapeDirectory()
    {
        return DataLayout.legacyGateShapes();
    }

    public static StargateShape getStargateShape(final String name)
    {
        if (getStargateShapes().containsKey(name))
        {
            return getStargateShapes().get(name);
        }

        return null;
    }

    public static ConcurrentMap<String, StargateShape> getStargateShapes()
    {
        return stargateShapes;
    }

    public static boolean isStargateShape(final String name)
    {
        return getStargateShapes().containsKey(name);
    }

    /**
     * Whether new gates may be built from a shape. Gates already standing keep working either way.
     *
     * @param name
     *            a shape's name, whatever the capitals
     * @return false only for a shape an admin turned off
     */
    public static boolean isEnabled(final String name)
    {
        return (name == null) || !disabledShapes.contains(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Whether a ring may be built with a DHD type: the ring is on, and so is the old paired name for that pair, if there is
     * one. A server that turned off {@code StandardSignDial} keeps sign gates off for {@code Standard} however they are asked for.
     *
     * @param ring
     *            a ring's name
     * @param dhdType
     *            a DHD type's name
     * @return true if building it is allowed
     */
    public static boolean isEnabled(final String ring, final String dhdType)
    {
        return isEnabled(ring) && ShapeAliases.nameFor(ring, dhdType).map(StargateShapeRegistry::isEnabled).orElse(true);
    }

    /**
     * Turns a shape on or off and saves the choice.
     *
     * @param name
     *            a shape's name, whatever the capitals
     * @param enabled
     *            whether new gates may be built from it
     * @return true if the choice was saved, false if it holds only until a restart
     */
    public static boolean setEnabled(final String name, final boolean enabled)
    {
        final String key = name.toLowerCase(Locale.ROOT);
        if (enabled)
        {
            disabledShapes.remove(key);
        }
        else
        {
            disabledShapes.add(key);
        }
        // A search for a gate skips a ring that is off, so a "nothing found" remembered meanwhile no longer holds.
        com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.forgetMisses();
        return writeDisabled(new File(shapeDirectory(), DISABLED_FILE));
    }

    /** Reads the list of shapes turned off; a missing file means none are. */
    static void readDisabled(final File file)
    {
        disabledShapes.clear();
        if (!file.isFile())
        {
            return;
        }
        try
        {
            for (final String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8))
            {
                final String name = line.replace("\uFEFF", "").trim();
                if (!name.isEmpty() && !name.startsWith("#"))
                {
                    disabledShapes.add(name.toLowerCase(Locale.ROOT));
                }
            }
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING,
                "Could not read " + file.getPath() + "; every shape is left turned on.", e);
        }
    }

    static boolean writeDisabled(final File file)
    {
        final List<String> lines = new ArrayList<>();
        lines.add("# Gate shapes turned off, one name a line. Change with /wormhole gate shapes enable|disable.");
        lines.addAll(disabledShapes.stream().sorted().toList());
        try
        {
            Files.write(file.toPath(), lines, StandardCharsets.UTF_8);
            return true;
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Could not save " + file.getPath(), e);
            return false;
        }
    }

    /**
     * The name a bundled shape ships under, for a shape called that, whatever the capitals; a
     * server's own shape can be called anything, so a name that is not one of the bundled ones is
     * not answered.
     *
     * @param name
     *            a shape's name, or null
     * @return {@code Standard}, {@code Minimal} and so on as the plugin spells them, or null
     */
    public static String shippedName(final String name)
    {
        if (name == null)
        {
            return null;
        }
        for (final String file : ShippedShapes.NAMES)
        {
            final String shipped = file.substring(0, file.length() - SHAPE_SUFFIX.length());
            if (shipped.equalsIgnoreCase(name))
            {
                return shipped;
            }
        }
        return null;
    }

    /**
     * Moves shapes up out of the old {@code 3d} and {@code 2d} subdirectories.
     *
     * <p>Shapes were once split into those two folders. They are read from one flat
     * directory now, so anything still sitting in a subfolder is simply not seen — a server
     * upgrading with custom shapes in {@code GateShapes/3d/} would find them silently gone,
     * with no error to explain it and their gates undetectable.
     *
     * <p>Files are moved rather than copied, and a shape already present at the top level
     * wins: that one is what has been loading, and overwriting it with an older copy from a
     * subfolder would undo whatever the owner had changed. The emptied folders are left
     * where they are, since removing directories is not this method's business.
     *
     * @param directory
     *            the flat GateShapes directory
     */
    private static void liftShapesOutOfLegacySubdirectories(final File directory)
    {
        for (final String legacy : new String[] { "3d", "2d" })
        {
            liftOneSubdirectory(directory, legacy);
        }
    }

    /**
     * Lifts every shape out of one legacy subfolder.
     *
     * @param directory
     *            the flat GateShapes directory to move them into
     * @param legacy
     *            the subfolder name, "3d" or "2d"
     */
    private static void liftOneSubdirectory(final File directory, final String legacy)
    {
        final File subdirectory = new File(directory, legacy);
        if (!subdirectory.isDirectory())
        {
            return;
        }
        final File[] shapes = subdirectory.listFiles();
        if (shapes == null)
        {
            return;
        }
        for (final File shape : shapes)
        {
            liftOneShape(directory, legacy, shape);
        }
    }

    /**
     * Moves one shape file up, unless there is already one of that name.
     *
     * <p>An existing shape wins: the flat folder is what the owner has been editing, and
     * overwriting it with whatever was left behind in a subfolder would undo that.
     *
     * @param directory
     *            the flat GateShapes directory
     * @param legacy
     *            the subfolder it is being lifted out of, for the log line
     * @param shape
     *            the file to move
     */
    private static void liftOneShape(final File directory, final String legacy, final File shape)
    {
        if (!shape.isFile() || !shape.getName().endsWith(SHAPE_SUFFIX))
        {
            return;
        }
        final File moved = new File(directory, shape.getName());
        if (moved.exists())
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO,
                "Ignoring " + legacy + File.separator + shape.getName()
                + ": a shape of that name is already in use.");
            return;
        }
        if (shape.renameTo(moved))
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO,
                "Moved gate shape " + shape.getName() + " out of " + legacy
                + File.separator + "; gate shapes are read from " + directory.getPath() + " now.");
        }
        else
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING,
                "Could not move gate shape " + shape.getName() + " out of " + legacy
                + File.separator + "; it will not be loaded until it is moved by hand.");
        }
    }

    public static void loadShapes()
    {
        migrateLegacyShapeFolder(legacyShapeDirectory(), shapeDirectory());
        loadShapes(shapeDirectory(), DataLayout.dhdShapes());
    }

    /**
     * Everything startup reads: the version 2 shapes, then the DHD types, then the version 3 rings, and only then the
     * placeholder, for a server with no shape at all. The placeholder is called {@code Standard}, so it must not be
     * there to refuse the ring of that name.
     *
     * @param rings
     *            the gate shapes folder
     * @param dhds
     *            the DHD types folder
     */
    static void loadShapes(final File rings, final File dhds)
    {
        loadShapes(rings, false, false);
        ShippedShapes.restoreMissingDhds(dhds);
        ShippedShapes.updateUntouchedDhds(dhds);
        V3ShapeRegistry.load(rings, dhds);
        if (getStargateShapes().isEmpty() && V3ShapeRegistry.getRings().isEmpty())
        {
            putPlaceholder();
        }
        // Rings pin materials as version 2 shapes do, so both are known and both are looked at for palettes.
        rebuildKnownStructureMaterials();
        reportShapesWithoutMaterialGroup();
    }

    /**
     * Empties the old {@code GateShapes} folder into {@code shapes/gate}.
     *
     * <p>An upgrading server can be at any of three starting points, because the folder being
     * emptied here may itself still have the {@code 3d} and {@code 2d} subfolders an earlier
     * version used:
     *
     * <pre>
     * GateShapes/3d/*.shape ─┐
     * GateShapes/2d/*.shape ─┴─&gt; GateShapes/*.shape ─&gt; shapes/gate/*.shape
     * </pre>
     *
     * <p>So the old lift runs first, against the old folder, and then everything flat in it
     * moves across. Running both in order covers all three with no special cases.
     *
     * <p>The rules are the ones the {@code 3d}/{@code 2d} lift already established: files are
     * moved rather than copied, a file already at the destination wins because that is the one
     * that has been loading, every move is logged, and the emptied folder is left where it is.
     * Nothing is deleted, so an operator who has to put an older jar back still finds their
     * shapes.
     *
     * @param legacy
     *            the old GateShapes directory, which on a new install does not exist
     * @param target
     *            the directory shapes are read from now
     */
    static void migrateLegacyShapeFolder(final File legacy, final File target)
    {
        if (!legacy.isDirectory())
        {
            return;
        }
        liftShapesOutOfLegacySubdirectories(legacy);
        final File[] shapes = legacy.listFiles();
        if ((shapes == null) || !anyShapeIn(shapes) || !ensureDirectory(target))
        {
            return;
        }
        for (final File shape : shapes)
        {
            liftOneShape(target, legacy.getName(), shape);
        }
    }

    /**
     * Whether a directory listing holds anything worth creating the target for.
     *
     * <p>An operator who has already migrated is left with an empty {@code GateShapes} folder,
     * or one holding only their own notes. Checking first means that case does not create
     * directories or log anything on every startup for ever.
     *
     * @param files
     *            the listing to look through
     * @return true if at least one is a shape file
     */
    private static boolean anyShapeIn(final File[] files)
    {
        for (final File file : files)
        {
            if (file.isFile() && file.getName().endsWith(SHAPE_SUFFIX))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Loads every shape in a given directory, restoring the shipped ones if they are missing.
     *
     * <p>Split out from {@link #loadShapes()} so a test can point it somewhere other than the
     * live plugin folder. Running the no-argument version under test would resolve to a real
     * directory and write eleven shape files into it, so a test that only wants to load a
     * shape needs somewhere harmless to point.
     *
     * @param directory
     *            the folder to load from, created if it is not there
     */
    static void loadShapes(final File directory)
    {
        loadShapes(directory, true, true);
    }

    private static void loadShapes(final File directory, final boolean withPlaceholder, final boolean withReport)
    {
        if (!ensureDirectory(directory))
        {
            return;
        }
        ShippedShapes.updateUntouched(directory);
        ShippedShapes.retireUntouched(directory);
        ShippedShapes.noteLegacyCopies(directory);
        restoreMissingDefaults(directory);
        readDisabled(new File(directory, DISABLED_FILE));
        readShapesIn(directory);

        if (withPlaceholder && getStargateShapes().isEmpty())
        {
            getStargateShapes().put("Standard", new StargateShape());
        }
        rebuildKnownStructureMaterials();
        ShapePermissions.declare(getStargateShapes().keySet());
        if (withReport)
        {
            reportShapesWithoutMaterialGroup();
        }
    }

    /** A server with no shape at all gets the one-block placeholder, as it always did. */
    private static void putPlaceholder()
    {
        getStargateShapes().put("Standard", new StargateShape());
        rebuildKnownStructureMaterials();
        ShapePermissions.declare(getStargateShapes().keySet());
    }

    /**
     * Makes sure the shapes folder is there.
     *
     * <p>mkdirs rather than mkdir: this sits below the plugin folder, and on a first run
     * neither level need exist yet. The result is checked, because failing to create a
     * directory returns false rather than throwing -- the old catch could never fire, and the
     * failure carried on to listFiles() returning null and shapes silently not loading.
     *
     * @return true if there is a directory to work with
     */
    private static boolean ensureDirectory(final File directory)
    {
        if (directory.isDirectory())
        {
            return true;
        }
        boolean created = false;
        try
        {
            created = directory.mkdirs();
        }
        catch (final SecurityException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.SEVERE,
                "Not allowed to create " + directory.getPath(), e);
        }
        if (!created && !directory.isDirectory())
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.SEVERE,
                "Could not create " + directory.getPath() + "; no gate shapes will be loaded.");
            return false;
        }
        return true;
    }

    /**
     * Writes out any shipped shape the folder does not already have.
     *
     * <p>Geometry only. Palette variants used to live here as near-identical copies
     * (StandardAtlantis, StandardUniverse); they are material groups in config.yml now, which
     * keeps detection cost independent of how many palettes a server offers.
     */
    private static void restoreMissingDefaults(final File directory)
    {
        for (final String shape : ShippedShapes.NAMES)
        {
            final File defaultShapeFile = new File(directory, shape);
            if (!defaultShapeFile.exists())
            {
                restoreDefault(shape, defaultShapeFile);
            }
        }
    }

    /** Copies one shipped shape out of the jar. */
    private static void restoreDefault(final String shape, final File defaultShapeFile)
    {
        try (final InputStream is = WormholeXTreme.class.getResourceAsStream("/shapes/gate/" + shape))
        {
            if (is == null)
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Default shape resource not found in JAR: " + shape);
                return;
            }
            try (final BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                 final BufferedWriter bw = new BufferedWriter(new FileWriter(defaultShapeFile, StandardCharsets.UTF_8)))
            {
                String s;
                while ((s = br.readLine()) != null)
                {
                    bw.write(s);
                    bw.write("\n");
                }
            }
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, "Restored default shape: " + shape);
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.SEVERE, "Unable to create default shape file", e);
        }
    }

    /** Reads every shape file in the folder, registering each under the name it declares. */
    private static void readShapesIn(final File directory)
    {
        final File[] shapeFiles = directory.listFiles(
            (dir, name) -> !name.startsWith(".") && name.endsWith(SHAPE_SUFFIX));
        if (shapeFiles == null)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.SEVERE,
                "Could not read " + directory.getPath() + "; no gate shapes will be loaded.");
            return;
        }
        for (final File fi : shapeFiles)
        {
            registerShapeFile(fi);
        }
    }

    /**
     * Reads one shape file and registers what it declares.
     *
     * <p>Per file, and catching more than IOException: the whole folder is read on startup,
     * and a malformed grid throws IllegalArgumentException. One operator's typo used to leave
     * the server with no gate shapes at all, the shipped ones included.
     */
    private static void registerShapeFile(final File fi)
    {
        WormholeXTreme.getThisPlugin().prettyLog(Level.CONFIG, "Loading shape file: \"" + fi.getName() + "\"");
        try (final BufferedReader bufferedReader = new BufferedReader(new FileReader(fi, StandardCharsets.UTF_8)))
        {
            final ArrayList<String> fileLines = new ArrayList<>();
            String s;
            while ((s = bufferedReader.readLine()) != null)
            {
                fileLines.add(s);
            }
            if (ShapeHeader.read(fileLines.toArray(new String[0])).isV3())
            {
                // A ring or DHD type: the version 3 registry loads it (V3ShapeRegistry), so this one has nothing to do with it.
                WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Shape file " + fi.getName()
                    + " is a Version=3 file, read by the ring registry rather than as a version 2 shape.");
                return;
            }
            final StargateShape shape = StargateShapeFactory.createShapeFromFile(fileLines.toArray(new String[fileLines.size()]));
            if (getStargateShapes().containsKey(shape.getShapeName()))
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Shape File: " + fi.getName() + " contains shape name: " + shape.getShapeName() + " which already exists. This shape will be unavailable.");
                return;
            }
            getStargateShapes().put(shape.getShapeName(), shape);
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.SEVERE, "Unable to read shape file", e);
        }
        catch (final RuntimeException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.SEVERE,
                "Unable to parse shape file " + fi.getName() + ", skipping it", e);
        }
    }

    /**
     * Re-scans the whole GateShapes directory from scratch, so an admin trying out shape
     * edits does not have to restart the server to see them.
     *
     * <p>Unlike a single-file {@link #reloadShapeFile}, this can just clear the registry and
     * call {@link #loadShapes()} again: {@code loadShapes()}'s "name already exists" skip only
     * exists to guard against two different files in the directory claiming the same name, and
     * an empty map can never trigger it, so every file is read fresh with no special-casing
     * needed here.
     *
     * <p>Gates already built keep whichever {@link StargateShape} instance they already hold a
     * reference to; only shapes resolved after this call see the reloaded versions. That is
     * fine for the workflow this exists for -- testing a shape before building anything real
     * with it -- but this is not a live hot-swap for a shape gates already stand on.
     */
    public static void reloadAllShapes()
    {
        getStargateShapes().clear();
        loadShapes();
    }

    /**
     * Re-reads one shape file from disk and, if it is valid, replaces its entry in the
     * registry -- or adds it, if this is a file nothing had loaded yet. Reused by
     * {@code /wormhole gate shapes reload <name>} so a shape author can check one file at a
     * time without waiting on every other shape to re-parse too.
     *
     * <p>The registry is keyed by the shape's declared {@code Name=}, not its filename. If a
     * reload changes that name, the old key is left exactly as it was -- this does not go
     * hunting for an entry that might now be stale under a name the file no longer claims.
     * {@link #reloadAllShapes()} is the way to clear that kind of drift.
     *
     * @param fileName
     *            the file's name within the GateShapes directory, e.g. {@code "Standard.shape"}
     * @return the validation result; the registry is only changed if it came back valid
     */
    public static ShapeFileValidator.Result reloadShapeFile(final String fileName)
    {
        if (!isPlainFileName(fileName))
        {
            return notAFileName(fileName);
        }
        final String[] lines = readShapeFileLines(fileName);
        if (lines == null)
        {
            return ShapeFileValidator.Result.unreadable("No such file: " + fileName);
        }
        return replaceIfValid(lines);
    }

    /**
     * Checks one shape file the same way {@link #reloadShapeFile} would, without changing the
     * registry either way -- for looking a shape over before deciding it is worth loading, or
     * checking a fix landed without disturbing whatever is already active under that name.
     *
     * @param fileName
     *            the file's name within the GateShapes directory, e.g. {@code "Standard.shape"}
     * @return the validation result
     */
    public static ShapeFileValidator.Result validateShapeFile(final String fileName)
    {
        if (!isPlainFileName(fileName))
        {
            return notAFileName(fileName);
        }
        final String[] lines = readShapeFileLines(fileName);
        if (lines == null)
        {
            return ShapeFileValidator.Result.unreadable("No such file: " + fileName);
        }
        return ShapeFileValidator.validate(lines);
    }

    /**
     * Whether a typed name stays in the shapes folder. A separator or a drive colon is refused
     * rather than the resolved path checked, so a name means the same on every platform.
     */
    private static boolean isPlainFileName(final String fileName)
    {
        return (fileName != null) && !fileName.isEmpty()
            && (fileName.indexOf('/') < 0) && (fileName.indexOf('\\') < 0) && (fileName.indexOf(':') < 0);
    }

    private static ShapeFileValidator.Result notAFileName(final String fileName)
    {
        return ShapeFileValidator.Result.unreadable(
            "Not a file in the shapes folder: " + fileName + " (a name cannot hold / \\ or :)");
    }

    /** @return the file's lines, or null if it does not exist or could not be read */
    // S1168 asks for an empty array. Null means "does not exist or could not be read", and
    // the caller turns that into "No such file"; empty would be a blank but valid shape.
    @SuppressWarnings("java:S1168")
    private static String[] readShapeFileLines(final String fileName)
    {
        final File file = new File(shapeDirectory(), fileName);
        if (!file.isFile())
        {
            return null;
        }
        final ArrayList<String> fileLines = new ArrayList<>();
        try (final BufferedReader bufferedReader = new BufferedReader(new FileReader(file, StandardCharsets.UTF_8)))
        {
            String s;
            while ((s = bufferedReader.readLine()) != null)
            {
                fileLines.add(s);
            }
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING,
                "Unable to read " + fileName, e);
            return null;
        }
        return fileLines.toArray(new String[fileLines.size()]);
    }

    /**
     * The part of {@link #reloadShapeFile} that has nothing to do with the filesystem:
     * validate, and only touch the registry if that came back clean. Split out so the
     * validate-then-replace decision can be tested against plain lines, the same reason
     * {@link ShapeFileValidator} itself takes lines rather than a file.
     */
    static ShapeFileValidator.Result replaceIfValid(final String[] lines)
    {
        final ShapeFileValidator.Result result = ShapeFileValidator.validate(lines);
        if (result.isValid() && ShapeHeader.read(lines).isV3())
        {
            // Rings and DHD types are read together, so one file changing is read with the rest.
            V3ShapeRegistry.loadAll();
            // A ring's frame material is a structure material a click may be on, so the set is read again.
            rebuildKnownStructureMaterials();
            return result;
        }
        if (result.isValid())
        {
            final StargateShape shape = StargateShapeFactory.createShapeFromFile(lines);
            getStargateShapes().put(shape.getShapeName(), shape);
            rebuildKnownStructureMaterials();
            ShapePermissions.declare(getStargateShapes().keySet());
        }
        return result;
    }

    /**
     * Surfaces palettes the loaded shapes imply but config.yml does not define, and — when
     * {@code gate-material-groups-autodiscover} is on — writes them into config.yml so the
     * admin can edit them and reuse them across other shapes.
     *
     * <p>A shape whose palette is not picked up still works: it keeps the materials named
     * in its own file. Discovery only makes that palette reusable.
     */
    private static void reportShapesWithoutMaterialGroup()
    {
        final List<StargateShape> loaded = new ArrayList<>(getStargateShapes().values());
        loaded.addAll(V3ShapeRegistry.getRings().values());
        final List<MaterialGroup> discovered = MaterialGroupRegistry.discoverUndeclaredGroups(loaded);
        if (discovered.isEmpty())
        {
            return;
        }

        if (!ConfigManager.isGateMaterialGroupsAutodiscover())
        {
            final List<String> names = discovered.stream()
                .map(g -> g.getName() + "=" + g.getStructureMaterial())
                .toList();
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO,
                "Gate shapes imply material groups not in config.yml: " + names
                + ". Auto-discovery is off, so they were not added; those shapes keep their own materials.");
            return;
        }

        // Register in memory first so the palettes work this run, not just after a restart.
        for (final MaterialGroup g : discovered)
        {
            MaterialGroupRegistry.registerDiscoveredGroup(g);
        }
        ConfigManager.appendDiscoveredMaterialGroups(discovered);
        rebuildKnownStructureMaterials();
    }

    /**
     * Adds the palettes the loaded shapes imply, now, when {@code gate-material-groups-autodiscover}
     * has just been turned on, rather than at the next shape load.
     */
    public static void followAutodiscover()
    {
        if (ConfigManager.isGateMaterialGroupsAutodiscover())
        {
            reportShapesWithoutMaterialGroup();
        }
    }

    /** Frame materials any loaded shape declares. Replaced wholesale on load. */
    // Immutable snapshot swapped in wholesale; volatile publishes the new reference.
    @SuppressWarnings("java:S3077")
    private static volatile Set<Material> knownStructureMaterials = Collections.emptySet();

    /**
     * Gets every frame material a loaded shape declares.
     *
     * <p>Lets a caller reject a candidate gate position with one block read instead of a
     * geometry scan per shape: if the block a lever is mounted on is not a frame material
     * for any shape, no shape can match there.
     *
     * @return an unmodifiable set of frame materials
     */
    public static Set<Material> getKnownStructureMaterials()
    {
        return knownStructureMaterials;
    }

    private static void rebuildKnownStructureMaterials()
    {
        final Set<Material> materials = Stream.concat(getStargateShapes().values().stream(),
                V3ShapeRegistry.getRings().values().stream())
            .map(StargateShape::getShapeStructureMaterial)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        knownStructureMaterials = Collections.unmodifiableSet(materials);
    }
}
