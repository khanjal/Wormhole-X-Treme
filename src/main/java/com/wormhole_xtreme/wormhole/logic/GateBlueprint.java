package com.wormhole_xtreme.wormhole.logic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;

import com.wormhole_xtreme.wormhole.model.DhdShape;
import com.wormhole_xtreme.wormhole.model.MaterialGroup;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;
import com.wormhole_xtreme.wormhole.model.StargateShapeLayer;
import com.wormhole_xtreme.wormhole.utils.WorldUtils;

/**
 * Every block a player places to build a shape, in world coordinates, without a world.
 *
 * <p>Only what the builder puts down: the frame, the chevrons, the DHD's button and a sign-dial
 * shape's sign. The name sign, iris lever and redstone come from the plugin when the gate is
 * completed. The opening is listed apart, since it is air until the gate is dialled.
 */
public final class GateBlueprint
{
    /** What a blueprint cell is. */
    public enum Part
    {
        /** A frame block, or a chevron that may be built from the frame material. */
        FRAME,
        /**
         * A {@code [C]} cell, which must be the chevron material when the gate has one, or an
         * {@code [S:C]} cell, which takes the frame material too.
         */
        CHEVRON,
        /** The button on the DHD, in front of its activation block. */
        BUTTON,
        /** The dial sign, in front of its holder. */
        DIAL_SIGN,
        /** A cell of the opening, where the wormhole or the iris stands. */
        PORTAL
    }

    /**
     * One block of a blueprint.
     *
     * @param x
     *            world x
     * @param y
     *            world y
     * @param z
     *            world z
     * @param part
     *            what it is
     * @param wave
     *            the chevron wave that lights it, or 0 for a block that does not light
     * @param dhd
     *            whether it belongs to the DHD rather than the ring
     * @param layer
     *            the shape layer it is built in, from 1, or 0 where that is not known
     * @param lenient
     *            whether a {@code [S:C]} chevron, which takes the frame material too
     */
    public record Cell(int x, int y, int z, Part part, int wave, boolean dhd, int layer, boolean lenient)
    {
        /** A cell that is not a lenient chevron. */
        public Cell(final int x, final int y, final int z, final Part part, final int wave, final boolean dhd,
            final int layer)
        {
            this(x, y, z, part, wave, dhd, layer, false);
        }

        /** A cell of the ring, in no particular layer. */
        public Cell(final int x, final int y, final int z, final Part part, final int wave)
        {
            this(x, y, z, part, wave, false, 0);
        }

        /** A cell in no particular layer. */
        public Cell(final int x, final int y, final int z, final Part part, final int wave, final boolean dhd)
        {
            this(x, y, z, part, wave, dhd, 0);
        }
    }

    /** What one material of a gate is for, as {@code gate preview material} names it. */
    public enum Role
    {
        FRAME, CHEVRON, LIGHT, PORTAL, IRIS, SIGN;

        /** @return the word a player types for it */
        public String word()
        {
            return name().toLowerCase(Locale.ROOT);
        }

        /**
         * @param word
         *            what was typed
         * @return the role, or null for any other word
         */
        public static Role named(final String word)
        {
            if (word == null)
            {
                return null;
            }
            // With or without the leading dash: a role shares its slot with a material group's
            // name, and the bare form has to go on working for anybody who learnt it.
            final String typed = word.startsWith("-") ? word.substring(1) : word;
            for (final Role role : values())
            {
                if (role.word().equalsIgnoreCase(typed))
                {
                    return role;
                }
            }
            return null;
        }

        /** This role as it is offered and documented: the word with its leading dash. */
        public String option()
        {
            return "-" + word();
        }
    }

    /**
     * The materials a blueprint is drawn in.
     *
     * @param structure
     *            the frame
     * @param chevron
     *            the chevrons, or null where the gate has none and they are frame
     * @param light
     *            what a lit chevron shows when it has no lit form of its own
     * @param portal
     *            the open wormhole
     * @param iris
     *            the closed iris
     * @param sign
     *            the dial sign
     */
    public record Palette(Material structure, Material chevron, Material light, Material portal, Material iris,
        Material sign)
    {
        /**
         * The materials a gate of this shape and group is built from, resolved the way a
         * completed gate resolves them.
         *
         * @param group
         *            the material group, or null for the shape's own defaults
         */
        public static Palette of(final Stargate3DShape shape, final MaterialGroup group)
        {
            final Stargate gate = new Stargate();
            gate.setGateShape(shape);
            gate.setGateMaterialGroup(group);
            return new Palette(gate.getEffectiveStructureMaterial(), gate.getEffectiveChevronMaterial(),
                gate.getEffectiveLightMaterial(), gate.getEffectivePortalMaterial(), gate.getEffectiveIrisMaterial(),
                gate.getEffectiveSignMaterial());
        }

        /**
         * @param role
         *            which material
         * @param material
         *            what it becomes
         * @return this palette with that one material changed
         */
        public Palette with(final Role role, final Material material)
        {
            return switch (role)
            {
                case FRAME -> new Palette(material, chevron, light, portal, iris, sign);
                case CHEVRON -> new Palette(structure, material, light, portal, iris, sign);
                case LIGHT -> new Palette(structure, chevron, material, portal, iris, sign);
                case PORTAL -> new Palette(structure, chevron, light, material, iris, sign);
                case IRIS -> new Palette(structure, chevron, light, portal, material, sign);
                case SIGN -> new Palette(structure, chevron, light, portal, iris, material);
            };
        }

        /**
         * @param cell
         *            a blueprint cell
         * @return what that cell is built from; an opening cell shows the wormhole
         */
        public Material materialOf(final Cell cell)
        {
            return switch (cell.part())
            {
                case FRAME -> ((cell.wave() > 0) && (chevron != null)) ? chevron : structure;
                case CHEVRON -> (chevron != null) ? chevron : structure;
                case BUTTON -> Material.STONE_BUTTON;
                case DIAL_SIGN -> sign;
                case PORTAL -> portal;
            };
        }
    }

    /** Minecraft's yaw quarters, from 0: south, west, north, east. */
    private static final BlockFace[] YAW_FACES = { BlockFace.SOUTH, BlockFace.WEST, BlockFace.NORTH, BlockFace.EAST };

    /** How far in front of the player the DHD, or any frame block nearer than it, stands. */
    private static final int CLEARANCE = 1;

    private GateBlueprint() {}

    /**
     * The cardinal direction a yaw is nearest.
     *
     * @param yaw
     *            a player's yaw, in degrees
     * @return north, south, east or west
     */
    public static BlockFace facingOf(final float yaw)
    {
        return YAW_FACES[Math.floorMod(Math.round(yaw / 90.0f), 4)];
    }

    /**
     * Where a shape stands when previewed in front of a player: its DHD in the block straight
     * ahead, its button facing them in the block they stand in, its bottom row level with their
     * feet, and no frame block nearer than the DHD's.
     *
     * @param feetX
     *            the block x the player stands in
     * @param feetY
     *            the block y the player stands in
     * @param feetZ
     *            the block z the player stands in
     * @param looking
     *            the cardinal direction the player looks
     * @return the grid, or null if the shape names no activation cell
     */
    public static GateGrid inFrontOf(final Stargate3DShape shape, final int feetX, final int feetY, final int feetZ,
        final BlockFace looking)
    {
        final List<StargateShapeLayer> layers = shape.getShapeLayers();
        final int act = shape.getShapeActivationLayer();
        if ((layers == null) || (act < 1) || (layers.size() <= act) || (layers.get(act) == null))
        {
            return null;
        }
        final int[] pos = layers.get(act).getLayerActivationPosition();
        if (pos.length < 3)
        {
            return null;
        }
        // Blocks in layers past the DHD's stand between it and the player, so it steps back for them.
        final int ahead = CLEARANCE + Math.max(0, lastBuiltLayer(layers) - act);
        return GateGrid.fromActivationHolder(shape, feetX + (ahead * looking.getModX()), feetY + pos[1],
            feetZ + (ahead * looking.getModZ()), WorldUtils.getInverseDirection(looking));
    }

    /**
     * Where a version 3 ring and its DHD stand, as two grids.
     *
     * @param ring
     *            the ring's grid
     * @param dhd
     *            the DHD type's grid, with its {@code :A} on the holder; its layers grow the way the ring's do
     */
    public record RingStand(GateGrid ring, GateGrid dhd) {}

    /** How many blocks behind the DHD the ring stands when the ring does not say where its DHD goes (plan #46, piece 5; a proposal). */
    public static final int DEFAULT_DHD_DISTANCE = 4;

    /**
     * Where a version 3 ring and a DHD type stand when previewed in front of a player: the DHD's holder
     * straight ahead, its button facing the player and its lowest row level with their feet, and the ring
     * behind it. A ring that says where its DHD goes ({@code :DHD}) is stood so that spot is the holder;
     * otherwise the ring is {@code dhdDistance} blocks behind it, centred on its column.
     *
     * @param ring
     *            the ring
     * @param dhd
     *            the DHD type
     * @param looking
     *            the cardinal direction the player looks
     * @param dhdDistance
     *            blocks between the DHD's holder and the ring's front plane when the ring names no spot; at
     *            least 1, raised to the ring's depth so none of its layers reaches the DHD, and within the DHD
     *            type's range
     * @return the two grids, or empty if the DHD would stand in the ring's opening, woosh, exits or frame, or too far
     */
    public static java.util.Optional<RingStand> ringStand(final RingShape ring, final DhdShape dhd, final int feetX,
        final int feetY, final int feetZ, final BlockFace looking, final int dhdDistance)
    {
        return ringStandAt(ring, dhd, feetX + (CLEARANCE * looking.getModX()), feetY + dhd.getActivation().position()[1],
            feetZ + (CLEARANCE * looking.getModZ()), WorldUtils.getInverseDirection(looking), dhdDistance);
    }

    /**
     * {@link #ringStand} for a DHD holder at a given block, as the console build names one: the holder's
     * world position and the way its button faces, not where a player stands.
     *
     * @param holderX
     *            the x of the block the DHD's button hangs on (its {@code :A})
     * @param holderY
     *            the y of that block
     * @param holderZ
     *            the z of that block
     * @param facing
     *            the way the button faces, toward whoever presses it; the ring stands behind the DHD
     * @param dhdDistance
     *            as for {@link #ringStand}
     * @return the two grids, or empty as for {@link #ringStand}
     */
    public static java.util.Optional<RingStand> ringStandAt(final RingShape ring, final DhdShape dhd, final int holderX,
        final int holderY, final int holderZ, final BlockFace facing, final int dhdDistance)
    {
        final BlockFace looking = WorldUtils.getInverseDirection(facing);
        // Ring layers in front of its first stand between the ring's plane and the DHD, as they do for a version 2
        // shape, so the ring steps back by its depth: no frame block lands on the holder or the button.
        final int distance = Math.max(dhdDistance, lastBuiltLayer(ring.getShapeLayers()));
        if (dhdDistance < 1 || distance > DhdRange.of(dhd))
        {
            return java.util.Optional.empty();
        }
        final BlockFace right = WorldUtils.getPerpendicularRightDirection(facing);
        final DhdShape.Marker a = dhd.getActivation();
        final int feetY = holderY - a.position()[1];
        final GateGrid dhdGrid = GateGrid.fromMarker(a.layer(), a.position(), holderX, holderY, holderZ, facing);
        final GateGrid ringGrid;
        if (ring.hasDhdSpot())
        {
            ringGrid = GateGrid.fromMarker(ring.getDhdLayer(), ring.getDhdPosition(), holderX, holderY, holderZ, facing);
        }
        else
        {
            final int width = ringWidth(ring);
            final int planeX = holderX + (distance * looking.getModX());
            final int planeZ = holderZ + (distance * looking.getModZ());
            final int half = (width - 1) / 2;
            ringGrid = new GateGrid(planeX - (half * right.getModX()), feetY, planeZ - (half * right.getModZ()), facing, right);
        }
        if (dhdInWorkingSpace(ring, ringGrid, dhd, dhdGrid))
        {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new RingStand(ringGrid, dhdGrid));
    }

    /** The ring's width in cells: one past its highest column. */
    private static int ringWidth(final RingShape ring)
    {
        int widest = 0;
        for (final StargateShapeLayer layer : ring.getShapeLayers())
        {
            if (layer != null)
            {
                for (final Integer[] p : layer.getLayerBlockPositions())
                {
                    widest = Math.max(widest, p[2] + 1);
                }
            }
        }
        return widest;
    }

    /**
     * Whether any cell of a DHD (its frame, the holders and what hangs on them) falls in the ring's opening,
     * woosh, exits, or its own frame and chevrons: two blocks may not share a cell.
     *
     * @return true if it does, so the DHD may not stand there
     */
    public static boolean dhdInWorkingSpace(final RingShape ring, final GateGrid ringGrid, final DhdShape dhd,
        final GateGrid dhdGrid)
    {
        final Set<String> space = new java.util.HashSet<>();
        for (final Cell c : openingOf(ring, ringGrid))
        {
            space.add(c.x() + "," + c.y() + "," + c.z());
        }
        for (final Cell c : wooshOf(ring, ringGrid))
        {
            space.add(c.x() + "," + c.y() + "," + c.z());
        }
        for (int layerIdx = 1; layerIdx < ring.getShapeLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = ring.getShapeLayers().get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            for (final int[] exit : new int[][] {layer.getLayerPlayerExitPosition(), layer.getLayerMinecartExitPosition()})
            {
                if (exit != null && exit.length == 3)
                {
                    space.add(ringGrid.x(layerIdx, exit[2]) + "," + ringGrid.y(exit[1]) + "," + ringGrid.z(layerIdx, exit[2]));
                }
            }
        }
        for (final Cell c : of(ring, ringGrid))
        {
            space.add(c.x() + "," + c.y() + "," + c.z());
        }
        for (final Cell c : dhdCells(dhd, dhdGrid))
        {
            if (space.contains(c.x() + "," + c.y() + "," + c.z()))
            {
                return true;
            }
        }
        return false;
    }

    /** What the builder places for a DHD type: its frame blocks, the button in front of {@code :A}, a sign in front of {@code :D}. */
    private static List<Cell> dhdCells(final DhdShape dhd, final GateGrid grid)
    {
        final List<Cell> cells = new ArrayList<>();
        final List<Cell> fronts = new ArrayList<>();
        for (int layerIdx = 1; layerIdx < dhd.getLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = dhd.getLayers().get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            addAll(cells, grid, layerIdx, layer.getLayerBlockPositions(), Part.FRAME, Map.of(), true);
            addInFront(fronts, grid, layerIdx, layer.getLayerActivationPosition(), Part.BUTTON);
            addInFront(fronts, grid, layerIdx, layer.getLayerDialSignPosition(), Part.DIAL_SIGN);
        }
        cells.addAll(fronts);
        return cells;
    }

    /**
     * Every block a builder places for a version 3 ring and its DHD: the ring's, then the DHD's (marked as
     * the DHD's, so hiding it never opens a hole in the ring).
     *
     * @param ringGrid
     *            where the ring stands
     * @param dhdGrid
     *            where the DHD stands, its {@code :A} on its holder
     * @return the cells
     */
    public static List<Cell> of(final RingShape ring, final GateGrid ringGrid, final DhdShape dhd, final GateGrid dhdGrid)
    {
        final List<Cell> cells = new ArrayList<>(of(ring, ringGrid));
        cells.addAll(dhdCells(dhd, dhdGrid));
        return cells;
    }

    /**
     * Every block a builder places for a shape standing on a grid.
     *
     * <p>A frame block in a layer with no opening and no chevron in it is the DHD's, as are the
     * button and the dial sign. Where the DHD shares a layer with the ring, as a horizontal gate's
     * does, only the button and sign are counted, so hiding the DHD never opens a hole in the ring.
     *
     * @param grid
     *            where it stands
     * @return the cells, frame and chevrons layer by layer, then the button and dial sign
     */
    public static List<Cell> of(final Stargate3DShape shape, final GateGrid grid)
    {
        final List<Cell> cells = new ArrayList<>();
        final List<Cell> fronts = new ArrayList<>();
        final List<StargateShapeLayer> layers = shape.getShapeLayers();
        for (int layerIdx = 1; layerIdx < layers.size(); layerIdx++)
        {
            final StargateShapeLayer layer = layers.get(layerIdx);
            if (layer == null)
            {
                continue;
            }
            final Map<Long, Integer> waves = wavesOf(layer);
            // A version 3 ring has no DHD in it, so no layer of it is ever "the DHD's": a frame-only layer in front is
            // the ring's own (the guess is for a version 2 shape, whose DHD is part of the template).
            final boolean dhdLayer = !(shape instanceof RingShape) && waves.isEmpty()
                && layer.getLayerPortalPositions().isEmpty() && !edgesOpening(layer, layers.get(layerIdx - 1));
            addAll(cells, grid, layerIdx, layer.getLayerBlockPositions(), Part.FRAME, waves, dhdLayer);
            addChevrons(cells, grid, layerIdx, layer, waves, dhdLayer);
            if (layerIdx == shape.getShapeActivationLayer())
            {
                addInFront(fronts, grid, layerIdx, layer.getLayerActivationPosition(), Part.BUTTON);
            }
            addInFront(fronts, grid, layerIdx, layer.getLayerDialSignPosition(), Part.DIAL_SIGN);
        }
        cells.addAll(fronts);
        return cells;
    }

    /**
     * The cells of a shape's opening, where the wormhole and the iris are drawn.
     *
     * @param grid
     *            where it stands
     * @return the opening's cells
     */
    public static List<Cell> openingOf(final Stargate3DShape shape, final GateGrid grid)
    {
        final List<Cell> cells = new ArrayList<>();
        final List<StargateShapeLayer> layers = shape.getShapeLayers();
        for (int layerIdx = 1; layerIdx < layers.size(); layerIdx++)
        {
            final StargateShapeLayer layer = layers.get(layerIdx);
            if (layer != null)
            {
                addAll(cells, grid, layerIdx, layer.getLayerPortalPositions(), Part.PORTAL, Map.of(), false);
            }
        }
        return cells;
    }

    /**
     * The cells the kawoosh reaches, each carrying the step of the woosh it shows at.
     *
     * @param grid
     *            where it stands
     * @return the woosh's cells, in step order within each layer
     */
    public static List<Cell> wooshOf(final Stargate3DShape shape, final GateGrid grid)
    {
        final List<Cell> cells = new ArrayList<>();
        final List<StargateShapeLayer> layers = shape.getShapeLayers();
        for (int layerIdx = 1; layerIdx < layers.size(); layerIdx++)
        {
            final StargateShapeLayer layer = layers.get(layerIdx);
            final List<List<Integer[]>> steps = (layer == null) ? null : layer.getLayerWooshPositions();
            if (steps == null)
            {
                continue;
            }
            for (int step = 1; step < steps.size(); step++)
            {
                if (steps.get(step) == null)
                {
                    continue;
                }
                for (final Integer[] pos : steps.get(step))
                {
                    cells.add(new Cell(grid.x(layerIdx, pos[2]), grid.y(pos[1]), grid.z(layerIdx, pos[2]), Part.PORTAL,
                        step, false, layerIdx));
                }
            }
        }
        return cells;
    }

    /** The highest layer with a frame or chevron block; the kawoosh may reach past it. */
    private static int lastBuiltLayer(final List<StargateShapeLayer> layers)
    {
        for (int layerIdx = layers.size() - 1; layerIdx > 0; layerIdx--)
        {
            final StargateShapeLayer layer = layers.get(layerIdx);
            if ((layer != null)
                && (!layer.getLayerBlockPositions().isEmpty() || !layer.getLayerChevronPositions().isEmpty()))
            {
                return layerIdx;
            }
        }
        return 0;
    }

    /**
     * Whether a layer's frame closes off the opening in the layer before it, as a horizontal
     * gate's near edge does, making it ring rather than DHD even with no chevron in it.
     */
    private static boolean edgesOpening(final StargateShapeLayer layer, final StargateShapeLayer previous)
    {
        if (previous == null)
        {
            return false;
        }
        final Set<Long> opening = previous.getLayerPortalPositions().stream()
            .map(StargateHelper::cellKey)
            .collect(Collectors.toSet());
        final List<Integer[]> frame = new ArrayList<>(layer.getLayerBlockPositions());
        frame.addAll(layer.getLayerChevronPositions());
        for (final Integer[] pos : frame)
        {
            if (opening.contains(StargateHelper.cellKey(pos)))
            {
                return true;
            }
        }
        return false;
    }

    /** Which wave lights each cell of a layer, keyed as {@link StargateHelper#cellKey}. */
    private static Map<Long, Integer> wavesOf(final StargateShapeLayer layer)
    {
        final Map<Long, Integer> waves = new HashMap<>();
        final List<List<Integer[]>> lights = layer.getLayerLightPositions();
        if (lights == null)
        {
            return waves;
        }
        for (int wave = 1; wave < lights.size(); wave++)
        {
            if (lights.get(wave) == null)
            {
                continue;
            }
            for (final Integer[] pos : lights.get(wave))
            {
                waves.put(StargateHelper.cellKey(pos), wave);
            }
        }
        return waves;
    }

    private static void addAll(final List<Cell> cells, final GateGrid grid, final int layerIdx,
        final List<Integer[]> positions, final Part part, final Map<Long, Integer> waves, final boolean dhd)
    {
        for (final Integer[] pos : positions)
        {
            final int row = pos[1].intValue();
            final int col = pos[2].intValue();
            cells.add(new Cell(grid.x(layerIdx, col), grid.y(row), grid.z(layerIdx, col), part,
                waves.getOrDefault(StargateHelper.cellKey(pos), 0), dhd, layerIdx));
        }
    }

    /** A layer's chevron cells, each marked lenient where the shape wrote {@code [S:C]}. */
    private static void addChevrons(final List<Cell> cells, final GateGrid grid, final int layerIdx,
        final StargateShapeLayer layer, final Map<Long, Integer> waves, final boolean dhd)
    {
        final Set<Long> lenient = layer.getLayerLenientChevronPositions().stream()
            .map(StargateHelper::cellKey).collect(Collectors.toSet());
        for (final Integer[] pos : layer.getLayerChevronPositions())
        {
            final int row = pos[1].intValue();
            final int col = pos[2].intValue();
            final long key = StargateHelper.cellKey(pos);
            cells.add(new Cell(grid.x(layerIdx, col), grid.y(row), grid.z(layerIdx, col), Part.CHEVRON,
                waves.getOrDefault(key, 0), dhd, layerIdx, lenient.contains(key)));
        }
    }

    private static void addInFront(final List<Cell> cells, final GateGrid grid, final int layerIdx,
        final int[] pos, final Part part)
    {
        if (pos.length < 3)
        {
            return;
        }
        final BlockFace facing = grid.facing();
        cells.add(new Cell(grid.x(layerIdx, pos[2]) + facing.getModX(), grid.y(pos[1]),
            grid.z(layerIdx, pos[2]) + facing.getModZ(), part, 0, true, layerIdx));
    }
}
