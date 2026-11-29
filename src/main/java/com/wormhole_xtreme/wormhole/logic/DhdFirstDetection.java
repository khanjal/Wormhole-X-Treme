package com.wormhole_xtreme.wormhole.logic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Level;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import com.wormhole_xtreme.wormhole.model.DhdShape;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateShapeLayer;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.utils.MaterialUtils;
import com.wormhole_xtreme.wormhole.utils.PluginLog;
import com.wormhole_xtreme.wormhole.utils.WorldUtils;

/**
 * Detection for {@code Version=3} shapes: the DHD first, then the ring near it (plan #46, piece 3).
 *
 * <p>The click on a button stays the trigger. This recognises which DHD type stands around the
 * button, then looks for a ring within the DHD type's range, anchored on the ring's own reference
 * cell (its {@code :EP}, else its first frame cell) rather than on the DHD, so the DHD can stand at
 * any distance. It is only tried when no legacy ({@code Version=2}) shape matched, so the old path
 * wins every tie, and it does nothing at all while no ring or DHD type is loaded.
 *
 * <p>Cost is bounded: a click whose block is no DHD costs a handful of block reads; one that is
 * costs one scan of the range around it, and the ring search runs only if enough frame material
 * stands there. Every choice the owner has not made yet is one constant or method: {@link DhdRange},
 * {@link #FACINGS}, {@link #canHold}, {@link #SCAN_BUDGET}, {@link #MAX_ATTEMPTS} and the
 * comparator in {@link #ranked}.
 */
public final class DhdFirstDetection
{
    /** The four ways a ring can face. */
    static final BlockFace[] FACINGS = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    /** The most blocks one search will read, which caps how far past the range it looks for a ring's far side. */
    static final int SCAN_BUDGET = 60_000;

    /** The most ring placements one click will test before giving up on the rest. */
    static final int MAX_ATTEMPTS = 40_000;

    private DhdFirstDetection() {}

    /**
     * What a search found.
     *
     * @param gate
     *            the gate, ring and DHD bound, or null
     * @param ambiguity
     *            why it refused to choose between two rings, or null
     */
    public record Outcome(Stargate gate, String ambiguity)
    {
        static final Outcome NONE = new Outcome(null, null);
    }

    /** What stands around a button: a DHD type, where its cells are, and whether its sign is hung. */
    private record DhdMatch(DhdShape shape, GateGrid grid, boolean signHung, int cells) {}

    /** One ring that fits, and what ranks it. */
    private record Placement(RingShape ring, Stargate gate, GateGrid grid, Set<String> frame, boolean exactSpot,
        long distanceSquared)
    {
        int frameCount()
        {
            return frame.size();
        }
    }

    /**
     * {@link #detect} for the legacy call sites, which return a gate or nothing: an ambiguity is
     * logged, since there is no player to tell on this path yet.
     */
    public static Stargate detectOrNull(final Block clicked, final BlockFace facing, final boolean enabledOnly)
    {
        final Outcome outcome = detect(clicked, facing, enabledOnly);
        if (outcome.ambiguity() != null)
        {
            PluginLog.log(Level.INFO, outcome.ambiguity());
        }
        return outcome.gate();
    }

    /**
     * Looks for a version 3 gate whose DHD button was just clicked.
     *
     * @param clicked
     *            the button or lever
     * @param facing
     *            the way the button faces
     * @param enabledOnly
     *            true to skip rings an admin turned off, for a gate being built
     * @return the outcome; never null
     */
    public static Outcome detect(final Block clicked, final BlockFace facing, final boolean enabledOnly)
    {
        final Map<String, RingShape> rings = V3ShapeRegistry.getRings();
        final Map<String, DhdShape> dhds = V3ShapeRegistry.getDhds();
        if (rings.isEmpty() || dhds.isEmpty() || clicked == null || facing == null)
        {
            return Outcome.NONE;
        }
        final World world = clicked.getWorld();
        final Block holder = clicked.getRelative(WorldUtils.getInverseDirection(facing));
        final DhdMatch dhd = bestDhd(world, holder, facing, dhds.values());
        if (dhd == null)
        {
            return Outcome.NONE;
        }
        final List<RingShape> usable = new ArrayList<>();
        for (final RingShape ring : rings.values())
        {
            if (!enabledOnly || StargateShapeRegistry.isEnabled(ring.getShapeName()))
            {
                usable.add(ring);
            }
        }
        if (usable.isEmpty())
        {
            return Outcome.NONE;
        }
        final int range = DhdRange.of(dhd.shape());
        final int smallest = usable.stream().mapToInt(DhdFirstDetection::frameCells).min().orElse(0);
        if (scan(world, holder, range, Integer.MAX_VALUE).size() < smallest)
        {
            return Outcome.NONE;
        }
        final int radius = searchRadius(range, usable);
        final List<int[]> candidates = scan(world, holder, radius, Integer.MAX_VALUE);
        final List<Placement> placements = placements(clicked, holder, facing, dhd, range, usable, candidates);
        return choose(world, clicked, dhd, placements);
    }

    // ---- the DHD ---------------------------------------------------------------------------

    /**
     * Whether a block can hold a DHD's button: anything that is not air, liquid, a sign or a button.
     * The plan recommends any solid block (decision 9); this is the one place that says what that means.
     *
     * @param m
     *            what stands in the holder's cell
     * @return true if a button can hang on it
     */
    static boolean canHold(final Material m)
    {
        return m != null && !MaterialUtils.isAirMaterial(m) && m != Material.WATER && m != Material.LAVA
            && !MaterialUtils.isWallSign(m) && !MaterialUtils.isButton(m);
    }

    private static DhdMatch bestDhd(final World world, final Block holder, final BlockFace facing,
        final Iterable<DhdShape> types)
    {
        DhdMatch best = null;
        for (final DhdShape type : types)
        {
            final DhdMatch match = matchDhd(world, holder, facing, type);
            if (match != null && (best == null || beats(match, best)))
            {
                best = match;
            }
        }
        return best;
    }

    /** A hung sign first, then the type that accounts for more cells, then name (so the answer is stable). */
    private static boolean beats(final DhdMatch a, final DhdMatch b)
    {
        if (a.signHung() != b.signHung())
        {
            return a.signHung();
        }
        if (a.cells() != b.cells())
        {
            return a.cells() > b.cells();
        }
        return a.shape().getName().compareTo(b.shape().getName()) < 0;
    }

    /**
     * Whether one DHD type stands around this holder.
     *
     * <p>Its {@code :A} is the holder; every {@code S} cell and the {@code :D} cell must be able to hold a
     * block; a type with a dial sign needs a wall sign actually hung on its {@code :D} cell (so a Sign DHD
     * with no sign is a Plain one, as it is today).
     */
    private static DhdMatch matchDhd(final World world, final Block holder, final BlockFace facing, final DhdShape type)
    {
        final DhdShape.Marker a = type.getActivation();
        final GateGrid grid = GateGrid.fromMarker(a.layer(), a.position(), holder.getX(), holder.getY(), holder.getZ(), facing);
        if (!canHold(blockAt(world, grid, a.layer(), a.position()).getType()))
        {
            return null;
        }
        int cells = 0;
        for (int layerIdx = 1; layerIdx < type.getLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = type.getLayers().get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            for (final Integer[] pos : layer.getLayerBlockPositions())
            {
                if (!canHold(blockAt(world, grid, layerIdx, new int[] {0, pos[1], pos[2]}).getType()))
                {
                    return null;
                }
                cells++;
            }
        }
        boolean signHung = false;
        if (type.hasSign())
        {
            final DhdShape.Marker d = type.getDialSign().orElseThrow();
            final Block signHolder = blockAt(world, grid, d.layer(), d.position());
            signHung = canHold(signHolder.getType()) && MaterialUtils.isWallSign(signHolder.getRelative(facing).getType());
            if (!signHung)
            {
                return null;
            }
        }
        return new DhdMatch(type, grid, signHung, cells);
    }

    private static Block blockAt(final World world, final GateGrid grid, final int layerIdx, final int[] pos)
    {
        return world.getBlockAt(grid.x(layerIdx, pos[2]), grid.y(pos[1]), grid.z(layerIdx, pos[2]));
    }

    // ---- the scan --------------------------------------------------------------------------

    /**
     * Every block within a cube around a centre that is frame material of some palette, reading each
     * block once.
     */
    static List<int[]> scan(final World world, final Block centre, final int radius, final int limit)
    {
        final List<int[]> found = new ArrayList<>();
        for (int x = centre.getX() - radius; x <= centre.getX() + radius; x++)
        {
            for (int y = centre.getY() - radius; y <= centre.getY() + radius; y++)
            {
                for (int z = centre.getZ() - radius; z <= centre.getZ() + radius; z++)
                {
                    if (StargateHelper.isPossibleGateFrameMaterial(world.getBlockAt(x, y, z).getType()))
                    {
                        found.add(new int[] {x, y, z});
                        if (found.size() >= limit)
                        {
                            return found;
                        }
                    }
                }
            }
        }
        return found;
    }

    /** The range plus the biggest ring's reach, cut down to what {@link #SCAN_BUDGET} allows. */
    private static int searchRadius(final int range, final List<RingShape> rings)
    {
        int reach = 0;
        for (final RingShape ring : rings)
        {
            reach = Math.max(reach, extent(ring));
        }
        int radius = range + reach;
        while (radius > range && Math.pow((2 * radius) + 1, 3) > SCAN_BUDGET)
        {
            radius--;
        }
        return radius;
    }

    private static int extent(final RingShape ring)
    {
        int reach = ring.getShapeLayers().size();
        for (final StargateShapeLayer layer : ring.getShapeLayers())
        {
            if (layer != null)
            {
                for (final Integer[] pos : layer.getLayerBlockPositions())
                {
                    reach = Math.max(reach, Math.max(pos[1], pos[2]));
                }
            }
        }
        return reach;
    }

    private static int frameCells(final RingShape ring)
    {
        int count = 0;
        for (final StargateShapeLayer layer : ring.getShapeLayers())
        {
            count += layer == null ? 0 : layer.getLayerBlockPositions().size();
        }
        return count;
    }

    // ---- the ring --------------------------------------------------------------------------

    /** The ring's reference cell: its {@code :EP} if that is a frame cell, else its first frame cell. */
    private record Reference(int layer, int[] pos) {}

    private static Reference referenceOf(final RingShape ring)
    {
        Reference first = null;
        Reference exit = null;
        for (int layerIdx = 1; layerIdx < ring.getShapeLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = ring.getShapeLayers().get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            if (first == null && !layer.getLayerBlockPositions().isEmpty())
            {
                final Integer[] p = layer.getLayerBlockPositions().get(0);
                first = new Reference(layerIdx, new int[] {0, p[1], p[2]});
            }
            final int[] ep = layer.getLayerPlayerExitPosition();
            if (ep != null && ep.length == 3)
            {
                for (final Integer[] p : layer.getLayerBlockPositions())
                {
                    if (p[1] == ep[1] && p[2] == ep[2])
                    {
                        exit = new Reference(layerIdx, ep);
                    }
                }
            }
        }
        return exit != null ? exit : first;
    }

    private static List<Placement> placements(final Block clicked, final Block holder, final BlockFace dhdFacing,
        final DhdMatch dhd, final int range, final List<RingShape> rings, final List<int[]> candidates)
    {
        final World world = clicked.getWorld();
        final Set<String> dhdCells = dhdCells(dhd, dhdFacing);
        final Map<String, Placement> found = new LinkedHashMap<>();
        int attempts = 0;
        for (final RingShape ring : rings)
        {
            final Reference reference = referenceOf(ring);
            if (reference == null)
            {
                continue;
            }
            for (final BlockFace facing : FACINGS)
            {
                for (final int[] c : candidates)
                {
                    if (++attempts > MAX_ATTEMPTS)
                    {
                        return new ArrayList<>(found.values());
                    }
                    final GateGrid grid = GateGrid.fromMarker(reference.layer(), reference.pos(), c[0], c[1], c[2], facing);
                    if (!notBehind(grid, holder))
                    {
                        continue;
                    }
                    final Stargate gate = StargateHelper.matchAtGrid(clicked, grid, ring);
                    if (gate == null)
                    {
                        continue;
                    }
                    final Placement placement = fit(world, holder, range, dhdCells, ring, gate, grid);
                    if (placement != null)
                    {
                        found.putIfAbsent(ring.getShapeName() + "|" + placement.frame(), placement);
                    }
                }
            }
        }
        return new ArrayList<>(found.values());
    }

    /** The DHD may stand in front of the ring or alongside it, never behind (layers grow toward the front). */
    private static boolean notBehind(final GateGrid grid, final Block holder)
    {
        final BlockFace f = grid.facing();
        final int plane = (grid.ox() * f.getModX()) + (grid.oz() * f.getModZ());
        return ((holder.getX() * f.getModX()) + (holder.getZ() * f.getModZ())) >= plane;
    }

    private static Placement fit(final World world, final Block holder, final int range, final Set<String> dhdCells,
        final RingShape ring, final Stargate gate, final GateGrid grid)
    {
        final Set<String> frame = new TreeSet<>();
        for (final Location l : gate.getGateStructureBlocks())
        {
            frame.add(key(l));
        }
        // Only a ring nobody has registered is a candidate.
        for (final Location l : gate.getGateStructureBlocks())
        {
            if (StargateManager.getGateFromBlock(world.getBlockAt(l.getBlockX(), l.getBlockY(), l.getBlockZ())) != null)
            {
                return null;
            }
        }
        if (intersects(workingSpace(gate), dhdCells))
        {
            return null;
        }
        long nearest = Long.MAX_VALUE;
        for (final String k : frame)
        {
            nearest = Math.min(nearest, distanceSquared(holder, k));
        }
        for (final Location l : gate.getGatePortalBlocks())
        {
            nearest = Math.min(nearest, distanceSquared(holder, key(l)));
        }
        if (nearest > (long) range * range)
        {
            return null;
        }
        boolean exact = false;
        if (ring.hasDhdSpot())
        {
            final int[] p = ring.getDhdPosition();
            exact = grid.x(ring.getDhdLayer(), p[2]) == holder.getX() && grid.y(p[1]) == holder.getY()
                && grid.z(ring.getDhdLayer(), p[2]) == holder.getZ();
        }
        return new Placement(ring, gate, grid, frame, exact, nearest);
    }

    /** Portal, woosh and exit cells: where nothing of a DHD may stand. */
    private static Set<String> workingSpace(final Stargate gate)
    {
        final Set<String> space = new HashSet<>();
        for (final Location l : gate.getGatePortalBlocks())
        {
            space.add(key(l));
        }
        for (final List<Location> wave : gate.getGateWooshBlocks())
        {
            if (wave != null)
            {
                for (final Location l : wave)
                {
                    space.add(key(l));
                }
            }
        }
        for (final Location l : new Location[] {gate.getGatePlayerTeleportLocation(), gate.getGateMinecartTeleportLocation()})
        {
            if (l != null)
            {
                space.add(key(l));
            }
        }
        return space;
    }

    /** Every cell a DHD occupies, with the button, sign and lever cells in front of their holders. */
    private static Set<String> dhdCells(final DhdMatch dhd, final BlockFace facing)
    {
        final Set<String> cells = new HashSet<>();
        final GateGrid g = dhd.grid();
        for (int layerIdx = 1; layerIdx < dhd.shape().getLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = dhd.shape().getLayers().get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            for (final Integer[] pos : layer.getLayerBlockPositions())
            {
                cells.add(cell(g, layerIdx, pos[1], pos[2], 0));
            }
            for (final int[] holder : new int[][] {layer.getLayerActivationPosition(), layer.getLayerDialSignPosition(),
                layer.getLayerIrisActivationPosition()})
            {
                if (holder.length == 3)
                {
                    cells.add(cell(g, layerIdx, holder[1], holder[2], 0));
                    cells.add(cell(g, layerIdx + 1, holder[1], holder[2], 0));
                }
            }
            for (final int[] free : new int[][] {layer.getLayerRedstoneDialActivationPosition(),
                layer.getLayerRedstoneSignActivationPosition(), layer.getLayerRedstoneGateActivatedPosition()})
            {
                if (free.length == 3)
                {
                    cells.add(cell(g, layerIdx, free[1], free[2], 0));
                }
            }
        }
        return cells;
    }

    private static String cell(final GateGrid g, final int layerIdx, final int row, final int col, final int up)
    {
        return g.x(layerIdx, col) + "," + (g.y(row) + up) + "," + g.z(layerIdx, col);
    }

    private static boolean intersects(final Set<String> a, final Set<String> b)
    {
        for (final String k : b)
        {
            if (a.contains(k))
            {
                return true;
            }
        }
        return false;
    }

    private static String key(final Location l)
    {
        return l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
    }

    private static long distanceSquared(final Block holder, final String key)
    {
        final String[] p = key.split(",");
        final long dx = Long.parseLong(p[0]) - holder.getX();
        final long dy = Long.parseLong(p[1]) - holder.getY();
        final long dz = Long.parseLong(p[2]) - holder.getZ();
        return (dx * dx) + (dy * dy) + (dz * dz);
    }

    // ---- choosing --------------------------------------------------------------------------

    /**
     * Best fit first (more frame blocks), then the ring's own {@code :DHD} spot, then the nearer ring,
     * then name. Change the order here.
     */
    private static Comparator<Placement> ranked()
    {
        return Comparator.comparingInt(Placement::frameCount).reversed()
            .thenComparing((Placement p) -> !p.exactSpot())
            .thenComparingLong(Placement::distanceSquared)
            .thenComparing(p -> p.ring().getShapeName());
    }

    private static boolean tied(final Placement a, final Placement b)
    {
        return a.frameCount() == b.frameCount() && a.exactSpot() == b.exactSpot()
            && a.distanceSquared() == b.distanceSquared();
    }

    private static Outcome choose(final World world, final Block clicked, final DhdMatch dhd, final List<Placement> placements)
    {
        if (placements.isEmpty())
        {
            return Outcome.NONE;
        }
        placements.sort(ranked());
        final Placement best = placements.get(0);
        for (final Placement other : placements.subList(1, placements.size()))
        {
            if (tied(best, other) && !other.frame().equals(best.frame()))
            {
                return new Outcome(null, "Two gates are equally near this DHD: " + describe(best) + " and " + describe(other)
                    + ". Build the DHD closer to one, or use /wormhole gate dhd add <gate>.");
            }
        }
        final Stargate gate = best.gate();
        final StargateHelper.GateFrame dhdFrame = new StargateHelper.GateFrame(world, dhd.grid());
        boolean signed = false;
        for (int layerIdx = 1; layerIdx < dhd.shape().getLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = dhd.shape().getLayers().get(layerIdx);
            if (layer != null)
            {
                signed |= StargateHelper.recordDialSign(gate, dhdFrame, layer, layerIdx);
                StargateHelper.recordIrisLever(gate, dhdFrame, layer, layerIdx);
                StargateHelper.recordRedstoneMarkers(gate, dhdFrame, layer, layerIdx);
            }
        }
        gate.setGateDialLeverBlock(clicked);
        gate.setGateSignPowered(signed);
        gate.setDhdType(dhd.shape().getName());
        StargateHelper.applyRedstoneWiring(gate, dhdFrame, best.ring());
        return new Outcome(gate, null);
    }

    private static String describe(final Placement p)
    {
        return p.ring().getShapeName() + " at " + p.frame().iterator().next();
    }
}
