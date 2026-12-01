package com.wormhole_xtreme.wormhole.model;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;

import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.utils.DataLayout;

/**
 * The {@code Version=3} rings and DHD types a server has, apart from the gate shapes
 * {@link StargateShapeRegistry} holds.
 *
 * <p>Rings are read from {@code shapes/gate/} beside the legacy files (which this skips, as the
 * gate registry skips these), DHD types from {@code shapes/dhd/}. A bad file is logged and skipped
 * one at a time, as in the gate registry, so one typo does not cost a server its other shapes. A name
 * a second file claims is refused; files are read in name order so which one wins is the same every start.
 *
 * <p>{@link #loadAll()} runs with the gate shapes at startup and on a reload, and
 * {@code DhdFirstDetection} reads the maps (plan #46, piece 3). The folder {@code shapes/dhd/} is never
 * created here.
 */
public final class V3ShapeRegistry
{
    private static final String SHAPE_SUFFIX = ".shape";

    /** The biggest shape file read (the biggest shipped one is under 10 KB). */
    static final long MAX_FILE_BYTES = 1_048_576L;

    /**
     * Everything loaded, as one immutable object.
     *
     * @param rings
     *            rings by name
     * @param dhds
     *            DHD types by name
     */
    public record Snapshot(Map<String, RingShape> rings, Map<String, DhdShape> dhds) {}

    /** Swapped in one assignment, so a reader never sees rings from one load and DHD types from another. */
    private static final java.util.concurrent.atomic.AtomicReference<Snapshot> CURRENT =
        new java.util.concurrent.atomic.AtomicReference<>(new Snapshot(Map.of(), Map.of()));

    /** @return everything loaded, as one consistent pair */
    public static Snapshot snapshot()
    {
        return CURRENT.get();
    }

    private V3ShapeRegistry() {}

    /** @return the loaded rings by name; read-only */
    public static Map<String, RingShape> getRings()
    {
        return CURRENT.get().rings();
    }

    /** @return the loaded DHD types by name; read-only */
    public static Map<String, DhdShape> getDhds()
    {
        return CURRENT.get().dhds();
    }

    /** Forgets everything loaded. */
    public static void clear()
    {
        CURRENT.set(new Snapshot(Map.of(), Map.of()));
        com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.forgetMisses();
    }

    /** Reloads from the server's own {@code shapes/gate/} and {@code shapes/dhd/}. */
    public static void loadAll()
    {
        load(DataLayout.gateShapes(), DataLayout.dhdShapes());
    }

    /**
     * Replaces what is loaded with what the two folders hold.
     *
     * @param ringDirectory
     *            where rings are; legacy files there are left to the gate registry
     * @param dhdDirectory
     *            where DHD types are; a folder that is not there holds none
     */
    public static void load(final File ringDirectory, final File dhdDirectory)
    {
        final Map<String, RingShape> newRings = new LinkedHashMap<>();
        final Map<String, DhdShape> newDhds = new LinkedHashMap<>();
        for (final File file : shapeFilesIn(ringDirectory))
        {
            loadRing(file, newRings);
        }
        for (final File file : shapeFilesIn(dhdDirectory))
        {
            loadDhd(file, newDhds);
        }
        CURRENT.set(new Snapshot(Collections.unmodifiableMap(newRings), Collections.unmodifiableMap(newDhds)));
        com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.forgetMisses();
        com.wormhole_xtreme.wormhole.permissions.ShapePermissions.declare(newRings.keySet());
        com.wormhole_xtreme.wormhole.permissions.ShapePermissions.declareDhdTypes(newDhds.keySet());
    }

    private static File[] shapeFilesIn(final File directory)
    {
        final File[] files = directory.listFiles((dir, name) -> !name.startsWith(".") && name.endsWith(SHAPE_SUFFIX));
        if (files == null)
        {
            return new File[0];
        }
        Arrays.sort(files, Comparator.comparing(File::getName));
        return files;
    }

    private static void loadRing(final File file, final Map<String, RingShape> into)
    {
        try
        {
            final String[] lines = read(file);
            final ShapeHeader header = ShapeHeader.read(lines);
            if (header.kind() == ShapeKind.RING)
            {
                final RingShape ring = new RingShape(lines);
                if (StargateShapeRegistry.isStargateShape(ring.getShapeName()))
                {
                    warn(file, "names \"" + ring.getShapeName() + "\", which a version 2 shape already has; it is unavailable, "
                        + "because a gate stores only a name and could not tell them apart");
                    return;
                }
                register(into, ring, ring.getShapeName(), file);
            }
            else if (header.kind() == ShapeKind.DHD)
            {
                warn(file, "is a DHD type; it belongs in shapes/dhd, skipping it");
            }
        }
        catch (final IOException | RuntimeException | StackOverflowError e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.SEVERE, "Unable to load ring " + file.getName() + ", skipping it", e);
        }
    }

    private static void loadDhd(final File file, final Map<String, DhdShape> into)
    {
        try
        {
            final String[] lines = read(file);
            if (ShapeHeader.read(lines).kind() == ShapeKind.DHD)
            {
                final DhdShape dhd = new DhdShape(lines);
                register(into, dhd, dhd.getName(), file);
            }
            else
            {
                warn(file, "is not a Version=3 DHD type, skipping it");
            }
        }
        catch (final IOException | RuntimeException | StackOverflowError e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.SEVERE, "Unable to load DHD type " + file.getName() + ", skipping it", e);
        }
    }

    private static <T> void register(final Map<String, T> map, final T shape, final String name, final File file)
    {
        if (map.putIfAbsent(name, shape) != null)
        {
            warn(file, "names \"" + name + "\", which another file already has; this one is unavailable");
        }
    }

    private static void warn(final File file, final String what)
    {
        WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Shape file " + file.getName() + " " + what);
    }

    private static String[] read(final File file) throws IOException
    {
        if (file.length() > MAX_FILE_BYTES)
        {
            throw new IOException(file.getName() + " is over " + MAX_FILE_BYTES + " bytes; a shape file is far smaller");
        }
        return Files.readAllLines(file.toPath(), StandardCharsets.UTF_8).toArray(new String[0]);
    }
}
