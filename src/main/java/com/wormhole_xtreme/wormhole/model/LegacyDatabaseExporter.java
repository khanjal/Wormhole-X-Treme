package com.wormhole_xtreme.wormhole.model;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;

import com.wormhole_xtreme.wormhole.logic.GateGrid;
import com.wormhole_xtreme.wormhole.logic.GateRederivation;
import com.wormhole_xtreme.wormhole.utils.DataLayout;
import com.wormhole_xtreme.wormhole.utils.PluginLog;

/**
 * Writes this server's gates out in the format {@link LegacyDatabaseImporter} reads.
 *
 * <p>The way back out for an admin who tries this fork and returns to the 2011 original, or runs
 * Dakto's build on a second server: both keep gates in one SQLite table, each gate a binary blob.
 * The blob is written at save version 8, the newest both understand, except for a gate with a custom
 * material: that is written as version 9, which names the material, because Dakto's reader takes a
 * version 8 ordinal for the length of a name and misreads the rest of the gate.
 *
 * <p>It writes a fresh database into a folder of its own under {@code exports/} and nothing
 * else: never into {@code WormholeXTremeDB}, which other forks share, and never to a live gate file.
 * Whatever the format cannot hold is reported rather than dropped silently.
 */
public final class LegacyDatabaseExporter
{
    /** The file the database is written to. */
    public static final String DB_NAME = "WormholeXTreme.sqlite";

    /** What those forks call the schema this table layout belongs to. */
    private static final int SCHEMA_VERSION = 8;

    /**
     * The shapes the older plugins can name. A gate on any other shape is skipped rather than
     * written under a name those plugins would not find. Matched case-insensitively, as they do.
     */
    // Pegasus and Destiny are kept from the first export, but neither older plugin's repository ships a shape of
    // either name (checked in piece 8); a gate under them can only have come in by import.
    private static final List<String> KNOWN_SHAPES = List.of("Standard", "Large", "Small", "Super",
        "Minimal", "Horizontal", "StandardSignDial", "LargeSignDial", "SmallSignDial",
        "SuperSignDial", "MinimalSignDial", "HorizontalSignDial", "Pegasus", "Destiny");

    /** Per-gate settings of this fork that the format has no place for. */
    public enum Dropped
    {
        USE_COST, DIAL_SPIN, IRIS_ANIMATION, MATERIAL_GROUP, FRAME_MATERIAL, DIAL_SIGN_TARGET,
        OWNER_UUID, OWNER_UNKNOWN,
        /** A DHD that does not stand at its ring's own spot: the older plugins re-detect from it and would not find the gate. */
        DHD_APART,
        /** A gate on a shape that is the original plugin's but not Dakto's ({@code Minimal}, {@code MinimalSignDial}). */
        DIFFERS_IN_DAKTO,
        /**
         * A fitting this fork added that the older plugins' shape has no cell for: the iris lever of a
         * {@code StandardSignDial} or {@code MinimalSignDial}, and the redstone points of any gate (no older shape has
         * a cell for them).
         */
        FITTINGS_LOST,
        /**
         * A fitting (iris lever, dial sign, name sign) that is not where the older plugins' shape of that name has it,
         * as on a gate built from a ring and a DHD type, whose fittings stand where the DHD type puts them.
         */
        FITTINGS_MOVED,
        /** A gate whose recorded blocks do not cover its ring, so where its DHD stands against the ring could not be checked. */
        DHD_UNCHECKED,
        /** A DHD turned away from its ring's facing: the older format keeps one facing for the gate. */
        DHD_TURNED,
        /** DHDs beyond the first: the older format holds one dial button per gate. */
        EXTRA_DHDS
    }

    /** Why an export could not run at all. */
    public enum Problem
    {
        NO_DRIVER, NO_FOLDER, WRITE_FAILED
    }

    /** What one export came to. */
    public static final class Result
    {
        private final File file;
        private final Problem problem;
        private final Object[] problemArgs;
        private int exported;
        private final List<String> skipped = new ArrayList<>();
        private final List<String> customMaterial = new ArrayList<>();
        private final Map<Dropped, Integer> dropped = new EnumMap<>(Dropped.class);

        Result(final File file, final Problem problem, final Object... problemArgs)
        {
            this.file = file;
            this.problem = problem;
            this.problemArgs = problemArgs;
        }

        /** @return the database written, or null if the export did not run */
        public File getFile() { return file; }

        /** @return what stopped the export entirely, or null if it ran */
        public Problem getProblem() { return problem; }

        /** @return the arguments that problem's message takes */
        public Object[] getProblemArgs() { return problemArgs.clone(); }

        /** @return how many gates were written */
        public int getExported() { return exported; }

        /** @return the gates left out and why, one line each */
        public List<String> getSkipped() { return skipped; }

        /** @return the gates written as version 9 for their custom material, which the 2011 original cannot read */
        public List<String> getCustomMaterialGates() { return customMaterial; }

        /** @return for each kind of setting lost, how many exported gates had one */
        public Map<Dropped, Integer> getDropped() { return dropped; }
    }

    /** Static helpers only. */
    private LegacyDatabaseExporter()
    {
    }

    /**
     * Writes every gate to a new database.
     *
     * @return what happened
     */
    public static Result export()
    {
        return export(LegacyDatabaseImporter.driverAvailable());
    }

    // Package-private so the no-driver refusal can be tested on a server that has one.
    static Result export(final boolean driverAvailable)
    {
        if (!driverAvailable)
        {
            return new Result(null, Problem.NO_DRIVER);
        }
        final File folder = newFolder();
        if (folder == null)
        {
            return new Result(null, Problem.NO_FOLDER, DataLayout.exports().toString());
        }
        final File file = new File(folder, DB_NAME);
        final Result result = new Result(file, null);

        final List<Stargate> gates = new ArrayList<>(StargateManager.getAllGatesUnsorted());
        gates.removeIf(Objects::isNull);
        gates.sort(Comparator.comparing(Stargate::getGateName, String.CASE_INSENSITIVE_ORDER));
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath()))
        {
            createSchema(db);
            db.setAutoCommit(false);
            writeGates(db, gates, result);
            db.commit();
        }
        catch (final SQLException | RuntimeException e)
        {
            // Not a half-made export left for somebody to mistake for a whole one.
            PluginLog.log(Level.WARNING, "Could not write " + file, e);
            discard(folder);
            return new Result(null, Problem.WRITE_FAILED, file.toString(), e.getMessage());
        }
        return result;
    }

    /** Removes the folder this export made, and what it put in it. */
    private static void discard(final File folder)
    {
        final File[] files = folder.listFiles();
        if (files != null)
        {
            for (final File made : files)
            {
                try
                {
                    Files.deleteIfExists(made.toPath());
                }
                catch (final IOException stuck)
                {
                    PluginLog.log(Level.WARNING, "Could not remove " + made, stuck);
                }
            }
        }
        try
        {
            Files.deleteIfExists(folder.toPath());
        }
        catch (final IOException stuck)
        {
            PluginLog.log(Level.WARNING, "Could not remove " + folder, stuck);
        }
    }

    /** A folder named for the moment, and never one that is already there. */
    private static File newFolder()
    {
        final String stamp = LocalDateTime.now(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        File folder = new File(DataLayout.exports(), stamp);
        for (int attempt = 2; folder.exists(); attempt++)
        {
            folder = new File(DataLayout.exports(), stamp + "-" + attempt);
        }
        return folder.mkdirs() ? folder : null;
    }

    /** The original's tables, with the extra columns the other fork reads. */
    private static void createSchema(final Connection db) throws SQLException
    {
        try (Statement ddl = db.createStatement())
        {
            ddl.executeUpdate("CREATE TABLE VersionInfo(Version INTEGER)");
            ddl.executeUpdate("CREATE TABLE StargateIndividualPermissions(PlayerName VARCHAR(255),"
                + " Permission VARCHAR(255), CONSTRAINT UNIQUE_PNAME UNIQUE (PlayerName))");
            ddl.executeUpdate("CREATE TABLE StargateGroupPermissions(GroupName VARCHAR(255),"
                + " Permission VARCHAR(255), CONSTRAINT UNIQUE_GNAME UNIQUE (GroupName))");
            ddl.executeUpdate("CREATE TABLE Configurations(Key VARCHAR(255), Value VARCHAR(255))");
            ddl.executeUpdate("CREATE TABLE Stargates (Id INTEGER PRIMARY KEY, Name VARCHAR(128) UNIQUE,"
                + " GateData BINARY, Network VARCHAR(255), World VARCHAR(512) DEFAULT '',"
                + " WorldName VARCHAR(255) DEFAULT '', WorldEnvironment VARCHAR(255) DEFAULT '',"
                + " Owner VARCHAR(255), GateShape VARCHAR(255) DEFAULT '',"
                + " Message VARCHAR(1024) DEFAULT '', VisitCount INTEGER DEFAULT 0)");
            // One row per schema step, as a database that grew up through them holds.
        }
        try (PreparedStatement versions = db.prepareStatement("INSERT INTO VersionInfo (Version) VALUES (?)"))
        {
            for (int version = 1; version <= SCHEMA_VERSION; version++)
            {
                versions.setInt(1, version);
                versions.addBatch();
            }
            versions.executeBatch();
        }
    }

    /** Hands out the ids: a gate's own where it has a usable one, else the lowest free, in the order asked. */
    private static final class Ids
    {
        private final Set<Long> taken = new HashSet<>();
        private final Set<Long> assigned = new HashSet<>();
        private long next = 1;

        Ids(final List<Stargate> gates)
        {
            gates.forEach(gate -> taken.add(gate.getGateId()));
        }

        long assign(final long own)
        {
            if ((own > 0) && assigned.add(own))
            {
                return own;
            }
            while (taken.contains(next) || assigned.contains(next))
            {
                next++;
            }
            assigned.add(next);
            return next;
        }
    }

    private static void writeGates(final Connection db, final List<Stargate> gates, final Result result)
        throws SQLException
    {
        final Ids ids = new Ids(gates);
        try (PreparedStatement insert = db.prepareStatement("INSERT INTO Stargates (Id, Name, GateData,"
            + " Network, World, WorldName, WorldEnvironment, Owner, GateShape, VisitCount)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)"))
        {
            for (final Stargate gate : gates)
            {
                if (addRow(insert, gate, ids, result))
                {
                    result.exported++;
                    countDropped(gate, ownerName(gate), result.dropped);
                }
            }
            insert.executeBatch();
        }
    }

    /**
     * Queues one gate's row, or says why it cannot be.
     *
     * @return true if the gate was queued
     */
    private static boolean addRow(final PreparedStatement insert, final Stargate gate, final Ids ids,
        final Result result) throws SQLException
    {
        final ExportShape named = exportShape(gate);
        final String shape = named.name();
        final String refusal = (named.refusal() != null) ? named.refusal() : whyNotExportable(gate, shape);
        if (refusal != null)
        {
            result.skipped.add(gate.getGateName() + ": " + refusal);
            return false;
        }
        final byte[] data = GateSerializer.stargateToLegacyBinary(gate);
        if (data == null)
        {
            result.skipped.add(gate.getGateName() + ": its gate data could not be encoded");
            return false;
        }
        bind(insert, ids.assign(gate.getGateId()), gate, data, shape);
        insert.addBatch();
        if (GateSerializer.hasCustomMaterial(gate))
        {
            result.customMaterial.add(gate.getGateName());
        }
        return true;
    }

    private static void bind(final PreparedStatement insert, final long id, final Stargate gate,
        final byte[] data, final String shape) throws SQLException
    {
        final World world = gate.getGateWorld();
        insert.setLong(1, id);
        insert.setString(2, gate.getGateName());
        insert.setBytes(3, data);
        insert.setString(4, (gate.getGateNetwork() == null) ? "" : gate.getGateNetwork().getNetworkName());
        // The high half of the world's UUID, which is how the other fork records it.
        insert.setString(5, String.valueOf(world.getUID().getMostSignificantBits()));
        insert.setString(6, world.getName());
        insert.setString(7, String.valueOf(world.getEnvironment()));
        insert.setString(8, ownerName(gate));
        insert.setString(9, shape);
    }

    /**
     * The name the older format keeps for the owner: the stored one, else a legacy name-owner as it
     * is, else the name of the account an id belongs to. Null when none can be found.
     */
    static String ownerName(final Stargate gate)
    {
        final String stored = gate.getStoredGateOwnerName();
        if (stored != null)
        {
            return stored;
        }
        final String owner = gate.getGateOwner();
        if ((owner == null) || !isUuid(owner))
        {
            return owner;
        }
        try
        {
            return Bukkit.getOfflinePlayer(UUID.fromString(owner)).getName();
        }
        catch (final RuntimeException refused)
        {
            // A server that will not look an account up leaves the owner unnamed, and counted.
            return null;
        }
    }

    /** Why this gate cannot be written, or null if it can. */
    private static String whyNotExportable(final Stargate gate, final String shape)
    {
        if (shape == null)
        {
            return "its shape \"" + gate.getGateShapeName() + "\" is not one the older plugins know";
        }
        if (gate.getGateWorld() == null)
        {
            return "its world is not loaded";
        }
        if (gate.getGateName().isEmpty())
        {
            return "no name";
        }
        return null;
    }

    /**
     * Whether this fork's shape of a name is the one an older plugin ships under it.
     *
     * @param original
     *            the original plugin's ({@code Wormhole-X-Treme/Wormhole-X-Treme}, {@code GateShapes/3d})
     * @param dakto
     *            Dakto's ({@code Daktoo/Wormhole-X-Treme}, {@code resources/GateShapes})
     */
    record MatchesOlder(boolean original, boolean dakto) {}

    /**
     * Compared cell for cell in every frame, portal, entry, activation, dial and name-sign cell, against this fork's
     * 1.14 files. The light order, the woosh and the iris and redstone cells this fork added are not compared (the one
     * place an added iris cell matters, a sign dial's, is listed as {@link Dropped#FITTINGS_LOST}). {@code Minimal}
     * and {@code MinimalSignDial} are the original's cell for cell but not Dakto's: his stand the activation cell a
     * block nearer the entry cell and add a name sign. {@code Large} is not here: the original has none and Dakto's
     * is a 13 by 7 ring where this fork's is 10 by 10, so it matches neither.
     */
    private static final Map<String, MatchesOlder> LOADED_SHAPE_MATCHES = Map.of(
        "standard", new MatchesOlder(true, true),
        "horizontal", new MatchesOlder(true, true),
        "standardsigndial", new MatchesOlder(true, true),
        "horizontalsigndial", new MatchesOlder(true, true),
        "minimal", new MatchesOlder(true, false),
        "minimalsigndial", new MatchesOlder(true, false));

    /**
     * The shape name a gate is written under, and why not if it has none.
     *
     * @param name
     *            the name the older plugins know the gate by, or null
     * @param refusal
     *            why the gate cannot be written, or null
     */
    record ExportShape(String name, String refusal) {}

    /**
     * Never a name an older plugin would load as a different shape. A gate on a ring is written under the older name of
     * its ring and DHD type ({@code Standard} + {@code Sign} is {@code StandardSignDial}) where there is one and that
     * shape is the same as this fork's. A shape this server has loaded under a name that is also an older plugin's is
     * written if it matches at least one of the two plugins' (see {@link #LOADED_SHAPE_MATCHES}; {@link Dropped#DIFFERS_IN_DAKTO}
     * lists the gates the other would misread); a shape that matches neither is left out and the reason listed. A
     * name this server has no shape of came in from an older plugin's database (the importer keeps it) and goes back
     * under the name it came with.
     */
    static ExportShape exportShape(final Stargate gate)
    {
        final String shapeName = gate.getGateShapeName();
        final boolean ring = shapeName != null
            && V3ShapeRegistry.getRings().keySet().stream().anyMatch(shapeName::equalsIgnoreCase);
        String name = shapeName;
        if (ring)
        {
            final String type = gate.getDhdType();
            if (DhdTypes.SIGN.equalsIgnoreCase(type))
            {
                name = ShapeAliases.nameFor(shapeName, type).orElse(null);
            }
            else if (!DhdTypes.PLAIN.equalsIgnoreCase(type))
            {
                name = null;
            }
            if (name == null)
            {
                return new ExportShape(null, "its ring \"" + shapeName + "\" with a " + type
                    + " DHD has no name the older plugins know");
            }
        }
        final String known = canonicalShape(name);
        if (known == null)
        {
            return new ExportShape(null, null);
        }
        if (isLoadedHere(known) && !LOADED_SHAPE_MATCHES.containsKey(known.toLowerCase(java.util.Locale.ROOT)))
        {
            return new ExportShape(null, "this server's " + known
                + " is neither the original plugin's shape of that name nor Dakto's (a gate imported from Dakto's cannot"
                + " be told from one built on this server's, so it is left out too)");
        }
        return new ExportShape(known, null);
    }

    /** Whether a shape of this name is loaded here, as a version 2 shape or a ring. */
    private static boolean isLoadedHere(final String name)
    {
        return StargateShapeRegistry.getStargateShapes().keySet().stream().anyMatch(name::equalsIgnoreCase)
            || V3ShapeRegistry.getRings().keySet().stream().anyMatch(name::equalsIgnoreCase);
    }

    /** @return the shape under the name the older plugins use, or null if they have none of that name */
    static String canonicalShape(final String name)
    {
        for (final String known : KNOWN_SHAPES)
        {
            if (known.equalsIgnoreCase(name))
            {
                return known;
            }
        }
        return null;
    }

    static void countDropped(final Stargate gate, final String name, final Map<Dropped, Integer> dropped)
    {
        count(dropped, Dropped.USE_COST, gate.getGateUseCost() != null);
        count(dropped, Dropped.DIAL_SPIN, gate.getGateDialSpin() != null);
        count(dropped, Dropped.IRIS_ANIMATION, gate.getGateIrisAnimation() != null);
        count(dropped, Dropped.MATERIAL_GROUP, gate.isGateMaterialGroupChosen());
        count(dropped, Dropped.FRAME_MATERIAL, gate.getGateFrameMaterialHint() != null);
        count(dropped, Dropped.DIAL_SIGN_TARGET, gate.getGateDialSignTargetName() != null);
        count(dropped, Dropped.OWNER_UUID, isUuid(gate.getGateOwner()));
        count(dropped, Dropped.OWNER_UNKNOWN, isUuid(gate.getGateOwner()) && (name == null));
        final String written = exportShape(gate).name();
        final MatchesOlder matches = (written != null && isLoadedHere(written))
            ? LOADED_SHAPE_MATCHES.get(written.toLowerCase(java.util.Locale.ROOT)) : null;
        count(dropped, Dropped.DIFFERS_IN_DAKTO, matches != null && !matches.dakto());
        count(dropped, Dropped.FITTINGS_LOST, written != null && ((isPresent(gate.getGateIrisLeverBlock())
            && ("StandardSignDial".equals(written) || "MinimalSignDial".equals(written)))
            || gate.getGateRedstoneDialActivationBlock() != null || gate.getGateRedstoneSignActivationBlock() != null
            || gate.getGateRedstoneGateActivatedBlock() != null));
        count(dropped, Dropped.FITTINGS_MOVED, written != null && fittingsMoved(gate, written));
        final DhdSpot spot = dhdSpot(gate);
        count(dropped, Dropped.DHD_APART, spot == DhdSpot.APART);
        count(dropped, Dropped.DHD_UNCHECKED, spot == DhdSpot.UNKNOWN);
        count(dropped, Dropped.DHD_TURNED, spot != DhdSpot.NOT_A_RING_GATE && gate.getDhdFacing() != null
            && gate.getDhdFacing() != gate.getGateFacing());
        count(dropped, Dropped.EXTRA_DHDS, gate.getDhds().size() > 1);
    }

    /**
     * Where the older plugins' shape of each name has its fittings, as {layers further in, rows up, columns along the grid's right, which count from the shape's right edge}
     * from the {@code :A} cell (read from the 1.14 files, which the original plugin's match; the tests check this table
     * against them). A name is absent where its shape has no such cell.
     */
    static final Map<String, Map<String, int[]>> OLDER_FITTINGS = Map.of(
        "standard", Map.of("N", new int[] { -3, 1, 5 }, "IA", new int[] { 0, -1, 0 }),
        "standardsigndial", Map.of("N", new int[] { -3, 1, 5 }, "D", new int[] { 0, 0, -1 }, "IA", new int[] { 0, -1, 0 }),
        "minimal", Map.of("IA", new int[] { 0, -1, 0 }),
        "minimalsigndial", Map.of("D", new int[] { 0, 0, -1 }, "IA", new int[] { 0, -1, 0 }),
        "horizontal", Map.of("N", new int[] { 0, 0, -1 }, "IA", new int[] { 0, 0, -2 }),
        "horizontalsigndial", Map.of("N", new int[] { -1, 0, 1 }, "D", new int[] { 0, 0, -1 }, "IA", new int[] { 0, 0, -2 }));

    /**
     * Whether any fitting the gate recorded (iris lever, dial sign, name sign) stands somewhere other than the older
     * plugins' shape of this name puts it, measured from the DHD's holder. A gate built from a version 2 shape of that
     * name has them where the shape says, so none is moved; one built from a ring and a DHD type has the DHD type's
     * (the iris lever under the button, not beside it).
     */
    static boolean fittingsMoved(final Stargate gate, final String written)
    {
        final Map<String, int[]> expected = OLDER_FITTINGS.get(written.toLowerCase(java.util.Locale.ROOT));
        final Block button = gate.getGateDialLeverBlock();
        final org.bukkit.block.BlockFace face = gate.getDhdBorneFacing();
        if (expected == null || button == null || face == null)
        {
            return false;
        }
        final org.bukkit.block.BlockFace right = com.wormhole_xtreme.wormhole.utils.WorldUtils
            .getPerpendicularRightDirection(face);
        final int hx = button.getX() - face.getModX();
        final int hy = button.getY() - face.getModY();
        final int hz = button.getZ() - face.getModZ();
        final int[] holder = { hx, hy, hz };
        return stands(gate.getGateIrisLeverBlock(), expected.get("IA"), holder, face, right, 1)
            || stands(gate.getGateDialSignBlock(), expected.get("D"), holder, face, right, 1)
            || stands(gate.getGateNameBlockHolder(), expected.get("N"), holder, face, right, 0);
    }

    /**
     * A missing fitting is null only until the gate is saved: it is written as twelve zero bytes and read back as the
     * block at 0,0,0, so that block is taken as absent.
     */
    private static boolean isPresent(final Block fitting)
    {
        return fitting != null && (fitting.getX() != 0 || fitting.getY() != 0 || fitting.getZ() != 0);
    }

    /** True if a recorded fitting is somewhere other than the offset from the holder says; a missing one is not. */
    private static boolean stands(final Block fitting, final int[] offset, final int[] holder,
        final org.bukkit.block.BlockFace face, final org.bukkit.block.BlockFace right, final int outward)
    {
        if (!isPresent(fitting) || offset == null)
        {
            return false;
        }
        final int hx = holder[0];
        final int hy = holder[1];
        final int hz = holder[2];
        final int layers = offset[0] + outward;
        return fitting.getX() != hx + (layers * face.getModX()) + (offset[2] * right.getModX())
            || fitting.getY() != hy + offset[1]
            || fitting.getZ() != hz + (layers * face.getModZ()) + (offset[2] * right.getModZ());
    }

    /** Where a gate's DHD stands against its ring's own {@code :DHD} spot. */
    enum DhdSpot
    {
        /** Not a gate on a ring, or a ring with no spot, or a gate with no DHD: nothing to say. */
        NOT_A_RING_GATE,
        AT_SPOT,
        APART,
        /** The gate's recorded blocks do not cover its ring, so no verdict is safe. */
        UNKNOWN
    }

    /**
     * Whether the gate's DHD stands at its ring's {@code :DHD} spot. The ring is laid on the gate's recorded blocks
     * (nothing is read from the world, so an unloaded chunk changes nothing); the holder is the stored button less the
     * way it faces. Per gate that is the frame cells times the recorded blocks, in two facings, each a set lookup:
     * about 45,000 lookups for a {@code Massive}, so 1,000 of them cost in the order of a second on the main thread,
     * which the export already holds for its writes. Only a gate that has a ring and a DHD pays it.
     */
    static DhdSpot dhdSpot(final Stargate gate)
    {
        final String shapeName = gate.getGateShapeName();
        final RingShape ring = (shapeName == null) ? null : V3ShapeRegistry.getRings().entrySet().stream()
            .filter(e -> e.getKey().equalsIgnoreCase(shapeName)).map(Map.Entry::getValue).findFirst().orElse(null);
        final Block button = gate.getGateDialLeverBlock();
        final org.bukkit.block.BlockFace face = gate.getDhdBorneFacing();
        if (ring == null || !ring.hasDhdSpot() || button == null || face == null)
        {
            return DhdSpot.NOT_A_RING_GATE;
        }
        final GateRederivation.Layout layout = GateRederivation.layoutFor(gate, ring);
        if (layout == null || layout.cells() == 0 || layout.covered() != layout.cells())
        {
            return DhdSpot.UNKNOWN;
        }
        final GateGrid grid = layout.grid();
        final int[] p = ring.getDhdPosition();
        final boolean there = grid.x(ring.getDhdLayer(), p[2]) == button.getX() - face.getModX()
            && grid.y(p[1]) == button.getY() - face.getModY()
            && grid.z(ring.getDhdLayer(), p[2]) == button.getZ() - face.getModZ();
        return there ? DhdSpot.AT_SPOT : DhdSpot.APART;
    }

    private static void count(final Map<Dropped, Integer> dropped, final Dropped kind, final boolean has)
    {
        if (has)
        {
            dropped.merge(kind, 1, Integer::sum);
        }
    }

    private static boolean isUuid(final String owner)
    {
        if (owner == null)
        {
            return false;
        }
        try
        {
            UUID.fromString(owner);
            return true;
        }
        catch (final IllegalArgumentException name)
        {
            return false;
        }
    }
}
