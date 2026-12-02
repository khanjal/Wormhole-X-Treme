package com.wormhole_xtreme.wormhole.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.events.GateEvents;
import com.wormhole_xtreme.wormhole.model.preview.GatePreviews;
import com.wormhole_xtreme.wormhole.model.stats.PlayerStats;
import com.wormhole_xtreme.wormhole.utils.BlockKey;

/**
 * WormholeXtreme Stargate Manager.
 * 
 * @author Ben Echols (Lologarithm)
 */
public class StargateManager
{
    /** Static helpers only; never instantiated. */
    private StargateManager()
    {
    }

    // Every block contained by every stargate, so entering a gate, or water trying to flow out
    // of one, is a hash lookup rather than a search. Also holds the buttons and levers that
    // work a gate, which are not part of its shape but do have to resolve back to it.
    //
    // Keyed by world and then by packed block position rather than by Location. This is the
    // most-read structure in the plugin -- every player move, every vehicle move, every
    // tracked projectile every tick, and BlockPhysicsEvent, which a busy server raises for
    // every water flow, falling block and redstone update in a loaded world. A Location key
    // meant allocating a Location to ask each of those questions and throwing it away again;
    // a packed long costs a box at worst. Splitting the world out also lets a question about
    // a world holding no gates stop at the first lookup.
    //
    // The outer key is the World itself rather than its name. A name has to be read off the
    // world on every lookup, hashes as a string, and can be null -- and a null key is not a
    // miss in a ConcurrentHashMap, it is a NullPointerException, thrown here from inside a
    // block physics handler. The object is its own identity, costs nothing to hash, and
    // cannot be null on a block that exists. It pins no world that gates were not already
    // pinning: every Stargate holds its own gateWorld regardless.
    /** Every gate block, by world and then by packed block position. */
    private static final ConcurrentHashMap<World, ConcurrentHashMap<Long, Stargate>> gateBlocksByWorld =
        new ConcurrentHashMap<>();
    // List of All stargates indexed by name. Useful for dialing and such
    /** The stargate_list. */
    private static final ConcurrentHashMap<String, Stargate> stargateList = new ConcurrentHashMap<>();
    /** The read-only view of every registered gate; see openGatesView for why it is held. */
    private static final Collection<Stargate> allGatesView =
        Collections.unmodifiableCollection(stargateList.values());
    // List of stargates built but not named. Indexed by the player that built it.
    /** The incomplete_stargates. */
    private static final ConcurrentHashMap<Player, Stargate> incompleteStargates = new ConcurrentHashMap<>();
    // List of stargates that have been activated but not yet dialed. Only used for gates without public use sign.
    /** The activated_stargates. */
    private static final ConcurrentHashMap<Player, Stargate> activatedStargates = new ConcurrentHashMap<>();
    // List of networks indexed by their name
    /** The stargate_networks. */
    private static final ConcurrentHashMap<String, StargateNetwork> stargateNetworks = new ConcurrentHashMap<>();
    // List of players ready to build a stargate, with the shape they are trying to build.
    /** The player_builders. */
    private static final ConcurrentHashMap<Player, StargateShape> playerBuilders = new ConcurrentHashMap<>();

    /** The DHD type a player chose with a ring in {@code gate build}, held with {@link #playerBuilders}. */
    private static final ConcurrentHashMap<Player, String> playerBuilderDhds = new ConcurrentHashMap<>();

    /** When each ring choice lapses, as {@link #builderClock} reads: the same two minutes a request to complete lasts. */
    private static final ConcurrentHashMap<Player, Long> playerBuilderUntil = new ConcurrentHashMap<>();

    /** Where the time comes from; a test sets it. */
    static java.util.function.LongSupplier builderClock = System::currentTimeMillis;

    // Registered gates whose portal is currently drawn, kept as a set rather than found by
    // filtering every gate. The portal is a client-side illusion that has to be redrawn
    // whenever a player arrives or reloads a chunk, so this is read on player movement across
    // chunk boundaries — a per-player, per-chunk event. Filtering the whole gate list there
    // would scale that work with the number of gates on the server; this scales with the
    // number of gates actually open, which is nearly always a handful.
    //
    // The set follows the gateActive flag exactly and says nothing about whether the registry
    // holds the gate. That is the contract the redraw path needs -- a portal is drawn on
    // clients the moment a gate lights up -- and PortalVisualRefreshTest states it outright.
    // Readers that want the narrower "and the server actually has this gate" ask isRegistered
    // for themselves; the entity sweep and the projectile tracker both do.
    /** The gates currently showing a portal. */
    private static final Set<Stargate> openGates =
        Collections.newSetFromMap(new ConcurrentHashMap<>());

    // The read-only views handed out by getOpenGates() and getAllGatesUnsorted(). Held rather
    // than wrapped afresh on each call: both are read from per-move and per-tick paths, and a
    // wrapper is an allocation that says nothing the one before it did not. Each still reads
    // through to the live collection, so nothing about what a caller sees changes.
    /** The read-only view of the open gates. */
    private static final Set<Stargate> openGatesView =
        Collections.unmodifiableSet(openGates);

    /** The gates currently showing an iris. */
    private static final Set<Stargate> irisGates =
        Collections.newSetFromMap(new ConcurrentHashMap<>());

    /** The read-only view of the gates showing an iris. */
    private static final Set<Stargate> irisGatesView =
        Collections.unmodifiableSet(irisGates);


    /**
     * This method adds a stargate that has been activated but not dialed by a player.
     * 
     * @param p
     *            The player who has activated the gate
     * @param s
     *            The gate the player has activated.
     */
    public static void addActivatedStargate(final Player p, final Stargate s)
    {
        getActivatedStargates().put(p, s);
    }

    /**
     * This method adds an index mapping block location to stargate.
     * NOTE: This method does not verify that the block is part of the gate,
     * so it may not persist and won't be removed by removing the stargate. This can cause a gate to stay in memory!!!
     */
    public static void addBlockIndex(final Block b, final Stargate s)
    {
        if ((b != null) && (s != null))
        {
            indexBlockLocation(b.getLocation(), s);
            try
            {
                if (WormholeXTreme.getThisPlugin().isLoggable(Level.FINE))
                {
                    WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Indexed gate block: gate=" + s.getGateName() + " loc=" + b.getLocation().toString() + " type=" + b.getType().toString());
                }
            }
            catch (final Exception e)
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Error logging indexed block", e);
            }
        }
    }

    /**
     * Adds the gate to network.
     */
    public static void addGateToNetwork(final Stargate gate, final String network)
    {
        if ( !getStargateNetworks().containsKey(network))
        {
            addStargateNetwork(network);
        }

        StargateNetwork net;
        if ((net = getStargateNetworks().get(network)) != null)
        {
            synchronized (net.getNetworkGateLock())
            {
                // Avoid adding the same gate multiple times.
                if (!net.getNetworkGateList().contains(gate))
                {
                    net.getNetworkGateList().add(gate);
                }
                if (gate.isGateSignPowered() && !net.getNetworkSignGateList().contains(gate))
                {
                    net.getNetworkSignGateList().add(gate);
                }
            }
        }
    }

    /**
     * Adds a gate indexed by the player that hasn't yet been named and completed.
     */
    public static void addIncompleteStargate(final Player p, final Stargate s)
    {
        getIncompleteStargates().put(p, s);
    }

    /**
     * Adds the player builder shape.
     */
    public static void addPlayerBuilderShape(final Player p, final StargateShape shape)
    {
        getPlayerBuilders().put(p, shape);
        playerBuilderDhds.remove(p);
        playerBuilderUntil.remove(p);
    }

    /**
     * Records that a player is building a version 3 ring with a DHD type: the next DHD button they press is
     * checked against that ring and that type alone.
     *
     * @param p
     *            who is building
     * @param ring
     *            the ring they chose
     * @param dhdType
     *            the DHD type they chose
     */
    public static void addPlayerBuilderRing(final Player p, final StargateShape ring, final String dhdType)
    {
        getPlayerBuilders().put(p, ring);
        playerBuilderDhds.put(p, dhdType);
        playerBuilderUntil.put(p, builderClock.getAsLong() + com.wormhole_xtreme.wormhole.logic.DhdIntent.TTL_MS);
    }

    /** For tests: where the time for ring choices comes from; null restores the real clock. */
    public static void setBuilderClockForTest(final java.util.function.LongSupplier clock)
    {
        builderClock = (clock == null) ? System::currentTimeMillis : clock;
    }

    /**
     * Drops a ring choice that has run out: two minutes after it was made, or once its ring is turned off or no longer
     * loaded. Until then a press on any button would be searched for that ring alone, and a ring that can no longer be
     * built from would leave the choice standing for good.
     */
    private static void lapseStaleChoice(final Player p)
    {
        final Long until = playerBuilderUntil.get(p);
        if (until == null)
        {
            return;
        }
        final StargateShape ring = getPlayerBuilders().get(p);
        if ((until < builderClock.getAsLong()) || (ring == null) || !StargateShapeRegistry.isEnabled(ring.getShapeName())
            || !V3ShapeRegistry.getRings().containsKey(ring.getShapeName()))
        {
            finishPlayerBuild(p);
        }
    }

    /**
     * @return the DHD type the player chose with their ring, or null; kept until {@link #finishPlayerBuild}, so a
     *         press that waited or found nothing is followed by one searching for the same type
     */
    public static String getPlayerBuilderDhd(final Player p)
    {
        lapseStaleChoice(p);
        return playerBuilderDhds.get(p);
    }

    /**
     * @return whether the player has said what they are building (a shape from {@code gate build}), and it has not lapsed
     */
    public static boolean hasBuildIntent(final Player p)
    {
        lapseStaleChoice(p);
        return getPlayerBuilders().containsKey(p);
    }

    /**
     * Ends a ring build: the gate was found, the player cancelled or changed world.
     *
     * @param p
     *            who was building
     */
    public static void finishPlayerBuild(final Player p)
    {
        getPlayerBuilders().remove(p);
        playerBuilderDhds.remove(p);
        playerBuilderUntil.remove(p);
    }

    /**
     * Adds the given stargate to the list of stargates. Also adds all its blocks to big block index.
     * 
     * @param s
     *            The Stargate you want added.
     */
    protected static void addStargate(final Stargate s)
    {
        getStargateList().put(normalizeGateName(s.getGateName()), s);
        // A gate can arrive here already shut -- loaded from disk, or handed back after a
        // refresh deregistered it -- and the iris set is otherwise only written when the flag
        // moves, which it does not on either of those paths. Without this its iris is never
        // drawn for anybody until somebody flips the lever.
        setGateIrisState(s, s.isGateIrisActive());
        for (final Location b : s.getGateStructureBlocks())
        {
            indexBlockLocation(b, s);
        }
        for (final Location b : s.getGatePortalBlocks())
        {
            indexBlockLocation(b, s);
        }
        // The DHD's own blocks, held apart from the frame (plan #46, piece 2).
        // A DHD block that already belongs to another gate (a button on a neighbour's frame) stays that
        // gate's: indexing it here would steal it, and removing this gate would then leave it unindexed.
        final java.util.Set<Location> dhdBlocks = new java.util.LinkedHashSet<>();
        for (final Location b : s.getDhdBlocks())
        {
            if (b.getWorld() == null)
            {
                continue;
            }
            final Stargate holds = gateAt(b.getWorld(), b.getBlockX(), b.getBlockY(), b.getBlockZ());
            if (holds == null || holds == s)
            {
                indexBlockLocation(b, s);
                dhdBlocks.add(b);
            }
        }
        s.setIndexedDhdBlocks(dhdBlocks);
        // Index explicit activation-related blocks so player interactions find the gate.
        try
        {
            if (s.getGateDialLeverBlock() != null)
            {
                addBlockIndex(s.getGateDialLeverBlock(), s);
            }
            if (s.getGateIrisLeverBlock() != null)
            {
                addBlockIndex(s.getGateIrisLeverBlock(), s);
            }
            if (s.getGateDialSignBlock() != null)
            {
                addBlockIndex(s.getGateDialSignBlock(), s);
            }
            if (s.getGateRedstoneDialActivationBlock() != null)
            {
                addBlockIndex(s.getGateRedstoneDialActivationBlock(), s);
            }
            // The sign cycle block was the one activation block left out of the index. A
            // redstone event looks the gate up by the block it fired on, so without this
            // entry a pulse at [RS] only found the gate when it happened to land within the
            // fallback search radius of [RD], which it does only when a shape puts the two
            // close together and would not in a wider one. No shipped shape carries [RS]
            // now, but a server's custom shape still can.
            if (s.getGateRedstoneSignActivationBlock() != null)
            {
                addBlockIndex(s.getGateRedstoneSignActivationBlock(), s);
            }
            if (s.getGateRedstoneGateActivatedBlock() != null)
            {
                addBlockIndex(s.getGateRedstoneGateActivatedBlock(), s);
            }
        }
        catch (final Exception e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING, "Error indexing gate activation blocks", e);
        }
    }

    /**
     * Public wrapper to register a stargate from other packages.
     * Delegates to protected addStargate.
     */
    public static void registerStargate(final Stargate s)
    {
        addStargate(s);
    }

    // Network functions
    /**
     * Adds the stargate network.
     * 
     * @return the network already under that name, or a new one registered under it
     */
    public static StargateNetwork addStargateNetwork(final String name)
    {
        if ( !getStargateNetworks().containsKey(name))
        {
            final StargateNetwork sn = new StargateNetwork();
            sn.setNetworkName(name);
            getStargateNetworks().put(name, sn);
            return sn;
        }
        else
        {
            return getStargateNetworks().get(name);
        }
    }

    /**
     * Complete stargate.
     *
     * @param idc
     *            the iris deactivation code; null or empty for no iris
     * @param network
     *            the network name, empty for none
     * @return true, if successful
     */
    public static boolean completeStargate(final Player p, final String name, final String idc, final String network)
    {
        final Stargate complete = getIncompleteStargates().remove(p);
        if (complete == null)
        {
            return false;
        }
        completeStargate(complete, p, name, idc, network);
        return true;
    }

    /**
     * Completes a gate already detected, and registers and saves it.
     *
     * <p>With no builder, as from the console, the gate has no owner: anyone may use it, and an admin
     * can give it one with {@code gate edit owner}.
     *
     * @param complete
     *            the detected gate
     * @param builder
     *            who built it, or null
     * @param idc
     *            the iris deactivation code; null or empty for no iris
     * @param network
     *            the network name, empty for none
     */
    public static void completeStargate(final Stargate complete, final Player builder, final String name,
        final String idc, final String network)
    {
        joinNetwork(complete, network);
        if (builder != null)
        {
            complete.setGateOwner(builder.getUniqueId().toString());
            complete.setGateOwnerName(builder.getName());
        }
        complete.completeGate(name, idc);
        WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, ((builder != null) ? "Player: " + builder.getName()
            : "A command") + " completed a wormhole: " + complete.getGateName());

        addStargate(complete);
        logGateBlocks(complete);
        StargateDBManager.saveStargate(complete);

        // Announced once the gate is registered and saved, so a listener can look it up by
        // name and find it already there.
        GateEvents.fireCreated(complete, builder);

        initialiseDialSign(complete);
    }

    /**
     * Puts a gate on the named network, if one was named.
     *
     * @param network
     *            the network name, empty for none
     */
    private static void joinNetwork(final Stargate gate, final String network)
    {
        if (network.isEmpty())
        {
            return;
        }
        // addStargateNetwork returns the existing network when there is one, so this is
        // find-or-create and needs no check of its own.
        final StargateNetwork net = StargateManager.addStargateNetwork(network);
        StargateManager.addGateToNetwork(gate, network);
        gate.setGateNetwork(net);
    }

    /**
     * Logs which block ended up as which part of the gate.
     *
     * <p>At FINE rather than INFO: this is twelve fields about one gate, useful when a gate
     * came out wrong and noise on every gate that came out right.
     *
     * @param gate
     *            the completed gate
     */
    private static void logGateBlocks(final Stargate gate)
    {
        WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Gate debug: Name=" + gate.getGateName()
            + " Owner=" + gate.getGateOwner()
            + " DialLever=" + describe(gate.getGateDialLeverBlock())
            + " IrisLever=" + describe(gate.getGateIrisLeverBlock())
            + " DialSign=" + describe(gate.getGateDialSignBlock())
            + " RedstoneDial=" + describe(gate.getGateRedstoneDialActivationBlock())
            + " RedstoneGateActivated=" + describe(gate.getGateRedstoneGateActivatedBlock()));
    }

    /**
     * Where a block is and what it is, for a log line.
     *
     * @param block
     *            the block, which may be absent
     * @return its location and type, or "null"
     */
    private static String describe(final Block block)
    {
        if (block == null)
        {
            return "null";
        }
        return block.getLocation().toString() + " (" + block.getType() + ")";
    }

    /**
     * Cycles a sign-powered gate's dial sign to its first destination.
     *
     * <p>Otherwise the sign stands blank until somebody clicks it, which reads as a gate that
     * did not finish building.
     *
     * @param gate
     *            the completed gate
     */
    private static void initialiseDialSign(final Stargate gate)
    {
        if (!gate.isGateSignPowered() || (gate.getGateDialSignBlock() == null))
        {
            return;
        }
        try
        {
            StargateDialManager.teleportSignClicked(gate, true);
        }
        catch (final RuntimeException ignore)
        {
            // a sign that will not cycle is not worth failing the build over
        }
    }

    /**
     * Distance to closest stargate block.
     * 
     * @param self
     *            Location of the local object.
     * @param stargate
     *            Stargate to check blocks for distance.
     * @return square of distance to the closest stargate block.
     */
    public static double distanceSquaredToClosestGateBlock(final Location self, final Stargate stargate)
    {
        double distance = Double.MAX_VALUE;
        if ((stargate != null) && (self != null))
        {
            final List<Location> gateblocks = stargate.getGateStructureBlocks();
            for (final Location l : gateblocks)
            {
                final double blockdistance = getSquaredDistance(self, l);
                if (blockdistance < distance)
                {
                    distance = blockdistance;
                }
            }
        }
        return distance;
    }

    /**
     * Whether an open gate is currently dialled into this one.
     *
     * <p>Walks the gates that are open rather than every gate on the server. The question
     * only has one possible answer among open gates -- a gate that is not lit has dialled
     * nowhere -- so filtering the whole registry for it scaled a per-move question with how
     * many gates a server had ever built.
     *
     * <p>Registration is checked because the open set does not check it: it follows the
     * active flag alone, so it can hold a gate the registry has never heard of, and the
     * callers here were filtering the registry before.
     *
     * @param destination
     *            the gate being dialled into
     * @param ignoring
     *            a gate to disregard, or null to consider all of them
     * @return true if some other open, registered gate is targeting the destination
     */
    public static boolean hasIncomingConnection(final Stargate destination, final Stargate ignoring)
    {
        if (destination == null)
        {
            return false;
        }
        for (final Stargate s : getOpenGates())
        {
            if ((s != null) && (s != ignoring) && (s.getGateTarget() == destination)
                && s.isGateActive() && isRegistered(s))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * The open gate that dialled this one, if any.
     *
     * <p>Only the dialling end of a wormhole holds a target, so the arriving end has to be found
     * by asking the open gates which one points at it, as {@link #hasIncomingConnection} does.
     *
     * @param destination
     *            the gate a wormhole arrives at
     * @return the registered, open gate whose target is this very gate, or null if there is none
     */
    public static Stargate findIncomingSource(final Stargate destination)
    {
        if (destination == null)
        {
            return null;
        }
        return getOpenGates().stream()
            .filter(s -> (s != null) && (s.getGateTarget() == destination) && s.isGateActive()
                && isRegistered(s))
            .findFirst()
            .orElse(null);
    }

    /**
     * Find the closest stargate.
     * 
     * @param self
     *            Location of the local object.
     * @return The closest stargate to the local object.
     */
    public static Stargate findClosestStargate(final Location self)
    {
        Stargate stargate = null;
        if (self != null)
        {
            // getAllGatesUnsorted, not getAllGates: this walks every gate to take a minimum,
            // and the order it walks them in cannot change the answer. getAllGates copies the
            // whole list and sorts it by name, which the %wormhole_nearest_gate% placeholder
            // would pay for on every scoreboard refresh, for every player.
            double man = Double.MAX_VALUE;
            for (final Stargate s : getAllGatesUnsorted())
            {
                final Location t = s.getGatePlayerTeleportLocation();
                final double distance = getSquaredDistance(self, t);
                if ((distance < man) || ((distance == man) && sortsBefore(s, stargate)))
                {
                    man = distance;
                    stargate = s;
                }
            }
        }
        return stargate;
    }

    /**
     * Whether one gate would have come first in the name order the search used to walk in.
     *
     * <p>The sorted walk resolved a tie between two equidistant gates by keeping the one that
     * sorted first, and the compass has been pointing at that gate ever since. Dropping the
     * sort would have made the winner depend on hash order, so the tie-break it gave for free
     * is spelled out here instead -- paid only on an exact tie rather than on every lookup.
     *
     * <p>Neither name is checked for null, for the same reason the comparator this replaces
     * did not check either: the registry is keyed by the name, so a gate with none throws on
     * the way in and one walked out of it always has a name.
     *
     * @param candidate
     *            the gate being considered
     * @param incumbent
     *            the gate currently held as closest, or null if there is not one yet
     * @return true if the candidate should displace the incumbent
     */
    private static boolean sortsBefore(final Stargate candidate, final Stargate incumbent)
    {
        // No incumbent means nothing has beaten Double.MAX_VALUE yet, and a gate that ties
        // with it is unreachable rather than closest -- which is what the old code said by
        // never entering the branch at all.
        return (incumbent != null)
            && (candidate.getGateName().compareToIgnoreCase(incumbent.getGateName()) < 0);
    }

    /**
     * Find a stargate by scanning nearby indexed gate blocks.
     * This is a local-area lookup that avoids iterating all gates and is
     * intended for event handlers that only need nearby gates.
     *
     * @param loc base location to search around
     * @param radiusXZ horizontal search radius in blocks
     * @param radiusY vertical search radius in blocks
     * @return a nearby Stargate if any indexed gate block is within the search box, otherwise null
     */
    public static Stargate findNearestGateByBlock(final Location loc, final int radiusXZ, final int radiusY)
    {
        if (loc == null)
        {
            return null;
        }

        final Set<Location> candidates = GateSpatialIndex.collectLocationsWithinRadius(loc, radiusXZ, radiusY);
        if (candidates == null || candidates.isEmpty())
        {
            return null;
        }

        Stargate best = null;
        double bestDist = Double.MAX_VALUE;
        for (final Location l : candidates)
        {
            final Stargate s = gateAt(l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
            if (s == null)
            {
                continue;
            }
            final double d = getSquaredDistance(loc, l);
            if (d < bestDist)
            {
                bestDist = d;
                best = s;
            }
        }
        return best;
    }

    /**
     * Gets the activated stargates.
     */
    private static ConcurrentHashMap<Player, Stargate> getActivatedStargates()
    {
        return activatedStargates;
    }

    /**
     * The gate that owns a block position, without allocating anything to ask.
     *
     * <p>Two lookups and no garbage: the world's own index, then the packed position within
     * it. Everything on a hot path goes through here rather than building a {@link Location}
     * to use as a key. A world holding no gates at all stops at the first of the two, which is
     * the common case for block activity on a server whose gates live in one world.
     *
     * @param world
     *            the world the block is in
     * @param x
     *            block x
     * @param y
     *            block y
     * @param z
     *            block z
     * @return the gate that block belongs to, or null
     */
    private static Stargate gateAt(final World world, final int x, final int y, final int z)
    {
        if (world == null)
        {
            return null;
        }
        final ConcurrentHashMap<Long, Stargate> inWorld = gateBlocksByWorld.get(world);
        return (inWorld == null) ? null : inWorld.get(Long.valueOf(BlockKey.pack(x, y, z)));
    }

    /**
     * Records that a block position belongs to a gate, in both indexes.
     *
     * <p>The location is normalised before either index sees it, so what
     * {@link #unindexBlockLocation} later hands the spatial index is equal to what went in.
     * The spatial index holds Locations and removes them by equality, so an un-normalised
     * remove against a normalised add silently does nothing and leaves the block pointing at
     * a gate that no longer exists.
     *
     * @param loc
     *            where the block is
     * @param s
     *            the gate it belongs to
     */
    private static void indexBlockLocation(final Location loc, final Stargate s)
    {
        if ((loc == null) || (loc.getWorld() == null) || (s == null))
        {
            return;
        }
        final Location norm = normalizeBlockLocation(loc);
        gateBlocksByWorld
            .computeIfAbsent(norm.getWorld(), k -> new ConcurrentHashMap<>())
            .put(Long.valueOf(BlockKey.pack(norm.getBlockX(), norm.getBlockY(), norm.getBlockZ())), s);
        GateSpatialIndex.add(norm);
    }

    /**
     * Releases a block position from both indexes.
     *
     * @param loc
     *            where the block is
     */
    private static void unindexBlockLocation(final Location loc)
    {
        if ((loc == null) || (loc.getWorld() == null))
        {
            return;
        }
        final Location norm = normalizeBlockLocation(loc);
        final ConcurrentHashMap<Long, Stargate> inWorld = gateBlocksByWorld.get(norm.getWorld());
        if (inWorld != null)
        {
            inWorld.remove(Long.valueOf(BlockKey.pack(norm.getBlockX(), norm.getBlockY(), norm.getBlockZ())));
            if (inWorld.isEmpty())
            {
                gateBlocksByWorld.remove(norm.getWorld());
            }
        }
        GateSpatialIndex.remove(norm);
    }

    /**
     * Gets a live, unsorted view of every registered gate.
     *
     * <p>Use this for iteration. {@link #getAllGates()} copies every gate into a fresh
     * list and sorts it by name, which is right for anything shown to a player but pure
     * waste for a loop that just filters — and on a server with hundreds of gates, a
     * repeating task doing that every few ticks allocates and sorts continuously.
     *
     * <p>The returned collection is backed by the live gate map, so it must not be
     * modified and may change while being iterated.
     *
     * @return an unmodifiable view of the registered gates
     */
    public static Collection<Stargate> getAllGatesUnsorted()
    {
        return allGatesView;
    }

    /**
     * Records whether a gate is currently showing a portal.
     *
     * <p>Called from {@link Stargate#setGateActive(boolean)} so the set cannot drift from
     * the flag it mirrors.
     *
     * @param open
     *            whether its portal is drawn
     */
    static void setGateOpenState(final Stargate gate, final boolean open)
    {
        if (open)
        {
            openGates.add(gate);
        }
        else
        {
            openGates.remove(gate);
        }
    }

    /**
     * Records whether a gate is currently showing an iris.
     *
     * <p>Called from {@link Stargate#setGateIrisActive(boolean)}, the one writer of the flag,
     * so the set cannot drift from it.
     *
     * <p>Kept apart from the open set because the two do not line up: an idle gate can sit
     * with its iris shut for days, and it still has to be drawn for whoever walks up to it.
     *
     * @param shut
     *            whether its iris is shut
     */
    static void setGateIrisState(final Stargate gate, final boolean shut)
    {
        if (shut)
        {
            irisGates.add(gate);
        }
        else
        {
            irisGates.remove(gate);
        }
    }

    /**
     * The gates currently showing an iris.
     *
     * <p>A vertical gate's iris is drawn on clients rather than placed in the world, so it
     * has to be redrawn for anyone who was not nearby when it shut or whose client has since
     * reloaded the chunk. This is the set to walk for that.
     *
     * @return an unmodifiable view of the gates whose iris is shut
     */
    public static Set<Stargate> getIrisGates()
    {
        return irisGatesView;
    }

    /**
     * Whether the registry holds this exact gate under its own name.
     *
     * <p>The open set follows {@code gateActive} exactly and says nothing about registration,
     * which is right for what it was built for -- the portal is drawn on clients the moment a
     * gate lights up, and it has to be redrawn whether or not the registry has caught up.
     *
     * <p>The sweeps want a narrower thing. They used to filter the registry, so a gate object
     * that was active without being registered -- one still being detected, or one built in a
     * test -- was invisible to them, and reading the open set instead handed them exactly
     * those. This is how they keep asking the question they were asking before, at the cost of
     * one hash lookup per open gate rather than a walk of every gate on the server.
     *
     * <p>Identity rather than name alone: two gate objects can carry one name while a gate is
     * being replaced, and the one in the registry is the real one.
     *
     * @param gate
     *            the gate to look for
     * @return true if this object is the registered gate of that name
     */
    public static boolean isRegistered(final Stargate gate)
    {
        if ((gate == null) || (gate.getGateName() == null))
        {
            return false;
        }
        return getStargateList().get(normalizeGateName(gate.getGateName())) == gate;
    }

    /**
     * The gates currently showing a portal.
     *
     * <p>The portal is drawn on clients rather than placed in the world, so it has to be
     * redrawn for any player who was not nearby when it opened or whose client has since
     * reloaded the chunk. This is the set to walk for that.
     *
     * @return an unmodifiable view of the open gates
     */
    public static Set<Stargate> getOpenGates()
    {
        return openGatesView;
    }

    /**
     * Shows a traveller a moment of water as they come out of a gate.
     *
     * @param player
     *            the traveller who has just arrived
     */
    public static void splashArrival(final Player player)
    {
        ArrivalSplash.splashArrival(player);
    }

    /**
     * Redraws a gate's teleport sign.
     *
     * <p>Exists so {@code /wormhole gate regenerate} can ask for it directly. It used to
     * reach {@link StargateDialManager} through {@code Class.forName} and a reflective
     * lookup of a package-private method -- reflection into this plugin's own code, which
     * buys nothing and costs everything: a rename compiles clean, the lookup throws at
     * runtime, and the catch swallows it. The sign would simply stop being regenerated and
     * nobody would find out.
     *
     * @param gate
     *            the gate whose sign should be redrawn
     * @param forward
     *            true to step the sign's target forward
     */
    public static void refreshTeleportSign(final Stargate gate, final boolean forward)
    {
        StargateDialManager.teleportSignClicked(gate, forward);
    }

    /**
     * Forgets which portals a player was being shown.
     *
     * @param uuid
     *            the player who has gone
     */
    public static void forgetPortalVisuals(final UUID uuid)
    {
        StargateBlockSetup.forgetDrawn(uuid);
        HorizonRipple.forgetViewer(uuid);
    }

    /**
     * Forgets what an iris sweep or a ripple drew a player who has changed world, whose client has dropped those chunks (#447).
     *
     * @param uuid
     *            the player
     */
    public static void forgetSweptLayers(final UUID uuid)
    {
        ViewerIrisSweep.forgetSwept(uuid);
        HorizonRipple.forgetViewer(uuid);
    }

    /**
     * Redraws every open gate's portal for one player, and takes back any they are still
     * being shown for a gate that has since closed.
     *
     * <p>The portal exists only in each nearby client's copy of the chunk, so it has to be
     * redrawn for anyone who arrives after the gate opened or whose client has reloaded the
     * chunk since — and un-drawn for anyone who kept a copy through a close they were not
     * near enough to be told about. See
     * {@link StargateBlockSetup#refreshPortalVisuals(Player)}.
     *
     * @param player
     *            the player to correct
     */
    public static void refreshPortalVisuals(final Player player)
    {
        StargateBlockSetup.refreshPortalVisuals(player);
    }

    /** The ticks after an interaction at which a drawing is put back. */
    private static final long[] REDRAW_AFTER_TICKS = {1L, 5L};

    /** How close a player has to be to a drawn iris for their swing to be about it. */
    private static final double IRIS_REACH = 16.0;

    /**
     * Whether a player standing here is near enough to a drawn iris to have hit one.
     *
     * <p>Deliberately generous -- a gate is bigger than a player's reach, and this only
     * decides whether a redraw is worth sending -- but far tighter than the 64 blocks a
     * portal is drawn at, because it is asked on every swing of an arm.
     *
     * @param at
     *            where the player is
     * @return true if a gate with a drawn, shut iris is within reach of them
     */
    public static boolean nearDrawnIris(final Location at)
    {
        if (at == null)
        {
            return false;
        }
        for (final Stargate gate : irisGates)
        {
            if (gate.isGateIrisDrawn() && isRegistered(gate) && withinIrisReach(gate, at))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a location is within {@link #IRIS_REACH} of a gate's opening, in the same world.
     *
     * @return true if it is close enough to have been swinging at the gate
     */
    private static boolean withinIrisReach(final Stargate gate, final Location at)
    {
        final List<Location> portal = gate.getGatePortalBlocks();
        if ((gate.getGateWorld() == null) || !gate.getGateWorld().equals(at.getWorld()) || portal.isEmpty())
        {
            return false;
        }
        final Location reference = new Location(gate.getGateWorld(),
            portal.get(0).getBlockX(), portal.get(0).getBlockY(), portal.get(0).getBlockZ());
        return at.distanceSquared(reference) <= (IRIS_REACH * IRIS_REACH);
    }

    /**
     * Restacks any shut iris over an open wormhole whose plane a player has just crossed.
     *
     * <p>See {@link StargateBlockSetup#relayerFor(Player, Location)}.
     *
     * @param player
     *            the player who moved
     * @param to
     *            where the move ends
     */
    public static void relayerFor(final Player player, final Location to)
    {
        StargateBlockSetup.relayerFor(player, to);
    }

    /**
     * Moves the wormhole drawn behind a see-through iris on every gate that has one.
     *
     * <p>See {@link StargateBlockSetup#tickHorizon()}.
     */
    public static void tickIrisHorizon()
    {
        DrawnHorizon.nextFrame();
        StargateBlockSetup.tickHorizon();
        GatePreviews.tickHorizon();
    }

    /**
     * Puts back what a player's client has just thrown away.
     *
     * <p>A drawn iris is a block the server does not have, so anything that makes the client
     * ask the server about that cell -- mining at it, placing into it -- is answered with the
     * truth, which is air, and the iris comes off their screen in a hole the size of what they
     * touched. Nothing else would put it back until they crossed a chunk boundary.
     *
     * <p>Twice, a tick or so apart: the first send races the server's own correction, and the
     * second is the one that sticks.
     *
     * @param player
     *            the player whose drawing needs putting back
     */
    public static void redrawPortalVisualsSoon(final Player player)
    {
        if (player == null)
        {
            return;
        }
        for (final long delay : REDRAW_AFTER_TICKS)
        {
            try
            {
                WormholeXTreme.getScheduler().scheduleSyncDelayedTask(
                    WormholeXTreme.getThisPlugin(),
                    () -> refreshPortalVisuals(player),
                    delay);
            }
            catch (final RuntimeException ignore)
            {
                // No scheduler yet, during startup or in tests. Nothing is drawn at that
                // point either, so there is nothing to put back.
                return;
            }
        }
    }

    /**
     * Get all gates, sorted by name.
     * This copies and sorts, so prefer {@link #getAllGatesUnsorted()} when iterating.
     *
     * @return the array list
     */
    public static List<Stargate> getAllGates()
    {
        // Copies every gate into a new list and sorts it. That is what a listing wants and
        // what anything merely looking for a gate should avoid: use getAllGatesUnsorted for
        // a scan, or one of the indexes for a lookup. A sort is not free once a server has
        // thousands of gates, and nothing scanning for a match needs them in order.
        final ArrayList<Stargate> gates = new ArrayList<>();

        final Enumeration<Stargate> keys = getStargateList().elements();

        while (keys.hasMoreElements())
        {
            gates.add(keys.nextElement());
        }

        gates.sort((a, b) -> a.getGateName().compareToIgnoreCase(b.getGateName()));

        return gates;
    }

    /**
     * Gets the gate from block.
     * 
     * @return the gate the block is part of, or null
     */
    public static Stargate getGateFromBlock(final Block b)
    {
        // This is the most-called method in the plugin — every player move, every vehicle
        // move, and every tracked projectile every tick. One lookup, no Location built to
        // ask with, and nothing logged unless somebody is listening. The miss branch used to
        // build its line unguarded, which meant the one path taken by nearly every call was
        // the one that always paid for a string.
        final Stargate s = gateAt(b.getWorld(), b.getX(), b.getY(), b.getZ());
        final WormholeXTreme plugin = WormholeXTreme.getThisPlugin();
        if ((plugin != null) && plugin.isLoggable(Level.FINER))
        {
            plugin.prettyLog(Level.FINER, "Gate lookup: loc=" + b.getLocation()
                + " type=" + b.getType()
                + (s == null ? " miss" : " hit gate=" + s.getGateName()));
        }
        return s;
    }

    /**
     * Gets the incomplete stargates.
     */
    private static ConcurrentHashMap<Player, Stargate> getIncompleteStargates()
    {
        return incompleteStargates;
    }

    /**
     * Returns the name of the incomplete stargate for a player, or null if none.
     * Useful for diagnostics when completion fails.
     *
     * @return gate name or null
     */
    public static String getIncompleteStargateName(final Player p)
    {
        final Stargate s = getIncompleteStargates().get(p);
        return s != null ? s.getGateName() : null;
    }

    /**
     * The gate a player has detected but not yet named.
     *
     * @return the gate, or null if none
     */
    public static Stargate getIncompleteStargate(final Player p)
    {
        return getIncompleteStargates().get(p);
    }

    /**
     * Normalize a location to its block coordinates (integer XYZ) while preserving world.
     * Use this when storing/retrieving map keys that represent block positions.
     */
    protected static Location normalizeBlockLocation(final Location loc)
    {
        if (loc == null || loc.getWorld() == null)
        {
            return loc;
        }
        return new Location(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    /**
     * Gets the player builders.
     */
    private static ConcurrentHashMap<Player, StargateShape> getPlayerBuilders()
    {
        return playerBuilders;
    }

    /**
     * Gets the player builder shape.
     * 
     * @return the shape they chose, or null; asking clears it, except for a ring chosen with a DHD type, which stays
     *         until {@link #finishPlayerBuild}
     */
    public static StargateShape getPlayerBuilderShape(final Player p)
    {
        lapseStaleChoice(p);
        if (playerBuilderDhds.containsKey(p))
        {
            return getPlayerBuilders().get(p);
        }
        if (getPlayerBuilders().containsKey(p))
        {
            return getPlayerBuilders().remove(p);
        }
        else
        {
            return null;
        }
    }

    /**
     * Gets the square of the distance between self and target
     * which saves the costly call to {@link Math#sqrt(double)}.
     * 
     * @param self
     *            Location of the local object.
     * @return square of distance to target object from local object.
     */
    private static double getSquaredDistance(final Location self, final Location target)
    {
        if ((self == null) || (target == null))
        {
            return Double.MAX_VALUE;
        }
        // Two places in different worlds are not near each other, however their coordinates
        // compare. Without this a gate in the Nether at the same x/y/z as somebody standing
        // in the Overworld measured as zero blocks away, and the proximity guards that read
        // this -- the ones that stop a lava gate setting fire to what is beside it -- would
        // act on the wrong side of a portal. It is also the cheapest possible answer for the
        // overwhelmingly common case of a gate that is somewhere else entirely.
        if ((self.getWorld() != null) && (target.getWorld() != null)
            && !self.getWorld().equals(target.getWorld()))
        {
            return Double.MAX_VALUE;
        }
        // Multiplied rather than Math.pow(x, 2). This is called once per gate block by the
        // proximity guards, which a burning player reaches on every damage tick, and pow is
        // a general-purpose call that no compiler is obliged to turn back into a multiply.
        final double dx = self.getX() - target.getX();
        final double dy = self.getY() - target.getY();
        final double dz = self.getZ() - target.getZ();
        return (dx * dx) + (dy * dy) + (dz * dz);
    }

    /**
     * Gets a stargate based on the name passed in. Returns null if there is no gate by that name.
     * 
     * @param name
     *            String name of the Stargate you want returned.
     * @return Stargate requested. Null if no stargate by that name.
     */
    public static Stargate getStargate(final String name)
    {
        if (name == null)
        {
            return null;
        }
        final String key = normalizeGateName(name);
        if (getStargateList().containsKey(key))
        {
            return getStargateList().get(key);
        }
        else
        {
            return null;
        }
    }

    /**
     * Gets the stargate list.
     */
    private static ConcurrentHashMap<String, Stargate> getStargateList()
    {
        return stargateList;
    }

    /**
     * Gets the stargate network.
     * 
     * @return null if there is no network by that name
     */
    public static StargateNetwork getStargateNetwork(final String name)
    {
        if (getStargateNetworks().containsKey(name))
        {
            return getStargateNetworks().get(name);
        }
        else
        {
            return null;
        }
    }

    /**
     * Gets the stargate networks.
     */
    private static ConcurrentHashMap<String, StargateNetwork> getStargateNetworks()
    {
        return stargateNetworks;
    }

    // If block is a "gate" block this returns true.
    // This is useful to stop damage from being applied from an underpriveledged user.
    // Also used to stop flow of water, and prevent portal physics
    /**
     * Checks if is block in gate.
     *
     * <p>Reached from {@code BlockPhysicsEvent}, which is the highest-frequency question this
     * plugin ever answers, so it is one hash lookup and nothing allocated to ask it.
     *
     * <p>It used to also consult a pair of "blocks in an active animation" maps. Nothing ever
     * wrote to those maps -- the woosh has drawn and undrawn its own blocks for a long time --
     * so the second lookup was a permanently empty map being asked on that path forever. Both
     * maps and their accessors are gone.
     */
    public static boolean isBlockInGate(final Block b)
    {
        return gateAt(b.getWorld(), b.getX(), b.getY(), b.getZ()) != null;
    }

    /**
     * Returns true if the given block location corresponds to a portal interior
     * block for its owning Stargate (not structure blocks). This checks the
     * gate's portal block list rather than the server-side block material so
     * it works when the server keeps the logical block as AIR and renders
     * visuals to clients.
     */
    public static boolean isPortalBlock(final Block b)
    {
        if (b == null)
        {
            return false;
        }
        final Stargate s = gateAt(b.getWorld(), b.getX(), b.getY(), b.getZ());
        if (s == null)
        {
            return false;
        }
        return s.isGatePortalBlockAt(b.getX(), b.getY(), b.getZ());
    }

    /**
     * Checks if is stargate.
     */
    public static boolean isStargate(final String name)
    {
        if (name == null)
        {
            return false;
        }
        return getStargateList().containsKey(normalizeGateName(name));
    }

    private static String normalizeGateName(final String name)
    {
        return name == null ? null : name.toLowerCase(Locale.ROOT);
    }

    /**
     * Returns the stargate that has been activated by that player.
     * Returns null if that player has not activated a gate.
     * 
     * @return Stargate that the player has activated. Null if no active gate.
     */
    public static Stargate removeActivatedStargate(final Player p)
    {
        return getActivatedStargates().remove(p);
    }

    /**
     * Remove and return the player who activated the given stargate, if any.
     * This is used to force-clear stale activations when the gate is lit but the
     * activating player mapping is missing or the activator is offline.
     *
     * @return the Player who activated the gate (and was removed), or null if none
     */
    public static Player removeActivatorForStargate(final Stargate s)
    {
        if (s == null)
        {
            return null;
        }
        for (final Map.Entry<Player, Stargate> e : getActivatedStargates().entrySet())
        {
            if (e.getValue() == s)
            {
                final Player p = e.getKey();
                getActivatedStargates().remove(p);
                return p;
            }
        }
        return null;
    }

    /**
     * This method removes an index mapping block location to stargate.
     * NOTE: This method does not verify that the block has actually been removed from a gate
     * so it may not persist and can be readded when server is restarted.
     */
    public static void removeBlockIndex(final Block b)
    {
        if (b != null)
        {
            unindexBlockLocation(b.getLocation());
        }
    }

    /**
     * Drops everything remembered about a player who has left.
     *
     * <p>Three of this class's indexes are keyed by {@link Player} rather than by id, and
     * nothing was removing from them when somebody logged out. A Player object is not a
     * light thing to hold: it reaches the entity, its inventory and the world it was in, and
     * a server with real churn accumulated one per person who ever started a gate, activated
     * one, or picked a shape to build with, for as long as it stayed up.
     *
     * <p>Nothing observable changes. Bukkit hands out a fresh Player object on the next
     * login, so a stale entry could never be found again by the person it belonged to — it
     * was unreachable state being kept alive, not state anybody was still using.
     *
     * @param p
     *            the player who has gone
     */
    public static void forgetPlayer(final Player p)
    {
        if (p == null)
        {
            return;
        }
        getIncompleteStargates().remove(p);
        getActivatedStargates().remove(p);
        getPlayerBuilders().remove(p);
        playerBuilderDhds.remove(p);
        playerBuilderUntil.remove(p);
    }

    /**
     * Removes an incomplete stargate from the list.
     * 
     * @param p
     *            The player who created the gate.
     */
    public static void removeIncompleteStargate(final Player p)
    {
        getIncompleteStargates().remove(p);
    }

    /**
     * Removes the stargate from the list of stargates.
     * Also removes all block from this gate from the big list of all blocks.
     * 
     * @param s
     *            The gate you want removed.
     */
    public static void removeStargate(final Stargate s)
    {
        removeStargate(s, null, true);
    }

    /**
     * Removes a gate, naming the player who did it.
     *
     * @param s
     *            the gate to remove
     * @param remover
     *            the player removing it, or null if it was not a player
     */
    public static void removeStargate(final Stargate s, final Player remover)
    {
        removeStargate(s, remover, true);
    }

    /**
     * Removes a gate, optionally without telling anyone.
     *
     * <p>{@code announce} exists for re-registration. Refreshing a gate deregisters it and
     * registers it again with freshly detected geometry, which runs through this method but
     * is not a removal: the gate is still there afterwards. Announcing it would tell a
     * listener keeping its own records about that gate to throw them away, and it would do
     * so every time anybody ran a refresh.
     *
     * <p>The event fires before any teardown, so a listener acting on it can still read the
     * gate's name, owner, network, blocks and teleport location.
     *
     * @param s
     *            the gate to remove
     * @param remover
     *            the player removing it, or null if it was not a player
     * @param announce
     *            whether to raise {@link com.wormhole_xtreme.wormhole.events.StargateRemovedEvent}
     */
    public static void removeStargate(final Stargate s, final Player remover, final boolean announce)
    {
        if (announce)
        {
            GateEvents.fireRemoved(s, remover);
            // Only a real removal: a refresh hands the same gate back, and its trips stay with it (#638).
            PlayerStats.forgetGate(s.getGateName());
        }
        // While the gate still shows its wormhole, so what a ripple drew is put back to it.
        HorizonRipple.forget(s);
        getStargateList().remove(normalizeGateName(s.getGateName()));
        // A gate deleted while its wormhole was open would otherwise stay in the open set
        // for the life of the server: nothing on the removal path cleared it, and the set is
        // only written by setGateActive. That pinned the gate object and everything it holds,
        // and left the sweeps that walk the open gates working on something that no longer
        // exists — humming, redrawing a portal, and now sending entities through it.
        s.setGateActive(false);
        // A backstop: shutting the gate lets go of its chunk holds, but a shutdown that threw part way, or
        // never ran for a gate being deleted, must not leave nine tickets and the gate held until a disable.
        GateChunkHolds.release(s);
        // The same leak one line up, for the iris set. Cleared here rather than by opening the
        // iris, because this path is also how a refresh hands a gate back: the flag has to
        // survive that, and addStargate puts the gate back in the set when it returns.
        setGateIrisState(s, false);
        // A sweep still running would go on drawing over a gate that has gone, or over the one a
        // refresh registers in its place, and finish by filling it with what it started with (#434).
        StargateIrisAnimator.cancel(s);
        ViewerIrisSweep.forgetSwept(s.getGateName());
        StargateDBManager.removeStargate(s);
        detachFromNetwork(s);
        unindexGateBlocks(s);
        unindexActivationBlocks(s);
        // Exactly what was indexed, and only where the index still says it is this gate's.
        for (final Location b : s.takeIndexedDhdBlocks())
        {
            if (b.getWorld() != null && gateAt(b.getWorld(), b.getBlockX(), b.getBlockY(), b.getBlockZ()) == s)
            {
                unindexBlockLocation(b);
            }
        }
    }

    /**
     * Takes a gate off its network, and off any sign that was naming it.
     *
     * <p>A dial sign belongs to a different gate entirely, and one pointed at this gate names
     * a destination that has just stopped existing -- so it is cleared, and moved to the
     * first of whatever is left if there is anything left to move to.
     *
     * @param s
     *            the gate being removed
     */
    private static void detachFromNetwork(final Stargate s)
    {
        if (s.getGateNetwork() == null)
        {
            return;
        }
        synchronized (s.getGateNetwork().getNetworkGateLock())
        {
            s.getGateNetwork().getNetworkGateList().remove(s);
            final List<Stargate> signGates = s.getGateNetwork().getNetworkSignGateList();
            if (s.isGateSignPowered())
            {
                signGates.remove(s);
            }
            for (final Stargate s2 : signGates)
            {
                if ((s2.getGateDialSignTarget() != null)
                    && (s2.getGateDialSignTarget().getGateId() == s.getGateId())
                    && s2.isGateSignPowered())
                {
                    clearDialSign(s2, signGates.size() > 1);
                }
            }
        }
    }

    /**
     * Points one sign somewhere else, now that what it named is gone.
     *
     * @param signGate
     *            the gate whose sign was naming the removed one
     * @param hasSomewhereElse
     *            whether the network still has another sign-powered gate to offer
     */
    private static void clearDialSign(final Stargate signGate, final boolean hasSomewhereElse)
    {
        signGate.setGateDialSignTarget(null);
        if (hasSomewhereElse)
        {
            signGate.setGateDialSignIndex(0);
            // Drawn again where it stands, by name: a click moved it on by one, so a gate removed and put back
            // (a regenerate) sent every sign that pointed at it to the gate after it (#706).
            WormholeXTreme.getScheduler().scheduleSyncDelayedTask(WormholeXTreme.getThisPlugin(), () ->
            {
                signGate.refreshDialSignTarget();
                // Where it lands is a choice made for it, and an unclean stop would otherwise bring back the old one.
                StargateDBManager.saveStargate(signGate);
            });
        }
    }

    /**
     * Releases every block the gate's shape claimed.
     *
     * <p>A block left indexed still answers that it belongs to a gate, and names one that no
     * longer exists.
     *
     * @param s
     *            the gate being removed
     */
    private static void unindexGateBlocks(final Stargate s)
    {
        for (final Location b : s.getGateStructureBlocks())
        {
            unindexBlockLocation(b);
        }
        for (final Location b : s.getGatePortalBlocks())
        {
            unindexBlockLocation(b);
        }
    }

    /**
     * Releases the blocks that work the gate rather than make it up.
     *
     * <p>The dial lever, iris lever, dial sign and redstone activators are indexed separately
     * from the shape, so releasing the shape alone leaves them pointing at a gate that is
     * gone.
     *
     * @param s
     *            the gate being removed
     */
    private static void unindexActivationBlocks(final Stargate s)
    {
        try
        {
            removeBlockIndexIfPresent(s.getGateDialLeverBlock());
            removeBlockIndexIfPresent(s.getGateIrisLeverBlock());
            removeBlockIndexIfPresent(s.getGateDialSignBlock());
            removeBlockIndexIfPresent(s.getGateRedstoneDialActivationBlock());
            removeBlockIndexIfPresent(s.getGateRedstoneGateActivatedBlock());
        }
        catch (final Exception e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.FINE,
                "Error removing activation block indices", e);
        }
    }

    /**
     * Releases one block, if the gate had one.
     *
     * @param block
     *            the block, or null if this gate has none of that kind
     */
    private static void removeBlockIndexIfPresent(final Block block)
    {
        if (block != null)
        {
            removeBlockIndex(block);
        }
    }

}
