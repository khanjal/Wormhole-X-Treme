package com.wormhole_xtreme.wormhole.model;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

import com.wormhole_xtreme.wormhole.WormholeXTreme;

/**
 * Brings the bundled gate shapes on a server up to this version, unless someone edited them.
 *
 * <p>Shapes are written out once and never overwritten, so a server that upgraded kept the old
 * geometry and light order for good. A copy that matches, line for line, a version some release
 * shipped was never touched by hand, and is replaced; anything else is left alone.
 */
final class ShippedShapes
{
    /** The bundled shapes, written out when missing and updated when untouched. */
    private static final String GATE_SHAPE = "Gate shape ";

    static final List<String> NAMES = List.of("Standard.shape", "Minimal.shape", "MinimalSignDial.shape",
        "Horizontal.shape", "Large.shape", "Grand.shape", "Massive.shape");

    /** The bundled DHD types, kept in {@code shapes/dhd} (plan #46, piece 4). */
    static final List<String> DHD_NAMES = List.of("Plain.shape", "Sign.shape");

    /**
     * Bundled files that stop being shipped at the switch ({@code StandardSignDial} and {@code HorizontalSignDial}; {@code Minimal}
     * and {@code MinimalSignDial} stay version 2 files until the owner decides how a one-cell ring is found). An
     * untouched copy is renamed {@code .old}; an edited one is left alone. The names live on as presets
     * ({@link ShapeAliases}).
     */
    static final List<String> RETIRED_NAMES = List.of("StandardSignDial.shape", "HorizontalSignDial.shape");

    /**
     * Bundled files that become {@code Version=3} rings at the switch (not {@code Minimal}: its one frame cell is a lit one, which
     * the version 3 rules cannot start a search from). A copy on a server that is still
     * a version 2 file, and is not what was shipped, keeps running as a legacy shape.
     */
    static final List<String> V3_RING_NAMES = List.of("Standard.shape", "Horizontal.shape", "Large.shape", "Grand.shape",
        "Massive.shape");

    /** What the list's lines call a DHD type's file, so it cannot be mistaken for a gate shape of the same name. */
    static final String DHD_KEY_PREFIX = "dhd/";

    /** The list of every shipped version, as {@code <file> <sha-256>} lines. */
    static final String SHIPPED_LIST = "/shapes/shipped-shapes.txt";

    /** What a shape file's name ends in. */
    private static final String SHAPE_EXTENSION = ".shape";

    /** What a replaced copy is renamed to, beside the new one. */
    static final String BACKUP_SUFFIX = ".old";

    /** Where the new copy is written before it takes the old one's place. */
    static final String INCOMING_SUFFIX = ".new";

    private ShippedShapes() {}

    /**
     * Replaces each bundled shape the folder holds as some earlier release wrote it.
     *
     * @param directory
     *            the gate shapes folder
     */
    static void updateUntouched(final File directory)
    {
        updateUntouched(directory, shippedVersions());
    }

    /**
     * The same, against a given list: with none to go on, nothing can be told apart from an edit.
     *
     * @param directory
     *            the gate shapes folder
     * @param shipped
     *            every {@code <file> <sha-256>} line the list holds
     */
    static void updateUntouched(final File directory, final Set<String> shipped)
    {
        if (shipped.isEmpty())
        {
            return;
        }
        for (final String name : NAMES)
        {
            updateOne(directory, "gate", "", name, shipped);
        }
    }

    /**
     * Replaces each bundled DHD type the folder holds as some earlier release wrote it, by the same rules
     * as the gate shapes. Does nothing while {@link #DHD_NAMES} is empty, and never creates the folder.
     *
     * @param directory
     *            the DHD types folder
     */
    static void updateUntouchedDhds(final File directory)
    {
        updateUntouchedDhds(directory, DHD_NAMES, shippedVersions());
    }

    /**
     * The same, against given names and list.
     *
     * @param directory
     *            the DHD types folder
     * @param names
     *            the bundled DHD files
     * @param shipped
     *            every {@code <key> <sha-256>} line the list holds, a DHD type's key being {@code dhd/<file>}
     */
    static void updateUntouchedDhds(final File directory, final List<String> names, final Set<String> shipped)
    {
        if (shipped.isEmpty() || !directory.isDirectory())
        {
            return;
        }
        for (final String name : names)
        {
            updateOne(directory, "dhd", DHD_KEY_PREFIX, name, shipped);
        }
    }

    /**
     * Writes out each bundled DHD type the folder does not have, creating the folder, so a new server and one upgrading
     * from 1.14 both have them. A file that is there is left for {@link #updateUntouchedDhds} to judge.
     *
     * @param directory
     *            the DHD types folder
     */
    static void restoreMissingDhds(final File directory)
    {
        restoreMissingDhds(directory, DHD_NAMES);
    }

    /**
     * The same, for given names.
     *
     * @param directory
     *            the DHD types folder
     * @param names
     *            the bundled DHD files
     */
    static void restoreMissingDhds(final File directory, final List<String> names)
    {
        if (names.isEmpty())
        {
            return;
        }
        if (!directory.isDirectory() && !directory.mkdirs())
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Could not create " + directory.getPath()
                + "; no DHD types will be written.");
            return;
        }
        for (final String name : names)
        {
            final File file = new File(directory, name);
            final String bundled = bundled("dhd", name);
            if (file.exists() || bundled == null)
            {
                continue;
            }
            try
            {
                Files.writeString(file.toPath(), bundled, StandardCharsets.UTF_8);
                WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, "Restored default DHD type: " + name);
            }
            catch (final IOException e)
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Could not write DHD type " + name, e);
            }
        }
    }

    /**
     * Retires the bundled files that are no longer shipped: one the folder holds as some release wrote it
     * is renamed to {@code .old} (never deleted), one that was edited is left exactly as it is.
     *
     * @param directory
     *            the gate shapes folder
     */
    static void retireUntouched(final File directory)
    {
        retireUntouched(directory, RETIRED_NAMES, shippedVersions());
    }

    /**
     * The same, against given names and list.
     *
     * @param directory
     *            the gate shapes folder
     * @param retired
     *            the file names no longer shipped
     * @param shipped
     *            every {@code <file> <sha-256>} line the list holds
     */
    static void retireUntouched(final File directory, final List<String> retired, final Set<String> shipped)
    {
        if (shipped.isEmpty())
        {
            return;
        }
        boolean retiredAny = false;
        for (final String name : retired)
        {
            retiredAny |= retireOne(directory, name, shipped) && ShapeAliases.resolve(name.replace(SHAPE_EXTENSION, "")).isPresent();
        }
        if (retiredAny)
        {
            // Said on the start that retires them and never again: the files are gone from the folder after it.
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, "The sign-dial gate shapes are no longer shipped: a sign gate is"
                + " now a ring with the Sign DHD type. Who may build and use them is unchanged: through 2.x the nodes"
                + " wormhole.build.standardsigndial, wormhole.build.horizontalsigndial and the matching wormhole.use"
                + " nodes still apply, and building with the Sign DHD also needs wormhole.build-dhd.sign (default true).");
        }
    }

    /**
     * One retired file: renamed to {@code .old} if untouched and its replacement is loaded, else left as it is.
     *
     * @return true if it was renamed
     */
    private static boolean retireOne(final File directory, final String name, final Set<String> shipped)
    {
        final File file = new File(directory, name);
        final File backup = new File(directory, name + BACKUP_SUFFIX);
        if (!file.isFile())
        {
            return false;
        }
        if (!standsInFor(directory, name, shipped))
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, GATE_SHAPE + name
                + " is no longer shipped, but the ring and DHD type that stand in for it are not both loaded here, so it was"
                + " left as it is and keeps working.");
            return false;
        }
        try
        {
            final String onDisk = hash(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            if (!shipped.contains(name + " " + onDisk))
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, GATE_SHAPE + name
                    + " is no longer shipped, but it has been edited, so it was left as it is and keeps working.");
            }
            else if (backup.isFile() && !shipped.contains(name + " "
                + hash(Files.readString(backup.toPath(), StandardCharsets.UTF_8))))
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, GATE_SHAPE + name
                    + " is no longer shipped, but " + name + BACKUP_SUFFIX + " is already there, so it was left. "
                    + "Move that aside and restart to retire it.");
            }
            else
            {
                // An .old that is a version the plugin shipped holds nothing of the user's, so it may be replaced,
                // as updateOne replaces one; anything else was skipped above.
                Files.move(file.toPath(), backup.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, GATE_SHAPE + name
                    + " is no longer shipped; it is kept as " + name + BACKUP_SUFFIX + ".");
                return true;
            }
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Could not retire gate shape " + name, e);
        }
        return false;
    }

    /**
     * Whether the ring and the DHD type an old paired name stands for will both be loaded: only then may the file of that
     * name go. An edited copy of the ring keeps the ring's name as a version 2 shape (so the new ring is not installed over it),
     * and with no ring there is nothing for the old name to stand for; the gates and builds that use it need the file.
     */
    private static boolean standsInFor(final File directory, final String fileName, final Set<String> shipped)
    {
        final java.util.Optional<ShapeAliases.Alias> alias = ShapeAliases.resolve(fileName.replace(SHAPE_EXTENSION, ""));
        if (alias.isEmpty())
        {
            return true;
        }
        final String ringFile = alias.get().ring() + SHAPE_EXTENSION;
        return V3_RING_NAMES.contains(ringFile) && DHD_NAMES.contains(alias.get().dhdType() + SHAPE_EXTENSION)
            && editedLegacyCopies(directory, List.of(ringFile), shipped).isEmpty() && !isLegacyOnDisk(directory, ringFile);
    }

    /**
     * Whether a file is there as a version 2 shape, whoever wrote it. An untouched 1.14 copy counts: when the owner's own
     * {@code .old} beside it made the update skip it, it stays version 2, and no ring of that name is loaded.
     * A file that is not there does not, as the missing ring is installed after the retiring.
     */
    private static boolean isLegacyOnDisk(final File directory, final String name)
    {
        final File file = new File(directory, name);
        if (!file.isFile())
        {
            return false;
        }
        try
        {
            return ShapeHeader.read(Files.readString(file.toPath(), StandardCharsets.UTF_8).split("\\R", -1)).kind()
                == ShapeKind.LEGACY;
        }
        catch (final IOException | RuntimeException e)
        {
            // Unreadable: not shown to be a ring, so the old file stays.
            return true;
        }
    }

    /**
     * Which of the shapes that become version 3 rings the folder holds as an edited version 2 file.
     * Such a copy keeps its name, so the new ring of that name is not installed over it.
     *
     * @param directory
     *            the gate shapes folder
     * @param ringNames
     *            the file names that become rings
     * @param shipped
     *            every {@code <file> <sha-256>} line the shipped list holds
     * @return the names of the edited legacy copies, in the order given
     */
    static List<String> editedLegacyCopies(final File directory, final List<String> ringNames, final Set<String> shipped)
    {
        final List<String> found = new java.util.ArrayList<>();
        for (final String name : ringNames)
        {
            final File file = new File(directory, name);
            if (!file.isFile())
            {
                continue;
            }
            try
            {
                final String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
                final String bundled = bundled(name);
                final boolean legacy = ShapeHeader.read(text.split("\\R", -1)).kind() == ShapeKind.LEGACY;
                // A copy some release shipped was never edited (the start may have skipped updating it because
                // its .old is somebody's own), so it is not reported as an edit.
                if (legacy && (bundled == null || !hash(text).equals(hash(bundled)))
                    && !shipped.contains(name + " " + hash(text)))
                {
                    found.add(name);
                }
            }
            catch (final IOException | RuntimeException e)
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Could not read gate shape " + name, e);
            }
        }
        return found;
    }

    /**
     * Says once, at startup, which edited copies are keeping the new ring of their name out.
     *
     * @param directory
     *            the gate shapes folder
     */
    static void noteLegacyCopies(final File directory)
    {
        noteLegacyCopies(directory, V3_RING_NAMES);
    }

    /**
     * The same, for given names.
     *
     * @param directory
     *            the gate shapes folder
     * @param ringNames
     *            the file names that become rings
     */
    static void noteLegacyCopies(final File directory, final List<String> ringNames)
    {
        final List<String> edited = editedLegacyCopies(directory, ringNames, shippedVersions());
        ringNames.stream().filter(n -> !edited.contains(n)).forEach(n -> forget(directory, LEGACY_NOTE + n));
        for (final String name : edited)
        {
            if (firstTimeFor(directory, LEGACY_NOTE + name))
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, GATE_SHAPE + name
                    + " is an edited copy that keeps working as a legacy shape, with its DHD built in, so this version's "
                    + name + " was not installed over it. Delete or rename it and restart to use the new one.");
            }
        }
    }

    /** The list of shapes already named in the log, so an edited file is spoken of once and not on every start. */
    private static final String NOTED_FILE = ".noted";

    /**
     * Whether a shape has not been named in the log before, remembering that it now has been. A folder that cannot be
     * written to is told every start, which is only noise.
     */
    private static final String LEGACY_NOTE = "legacy ";

    private static final String EDITED_NOTE = "edited ";

    /** Takes a name off the list, as its file is no longer what it was noted for, so a later edit is spoken of again. */
    private static void forget(final File directory, final String name)
    {
        final Path noted = new File(directory, NOTED_FILE).toPath();
        try
        {
            if (!Files.isRegularFile(noted))
            {
                return;
            }
            final List<String> seen = Files.readAllLines(noted, StandardCharsets.UTF_8);
            if (seen.contains(name))
            {
                Files.write(noted, seen.stream().filter(n -> !n.equals(name)).toList(), StandardCharsets.UTF_8);
            }
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Could not forget " + name, e);
        }
    }

    private static boolean firstTimeFor(final File directory, final String name)
    {
        final Path noted = new File(directory, NOTED_FILE).toPath();
        try
        {
            final List<String> seen = Files.isRegularFile(noted) ? Files.readAllLines(noted, StandardCharsets.UTF_8) : List.of();
            if (seen.contains(name))
            {
                return false;
            }
            Files.writeString(noted, name + System.lineSeparator(), StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Could not note " + name, e);
        }
        return true;
    }

    /**
     * Replaces one bundled shape if the folder holds it as some earlier release wrote it.
     *
     * <p>The new copy is written beside it first, the old one copied to {@code .old}, and only
     * then the new one moved over it, so at no point is there no shape: a failure anywhere
     * leaves the old one in place. A {@code .old} that is not itself a shipped version is
     * somebody's own backup, and is never overwritten -- that shape is left for this start.
     */
    private static void updateOne(final File directory, final String folder, final String keyPrefix, final String name,
        final Set<String> shipped)
    {
        final File file = new File(directory, name);
        final String current = bundled(folder, name);
        final String key = keyPrefix + name;
        if (!file.isFile() || (current == null))
        {
            return;
        }
        final Path incoming = new File(directory, name + INCOMING_SUFFIX).toPath();
        final File backup = new File(directory, name + BACKUP_SUFFIX);
        try
        {
            final String onDisk = hash(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            if (onDisk.equals(hash(current)) || shipped.contains(key + " " + onDisk))
            {
                forget(directory, EDITED_NOTE + name);
            }
            if (onDisk.equals(hash(current)))
            {
                return;
            }
            if (!shipped.contains(key + " " + onDisk))
            {
                // An edited version 2 copy of a ring is spoken of by noteLegacyCopies, once; naming it here as well
                // said the same thing twice on every start.
                if (!(keyPrefix.isEmpty() && V3_RING_NAMES.contains(name) && isLegacyOnDisk(directory, name))
                    && firstTimeFor(directory, EDITED_NOTE + name))
                {
                    WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, GATE_SHAPE + name
                        + " has been edited, so it was left as it is. Delete it and restart to get this version's.");
                }
                return;
            }
            if (backup.isFile() && !shipped.contains(key + " "
                + hash(Files.readString(backup.toPath(), StandardCharsets.UTF_8))))
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, GATE_SHAPE + name
                    + " was not updated, because " + name + BACKUP_SUFFIX
                    + " is not one this plugin wrote. Move it aside and restart to update.");
                return;
            }
            Files.writeString(incoming, current, StandardCharsets.UTF_8);
            Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            Files.move(incoming, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, "Updated gate shape " + name
                + " to this version; the old one is kept as " + name + BACKUP_SUFFIX + ".");
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Could not update gate shape " + name, e);
            try
            {
                Files.deleteIfExists(incoming);
            }
            catch (final IOException ignore)
            {
                // Best effort: a stray .new file is harmless, and the next start tries again.
            }
        }
    }

    /** @return the bundled copy of a shape with LF line endings, or null if the jar lacks it */
    static String bundled(final String name)
    {
        return bundled("gate", name);
    }

    /** @return the bundled copy of a file in one of the shape folders, LF line endings, or null if the jar lacks it */
    static String bundled(final String folder, final String name)
    {
        try (final InputStream is = WormholeXTreme.class.getResourceAsStream("/shapes/" + folder + "/" + name))
        {
            return (is == null) ? null : normalised(new String(is.readAllBytes(), StandardCharsets.UTF_8));
        }
        catch (final IOException e)
        {
            return null;
        }
    }

    /** @return every {@code <file> <sha-256>} line the list holds */
    static Set<String> shippedVersions()
    {
        return shippedVersions(WormholeXTreme.class.getResourceAsStream(SHIPPED_LIST));
    }

    /**
     * Reads a shipped list, which a jar built without it does not have.
     *
     * @param list
     *            the list, or null if it is missing
     * @return every {@code <file> <sha-256>} line it holds, or none
     */
    static Set<String> shippedVersions(final InputStream list)
    {
        final Set<String> versions = new HashSet<>();
        try (final InputStream is = list)
        {
            if (is == null)
            {
                return versions;
            }
            final BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null)
            {
                if (!line.isBlank() && !line.startsWith("#"))
                {
                    versions.add(line.trim());
                }
            }
        }
        catch (final IOException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Could not read the shipped shape list", e);
        }
        return versions;
    }

    /** @return the SHA-256 of a shape's text, line endings aside */
    static String hash(final String text)
    {
        try
        {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(normalised(text).getBytes(StandardCharsets.UTF_8)));
        }
        catch (final NoSuchAlgorithmException e)
        {
            throw new IllegalStateException("SHA-256 is missing from this Java", e);
        }
    }

    /** @return the text with every line ended by a single LF, as the plugin writes a shape */
    static String normalised(final String text)
    {
        final StringBuilder out = new StringBuilder(text.length());
        try (final BufferedReader reader = new BufferedReader(new StringReader(text)))
        {
            String line;
            while ((line = reader.readLine()) != null)
            {
                out.append(line).append('\n');
            }
        }
        catch (final IOException e)
        {
            throw new IllegalStateException(e);
        }
        return out.toString();
    }
}
