package com.wormhole_xtreme.wormhole.model;

/**
 * A {@code Version=3} ring: a gate shape without a DHD pillar (plan #46, "Three terms").
 *
 * <p>Parsed by the same grammar as a legacy shape, so everything a {@link Stargate3DShape} knows
 * about frame, portal, woosh, lights and exits is here unchanged. What differs is what it may not
 * say (no {@code :A}, {@code :D}, {@code :IA} or redstone cells, see {@link ShapeV3Rules}) and the one
 * thing it may add: {@code :DHD}, where a DHD is drawn and where the build guide tells a builder to
 * put it. Detection does not insist on it.
 *
 * <p>Inert for now: nothing builds or detects a gate from this class yet.
 */
public class RingShape extends Stargate3DShape
{
    private final int dhdLayer;
    private final int[] dhdPosition;

    /**
     * Parses a ring.
     *
     * @param fileLines
     *            a {@code Version=3} file with no {@code Type=}, or {@code Type=Ring}
     * @throws IllegalArgumentException
     *             if the file breaks a rule in {@link ShapeV3Rules}, or has no {@code :EP}
     */
    public RingShape(final String[] fileLines)
    {
        super(endedByBlankLine(ShapeV3Rules.requireValid(fileLines, ShapeKind.RING)));
        // The header's name is the one the registry keys by and the rules checked; the legacy
        // reader takes the last Name= untrimmed and misses "Name = X", so a ring says it outright.
        setShapeName(ShapeHeader.read(fileLines).name());
        int layer = -1;
        int[] position = {};
        for (int i = 0; i < getShapeLayers().size(); i++)
        {
            final StargateShapeLayer candidate = getShapeLayers().get(i);
            if (candidate != null && candidate.getLayerDhdPosition().length == 3)
            {
                layer = i;
                position = candidate.getLayerDhdPosition();
            }
        }
        dhdLayer = layer;
        dhdPosition = position;
        final java.util.Map<String, Integer> found = new java.util.LinkedHashMap<>();
        found.put("DHD", layer >= 0 ? 1 : 0);
        found.put("EP", getShapeEnterPosition().length == 3 ? 1 : 0);
        int layers = 0;
        for (final StargateShapeLayer l : getShapeLayers())
        {
            layers += l == null ? 0 : 1;
        }
        ShapeV3Rules.requireMatches(fileLines, layers, found);
    }

    /**
     * The legacy layer reader looks one line past the last row, so a file whose last line is a row
     * would run off its end; a ring is read with a blank line added, which every rule treats as nothing.
     */
    private static String[] endedByBlankLine(final String[] fileLines)
    {
        final String[] out = java.util.Arrays.copyOf(fileLines, fileLines.length + 1);
        out[fileLines.length] = "";
        return out;
    }

    /** @return the layer holding {@code :DHD}, or -1 if the ring does not say where a DHD goes */
    public int getDhdLayer()
    {
        return dhdLayer;
    }

    /**
     * The {@code :DHD} cell, in the layer's own coordinates (the first number is always 0), as
     * {@link StargateShapeLayer} gives every other single-cell marker.
     *
     * @return the position, or an empty array if the ring has no {@code :DHD}
     */
    public int[] getDhdPosition()
    {
        return dhdPosition.clone();
    }

    /** @return true if the ring says where a DHD goes */
    public boolean hasDhdSpot()
    {
        return dhdLayer >= 0;
    }

    /**
     * {@code REDSTONE_ACTIVATED=} belonged to the DHD that used to be in the file, and the DHD type
     * owns its redstone cells now, so a v3 ring ignores it.
     *
     * @return false, always
     */
    @Override
    public boolean isShapeRedstoneActivated()
    {
        return false;
    }
}
