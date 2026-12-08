package com.wormhole_xtreme.wormhole.model;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.yaml.snakeyaml.Yaml;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.utils.DataLayout;
import com.wormhole_xtreme.wormhole.utils.PluginLog;
import com.wormhole_xtreme.wormhole.utils.YamlMaps;
import com.wormhole_xtreme.wormhole.utils.YamlStore;

import java.nio.file.Files;

import com.wormhole_xtreme.wormhole.config.ConfigManager;
import com.wormhole_xtreme.wormhole.logic.DialSpinPattern;

/**
 * Simple per-gate YAML manager.
 * Stores a small YAML file per gate containing metadata and GateData as base64 bytes.
 */
public class StargateYamlManager
{
    private static final String OWNER_UUID_KEY = "OwnerUUID";
    /** How a log line names a gate. */
    private static final String GATE_QUOTE = "Gate \"";

    /** What a warning says of a value in a gate file that no setting takes, after the gate's name. */
    private static final String UNKNOWN_VALUE = "\" has an unknown ";
    /** The gate's own ring pattern (#366); absent when it follows its group and the server. */
    static final String DIAL_SPIN_KEY = "DialSpin";
    /** The gate's own iris animation (#427); absent when it follows its group and the server. */
    static final String IRIS_ANIMATION_KEY = "IrisAnimation";

    /** The gate a sign-dialled gate's sign points at, by name; absent until the sign has been used (#706). */
    static final String DIAL_SIGN_TARGET_KEY = "DialSignTarget";
    /** What a trip through the gate costs, written only when the gate has a cost of its own (#632). */
    static final String USE_COST_KEY = "UseCost";
    /** The group chosen with {@code gate edit group} (#441); absent when it is read off the frame. */
    static final String MATERIAL_GROUP_KEY = "MaterialGroup";
    /** The frame block type, so bStats can count a gate whose chunk is not loaded; the world still wins once it is. */
    static final String FRAME_MATERIAL_KEY = "FrameMaterial";
    /** Anything that is not safe in a file name, replaced with an underscore. */
    private static final String UNSAFE_IN_FILENAME = "[^a-zA-Z0-9._-]";

    /** Static helpers only; never instantiated. */
    private StargateYamlManager()
    {
    }

    public static File getGatesDir()
    {
        return DataLayout.gates();
    }

    public static void loadStargates(final Server server)
    {
        loadStargates(server, getGatesDir());
    }

    /**
     * Reads every gate file in a given directory.
     *
     * <p>Split out from {@link #loadStargates(Server)} for the same reason
     * {@link #saveStargate(Stargate, File)} was: {@link #getGatesDir()} resolves to a real
     * directory, so a test that reads or writes gate files needs somewhere else to point.
     *
     * @param server
     *            the server, used to look worlds up by name
     * @param gatesDir
     *            the directory to read from
     */
    static void loadStargates(final Server server, final File gatesDir)
    {
        if (!gatesDir.exists())
        {
            gatesDir.mkdirs();
            return;
        }

        final File[] files = gatesDir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml") || name.toLowerCase(Locale.ROOT).endsWith(".yaml"));
        if (files == null)
        {
            return;
        }
        final Yaml yaml = new Yaml();
        int loaded = 0;
        int movedExits = 0;
        final List<Stargate> read = new ArrayList<>();
        for (final File f : files)
        {
            // Per file: the gates directory is read on startup, and one corrupted file
            // taking the whole load down would lose every gate on the server.
            try (FileInputStream in = new FileInputStream(f))
            {
                final Stargate s = readGate(in, yaml, server);
                if (s == null)
                {
                    continue;
                }
                // Gates written before the arrival point was moved clear of the ring still
                // land travellers inside the portal, and loading restores what was stored
                // rather than recomputing it.
                if (s.normalizeGatePlayerTeleportLocation())
                {
                    movedExits++;
                }
                StargateManager.addStargate(s);
                loaded++;
                read.add(s);
            }
            catch (final Exception e)
            {
                if (WormholeXTreme.getThisPlugin() != null)
                {
                    WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Failed to load gate from " + f.getName(), e);
                }
            }
        }
        settleAll(read, gatesDir);
        reportLoad(loaded, movedExits, gatesDir);
    }

    /**
     * Settles every gate saved mid-dial, and saves it settled so the next restart finds nothing
     * to do. After the load's loop: on Windows a file still open for reading cannot be replaced.
     */
    private static void settleAll(final List<Stargate> gates, final File gatesDir)
    {
        for (final Stargate s : gates)
        {
            if (settleIfSavedMidDial(s))
            {
                saveStargate(s, gatesDir);
            }
        }
    }

    /**
     * Builds one gate from an open gate file.
     *
     * @return the gate, or null if the file describes none
     */
    private static Stargate readGate(final FileInputStream in, final Yaml yaml, final Server server)
    {
        final Map<String, Object> map = YamlMaps.asMap(yaml.load(in));
        final String gateDataB64 = (String) map.get("GateData");
        if (gateDataB64 == null)
        {
            return null;
        }
        final String name = (String) map.getOrDefault("Name", "");
        final String worldName = (String) map.getOrDefault("WorldName", "");
        final byte[] data = Base64.getDecoder().decode(gateDataB64);
        final Stargate s = GateSerializer.parseVersionedData(data, server.getWorld(worldName), name, null);
        if (s == null)
        {
            return null;
        }
        applyOwner(s, ownerIdFrom(map), (String) map.getOrDefault("OwnerName", ""));
        applyNetwork(s, (String) map.getOrDefault("Network", ""));
        applyShape(s, (String) map.getOrDefault("GateShape", ""), name);
        applyDhdType(s, map.get(DHD_TYPE_KEY));
        applyDhdFacing(s, map.get(DHD_FACING_KEY));
        s.setGateDialSpin(dialSpinFrom(map.get(DIAL_SPIN_KEY), name));
        s.setGateIrisAnimation(irisAnimationFrom(map.get(IRIS_ANIMATION_KEY), name));
        s.setGateUseCost(useCostFrom(map.get(USE_COST_KEY), name));
        s.setGateDialSignTargetName((map.get(DIAL_SIGN_TARGET_KEY) == null) ? null : String.valueOf(map.get(DIAL_SIGN_TARGET_KEY)));
        s.setGateFrameMaterialHint(frameMaterialFrom(map.get(FRAME_MATERIAL_KEY)));
        applyChosenGroup(s, map.get(MATERIAL_GROUP_KEY), name);
        return s;
    }

    /**
     * Brings a gate saved open or lit back to idle; a clean shutdown closes every gate before
     * saving, so such a file means a crash, or one written before the lights were saved unlit.
     *
     * @return true if the gate needed it, and so needs saving
     */
    static boolean settleIfSavedMidDial(final Stargate s)
    {
        if (!s.isGateActive() && !s.isGateLightsActive())
        {
            return false;
        }
        // Past the load's own catch: the gate is loaded, and a block that will not take the
        // idle state must not read as a gate that failed to.
        try
        {
            StargateLifecycle.settleAfterLoad(s);
        }
        catch (final Exception | LinkageError e)
        {
            PluginLog.log(Level.WARNING, GATE_QUOTE + s.getGateName() + "\" was saved mid-dial and could not be put back to idle.", e);
        }
        return true;
    }

    /** A gate file's frame material, or null when it has none or names no material; it is only a hint. */
    private static Material frameMaterialFrom(final Object raw)
    {
        return (raw == null) ? null : Material.matchMaterial(String.valueOf(raw));
    }

    /**
     * Puts a gate back on the group {@code gate edit group} chose for it; a name no group answers
     * to is said out loud, and the group is read off the frame as for any other gate.
     */
    private static void applyChosenGroup(final Stargate s, final Object raw, final String gateName)
    {
        if (raw == null)
        {
            return;
        }
        final MaterialGroup group = MaterialGroupRegistry.getGroup(String.valueOf(raw));
        if (group == null)
        {
            PluginLog.log(Level.WARNING, GATE_QUOTE + gateName + "\" is on material group \"" + raw
                + "\", which no longer exists; it follows its frame.");
            return;
        }
        s.chooseGateMaterialGroup(group);
    }

    /**
     * A gate file's iris animation, or null to follow the group and the server; a name no animation
     * answers to is said out loud.
     */
    private static String irisAnimationFrom(final Object raw, final String gateName)
    {
        if (raw == null)
        {
            return null;
        }
        final String animation = ConfigManager.parseIrisAnimation(String.valueOf(raw));
        if (animation == null)
        {
            PluginLog.log(Level.WARNING, GATE_QUOTE + gateName + UNKNOWN_VALUE + IRIS_ANIMATION_KEY + " \"" + raw
                + "\"; it follows its group and gate-iris-animation.");
        }
        return animation;
    }

    private static Double finiteAmount(final double cost)
    {
        return (Double.isNaN(cost) || Double.isInfinite(cost) || (cost < 0)) ? null : Double.valueOf(cost);
    }

    /** A gate file's own use cost, or null to follow its shape and {@code economy-use-cost}; one that is not an amount is said. */
    private static Double useCostFrom(final Object raw, final String gateName)
    {
        if (raw == null)
        {
            return null;
        }
        // A number is taken as it is: YAML writes 1.0E7 for ten million, which is a number but not a plain amount.
        final Double cost = (raw instanceof Number number) ? finiteAmount(number.doubleValue())
            : StargateShape.parseCost(String.valueOf(raw));
        if (cost == null)
        {
            PluginLog.log(Level.WARNING, GATE_QUOTE + gateName + UNKNOWN_VALUE + USE_COST_KEY + " \"" + raw
                + "\"; it follows its shape and economy-use-cost.");
        }
        return cost;
    }

    /**
     * A gate file's ring pattern, or null to follow the group and the server; a name no pattern
     * answers to is said out loud, as a group's is.
     */
    private static DialSpinPattern dialSpinFrom(final Object raw,
        final String gateName)
    {
        if (raw == null)
        {
            return null;
        }
        final DialSpinPattern pattern =
            DialSpinPattern.parse(String.valueOf(raw));
        if (pattern == null)
        {
            PluginLog.log(Level.WARNING, GATE_QUOTE + gateName + UNKNOWN_VALUE + DIAL_SPIN_KEY + " \"" + raw
                + "\"; it follows its group and gate-dial-spin.");
        }
        return pattern;
    }

    /**
     * The YAML key of the gate's DHD type. Optional: a file without it is inferred, and a build that
     * does not know the key ignores it (the loader reads named keys from a map).
     */
    static final String DHD_TYPE_KEY = "DhdType";

    /** The YAML key of the way the DHD's button faces; written only for a gate whose DHD was found apart from its ring. */
    static final String DHD_FACING_KEY = "DhdFacing";

    /**
     * Sets the DHD's facing a file records; anything that is not a block face is ignored.
     *
     * @param s
     *            the gate being loaded
     * @param value
     *            what the file holds under {@link #DHD_FACING_KEY}
     */
    static void applyDhdFacing(final Stargate s, final Object value)
    {
        if (value instanceof String name)
        {
            try
            {
                s.setDhdFacing(org.bukkit.block.BlockFace.valueOf(name.trim().toUpperCase(java.util.Locale.ROOT)));
            }
            catch (final IllegalArgumentException notAFace)
            {
                // Left unset: the button's own block data answers instead.
            }
        }
    }

    /**
     * Sets the DHD type a file records; an absent, empty or non-text value leaves the gate to infer it.
     *
     * @param s
     *            the gate being loaded
     * @param value
     *            what the file holds under {@link #DHD_TYPE_KEY}
     */
    static void applyDhdType(final Stargate s, final Object value)
    {
        if (value instanceof String type && !type.trim().isEmpty())
        {
            s.setDhdType(type.trim());
        }
    }

    /**
     * Puts the gate's shape back, by the name the file records.
     *
     * <p>The name has always been written; nothing ever read it. So every gate came back
     * from disk carrying the placeholder shape {@link Stargate}'s constructor installs --
     * which reports itself as "Standard" and is not a {@link Stargate3DShape} at all. Three
     * things followed from that, all of them silent:
     *
     * <ul>
     * <li>Saving the gate again wrote {@code GateShape: Standard} over whatever it really
     * was, so one restart and one save turned every gate on the server into a Standard one
     * as far as its file was concerned.</li>
     * <li>A shape that pins a material lost it. {@code HorizontalSignDial} sets
     * {@code IRIS_MATERIAL=GLASS} because you look down through that gate, and the
     * placeholder names no material outright, so after a restart the iris resolved through
     * the palette like any other gate's.</li>
     * <li>Woosh and light timings fell back to the placeholder's rather than the shape's,
     * and every {@code instanceof Stargate3DShape} test in the plugin was false for a loaded
     * gate.</li>
     * </ul>
     *
     * <p>A name that no longer matches any shape in the folder is kept rather than resolved
     * -- an admin who renames a shape file should not find their gates rewritten to
     * "Standard" as the price -- and said out loud, because a gate whose shape is missing
     * cannot be re-derived by {@code /wormhole regenerate} and that is worth knowing before
     * somebody tries.
     *
     * @param s
     *            the gate being loaded
     * @param shapeName
     *            the shape name the file records, or empty for a file too old to have one
     * @param gateName
     *            the gate's name, for the log line
     */
    static void applyShape(final Stargate s, final String shapeName, final String gateName)
    {
        if ((shapeName == null) || shapeName.isEmpty())
        {
            return;
        }
        StargateShape shape = StargateShapeRegistry.getStargateShape(shapeName);
        if (shape == null)
        {
            shape = V3ShapeRegistry.getRings().get(shapeName);
        }
        if (shape == null)
        {
            shape = applyAlias(s, shapeName);
        }
        if (shape != null)
        {
            s.setGateShape(shape);
            return;
        }
        s.setGateShapeName(shapeName);
        // PluginLog rather than a guarded prettyLog: #249 added it to carry the null-plugin
        // check once instead of at every call site, which is the asymmetry #45 reported.
        PluginLog.log(Level.WARNING,
            GATE_QUOTE + gateName + "\" was built from shape \"" + shapeName
                + "\", which is not in the shapes folder. The gate still works; its shape"
                + " name is kept as it is, and it cannot be regenerated until the shape is back.");
    }

    /**
     * A gate saved under an old paired name ({@code StandardSignDial}) is its ring with its DHD type: the ring is the
     * shape and the type is the gate's, unless the file names one of its own, which is read after this. It is written
     * as the ring and the type the next time the gate is saved.
     *
     * @return the ring, or null if the name is no old name or its ring or type is not loaded
     */
    private static StargateShape applyAlias(final Stargate s, final String shapeName)
    {
        final ShapeAliases.Resolution resolved = ShapeAliases.expand(shapeName);
        if (resolved.alias() == null)
        {
            return null;
        }
        final StargateShape ring = V3ShapeRegistry.getRings().get(resolved.alias().ring());
        // The type only with its ring: a gate whose ring is not loaded keeps its old name, and nothing about it changes.
        if (ring != null)
        {
            s.setDhdType(V3ShapeRegistry.getDhds().keySet().stream()
                .filter(type -> type.equalsIgnoreCase(resolved.alias().dhdType())).findFirst().orElse(resolved.alias().dhdType()));
        }
        return ring;
    }

    /**
     * Who owns the gate, by whichever field the file carries.
     *
     * <p>OwnerUUID is what is written now. A file old enough to predate it names the owner
     * in Owner instead, as a plain player name.
     */
    private static String ownerIdFrom(final Map<String, Object> map)
    {
        final String ownerUuid = (String) map.getOrDefault(OWNER_UUID_KEY, "");
        if ((ownerUuid != null) && !ownerUuid.isEmpty())
        {
            return ownerUuid;
        }
        return (String) map.getOrDefault("Owner", "");
    }

    /**
     * Sets the owner and works out what to display for them.
     *
     * <p>A stored name equal to the owner id is not a name -- it is what an old save bug
     * wrote -- so it is treated as absent and resolved again, which is what heals a file
     * already carrying a UUID as its OwnerName.
     */
    private static void applyOwner(final Stargate s, final String owner, final String ownerName)
    {
        if ((owner == null) || owner.isEmpty())
        {
            return;
        }
        s.setGateOwner(owner);
        final String savedName = ownerNameFromSave(ownerName, owner);
        if (savedName != null)
        {
            s.setGateOwnerName(savedName);
            return;
        }
        try
        {
            // Resolves for anyone who has joined the server at least once.
            final String resolved = Bukkit.getOfflinePlayer(UUID.fromString(owner)).getName();
            if (resolved != null)
            {
                s.setGateOwnerName(resolved);
            }
        }
        catch (final IllegalArgumentException notAUuid)
        {
            // Legacy name-based owner: the owner string is the name.
            s.setGateOwnerName(owner);
        }
    }

    /** Puts the gate on its network, registering the network if this is the first gate on it. */
    private static void applyNetwork(final Stargate s, final String network)
    {
        if ((network == null) || network.isEmpty())
        {
            return;
        }
        StargateManager.addGateToNetwork(s, network);
        s.setGateNetwork(StargateManager.getStargateNetwork(network));
    }

    /** One line for the load, and one more only if any gate needed its arrival point moved. */
    private static void reportLoad(final int loaded, final int movedExits, final File gatesDir)
    {
        if (WormholeXTreme.getThisPlugin() == null)
        {
            return;
        }
        WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, loaded + " Wormholes loaded from YAML directory: " + gatesDir.getAbsolutePath());
        if (movedExits > 0)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, movedExits + " gates had their arrival point moved out of the portal. Travellers were appearing inside the ring on those.");
        }
    }


    public static void saveStargate(final Stargate s)
    {
        saveStargate(s, getGatesDir());
    }

    /**
     * The file one gate is stored in.
     *
     * <p>A gate with no name has no file. {@code StargateManager.normalizeGateName} returns
     * null rather than throwing, so a nameless gate can reach here -- and this runs for every
     * gate on every shutdown, where an exception would stop the rest of them being saved.
     *
     * <p>Empty counts as no name too: the sanitiser would turn it into a hidden file called
     * ".yml" that the loader would then read back as a gate.
     *
     * @param gateName
     *            the gate's name, or null
     * @return the file name, or null if the gate has no name
     */
    private static String yamlFileNameFor(final String gateName)
    {
        return ((gateName == null) || gateName.isEmpty())
            ? null
            : gateName.replaceAll(UNSAFE_IN_FILENAME, "_") + ".yml";
    }

    /**
     * Writes one gate's file into a given directory.
     *
     * <p>Split out from {@link #saveStargate(Stargate)} so a test can point the write
     * somewhere other than the live plugin folder. {@link #getGatesDir()} resolves through
     * {@code JavaPlugin.getDataFolder()}, which is {@code final} and therefore cannot be
     * stubbed; the only other way in is reflecting into a private Bukkit field, which is
     * someone else's implementation detail and not something to depend on.
     *
     * @param s
     *            the gate to write
     * @param gatesDir
     *            the directory to write it into, created if it is not there yet
     */
    static void saveStargate(final Stargate s, final File gatesDir)
    {
        final String fileName = yamlFileNameFor(s.getGateName());
        if (fileName == null)
        {
            return;
        }
        if (!gatesDir.exists())
        {
            gatesDir.mkdirs();
        }
        final File outFile = new File(gatesDir, fileName);
        final Map<String, Object> map = new HashMap<>();
        map.put("Name", s.getGateName());
        map.put(OWNER_UUID_KEY, s.getGateOwner());
        map.put("OwnerName", ownerNameToSave(s.getStoredGateOwnerName()));
        map.put("Network", s.getGateNetwork() != null ? s.getGateNetwork().getNetworkName() : "");
        map.put("WorldName", s.getGateWorld() != null ? s.getGateWorld().getName() : "");
        map.put("WorldEnvironment", s.getGateWorld() != null ? s.getGateWorld().getEnvironment().toString() : "");
        map.put("GateShape", s.getGateShapeName());
        if (s.getDhdFacing() != null)
        {
            map.put(DHD_FACING_KEY, s.getDhdFacing().name());
        }
        if (s.getStoredDhdType() != null)
        {
            map.put(DHD_TYPE_KEY, s.getStoredDhdType());
        }
        if (s.isGateMaterialGroupChosen() && (s.getGateMaterialGroup() != null))
        {
            map.put(MATERIAL_GROUP_KEY, s.getGateMaterialGroup().getName());
        }
        final Material frame = s.getGateFrameMaterialHint();
        if (frame != null)
        {
            map.put(FRAME_MATERIAL_KEY, frame.name().toLowerCase(Locale.ROOT));
        }
        putOwnSettings(map, s);
        final byte[] data = GateSerializer.stargateToBinary(s);
        if (data == null)
        {
            // stargateToBinary returns null when it cannot encode the gate, having logged why.
            // A file without GateData loads as a gate with no blocks, which is worse than no
            // file at all -- and this runs in a loop over every gate on shutdown.
            return;
        }
        map.put("GateData", Base64.getEncoder().encodeToString(data));

        try
        {
            YamlStore.write(outFile, map);
        }
        catch (final IOException e)
        {
            PluginLog.log(Level.WARNING, "Failed to write YAML gate file " + outFile.getName(), e);
        }
        // FINE rather than INFO: this fires once per gate, and onDisable() calls it for
        // every gate on every shutdown whether or not anything changed. At INFO that is
        // one console line per gate on every restart -- for a server with dozens of
        // gates, that is dozens of lines nobody reads, forever. The load-time summary
        // above stays at INFO because "N loaded" is one line regardless of gate count.
        //
        // Guarded because the message is built before prettyLog is called, so an
        // unguarded line pays for getAbsolutePath() and a concatenation per gate per
        // shutdown to throw the result away.
        if (PluginLog.isLoggable(Level.FINE))
        {
            PluginLog.log(Level.FINE, "Saved gate to YAML: " + outFile.getAbsolutePath());
        }
    }

    /** What a gate sets for itself, each written only once it has been, so a file of a gate that has not stays as it was. */
    private static void putOwnSettings(final Map<String, Object> map, final Stargate s)
    {
        if (s.getGateDialSpin() != null)
        {
            map.put(DIAL_SPIN_KEY, s.getGateDialSpin().name().toLowerCase(Locale.ROOT));
        }
        if (s.getGateIrisAnimation() != null)
        {
            map.put(IRIS_ANIMATION_KEY, s.getGateIrisAnimation());
        }
        if (s.getGateUseCost() != null)
        {
            map.put(USE_COST_KEY, s.getGateUseCost());
        }
        if (s.getGateDialSignTargetName() != null)
        {
            map.put(DIAL_SIGN_TARGET_KEY, s.getGateDialSignTargetName());
        }
    }

    public static void removeStargate(final Stargate s)
    {
        final String fileName = yamlFileNameFor(s.getGateName());
        if (fileName == null)
        {
            return;
        }
        final File outFile = new File(getGatesDir(), fileName);
        try
        {
            Files.deleteIfExists(outFile.toPath());
        }
        catch (final IOException e)
        {
            // Files rather than File.delete: the boolean says only that it did not happen,
            // where the exception says why. This one matters -- a gate whose file survives
            // comes back on the next load, and the reason is what makes that fixable.
            // getGatesDir above tolerates a null plugin, so this cannot assume one either.
            final WormholeXTreme plugin = WormholeXTreme.getThisPlugin();
            if (plugin != null)
            {
                plugin.prettyLog(Level.WARNING, "Could not delete gate file " + outFile.getPath()
                    + "; the gate may come back on next load.", e);
            }
        }
    }

    /**
     * Read the Owner field from a per-gate YAML file if present.
     * Returns null if the file or Owner field is missing.
     */
    public static String readOwnerFromYaml(final String gateName)
    {
        final String fileName = yamlFileNameFor(gateName);
        if (fileName == null)
        {
            return null;
        }
        final File inFile = new File(getGatesDir(), fileName);
        if (!inFile.exists())
        {
            return null;
        }
        final Yaml yaml = new Yaml();
        try (FileInputStream in = new FileInputStream(inFile))
        {
            final Map<String, Object> map = YamlMaps.asMap(yaml.load(in));
            final String ownerUuid = (String) map.getOrDefault(OWNER_UUID_KEY, null);
            final String legacyOwner = (String) map.getOrDefault("Owner", null);
            // Prefer UUID, fall back to legacy name
            return ((ownerUuid != null) && !ownerUuid.isEmpty()) ? ownerUuid : legacyOwner;
        }
        catch (final Exception e)
        {
            if (WormholeXTreme.getThisPlugin() != null)
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Failed to read Owner from YAML for " + gateName, e);
            }
        }
        return null;
    }

    /**
     * What a gate's {@code OwnerName} field should hold when it is written out.
     *
     * <p>Takes the <em>stored</em> name, which is null when nobody has ever resolved one.
     * {@code Stargate.getGateOwnerName()} would answer the owner id instead, because for
     * display an id beats nothing -- but writing that answer to disk turns it into the
     * gate's name for good: the next load sees a non-empty OwnerName, takes it for a real
     * name, and never tries to resolve the UUID again. One save of a gate whose owner the
     * server had not seen yet was enough to put a UUID on its sign permanently, and
     * refreshing a gate saves it.
     *
     * @param storedName
     *            the gate's stored display name, or null if it has none
     * @return the value to write, empty when there is no name to write
     */
    static String ownerNameToSave(final String storedName)
    {
        return storedName != null ? storedName : "";
    }

    /**
     * The display name a saved gate actually carries, or null if it carries none.
     *
     * <p>A name equal to the owner id is not a name. It is what the bug above wrote, and
     * treating it as absent is what lets an already-written file heal itself: the caller
     * falls through to resolving the UUID again, and the next save stores the real answer.
     *
     * <p>A legacy gate whose owner <em>is</em> a player name reaches the same place by the
     * same rule and still ends up correct -- the caller's UUID parse fails and it sets the
     * owner string as the name, which for those gates is exactly right.
     *
     * @param ownerNameField
     *            the OwnerName value read from the file
     * @param owner
     *            the gate's owner id
     * @return a usable display name, or null if the file has none worth trusting
     */
    static String ownerNameFromSave(final String ownerNameField, final String owner)
    {
        if ((ownerNameField == null) || ownerNameField.isEmpty())
        {
            return null;
        }
        if (ownerNameField.equals(owner))
        {
            return null;
        }
        return ownerNameField;
    }
}
