package com.wormhole_xtreme.wormhole.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A {@code Version=3} DHD type: the cells of a DHD and nothing of the ring's (plan #46, "Three terms").
 *
 * <p>Written in the ring's own cell grammar, so the preview and the docs viewer can read it with the
 * same code: {@code :A} is the block the button hangs on (required), {@code :D} the block the dial sign
 * hangs on, {@code :IA} the iris lever's, and {@code [RD]}, {@code [RS]}, {@code [RA]} the redstone
 * cells. {@code [S]} and {@code [I]} cells give the DHD its pillar. A type's own geometry means its
 * redstone cells need no per-ring height table.
 *
 * <p>This is deliberately not a {@link StargateShape}: it has no portal, no exit and no woosh, and it
 * must never be registered where gate shapes are looked up. Inert for now: nothing detects or builds
 * from it yet.
 */
public final class DhdShape
{
    private static final Pattern CELL = Pattern.compile("\\[(.+?)\\]");
    private static final Pattern LAYER_HEADER = Pattern.compile("Layer#(\\d+)=");

    /**
     * Where a marker sits in a DHD type.
     *
     * @param layer
     *            the {@code Layer#N} it is in
     * @param position
     *            {@code {0, y, z}} in that layer's own coordinates, as {@link StargateShapeLayer} gives them
     */
    public record Marker(int layer, int[] position)
    {
        /** @return a copy of the position */
        @Override
        public int[] position()
        {
            return position.clone();
        }

        @Override
        public boolean equals(final Object other)
        {
            return other instanceof Marker m && m.layer == layer && java.util.Arrays.equals(m.position, position);
        }

        @Override
        public int hashCode()
        {
            return (31 * layer) + java.util.Arrays.hashCode(position);
        }

        @Override
        public String toString()
        {
            return "Marker[layer=" + layer + ", position=" + java.util.Arrays.toString(position) + "]";
        }
    }

    private final String name;
    private final int range;
    private final List<StargateShapeLayer> layers = new ArrayList<>();

    private Marker activation;
    private Marker dialSign;
    private Marker irisLever;
    private Marker redstoneDial;
    private Marker redstoneSign;
    private Marker redstoneActivated;

    /**
     * Parses a DHD type.
     *
     * @param fileLines
     *            a {@code Version=3} file with {@code Type=DHD}
     * @throws IllegalArgumentException
     *             if the file breaks a rule in {@link ShapeV3Rules}
     */
    public DhdShape(final String[] fileLines)
    {
        ShapeV3Rules.requireValid(fileLines, ShapeKind.DHD);
        final ShapeHeader header = ShapeHeader.read(fileLines);
        name = header.name();
        range = readRange(fileLines);
        readLayers(fileLines);
        for (int i = 0; i < layers.size(); i++)
        {
            final StargateShapeLayer layer = layers.get(i);
            if (layer != null)
            {
                activation = markerOr(activation, i, layer.getLayerActivationPosition());
                dialSign = markerOr(dialSign, i, layer.getLayerDialSignPosition());
                irisLever = markerOr(irisLever, i, layer.getLayerIrisActivationPosition());
                redstoneDial = markerOr(redstoneDial, i, layer.getLayerRedstoneDialActivationPosition());
                redstoneSign = markerOr(redstoneSign, i, layer.getLayerRedstoneSignActivationPosition());
                redstoneActivated = markerOr(redstoneActivated, i, layer.getLayerRedstoneGateActivatedPosition());
            }
        }
        ShapeV3Rules.requireModel(fileLines, layers);
    }

    private static Marker markerOr(final Marker found, final int layer, final int[] position)
    {
        return position.length == 3 ? new Marker(layer, position) : found;
    }

    private static int readRange(final String[] fileLines)
    {
        for (final String raw : fileLines)
        {
            final String line = raw.trim();
            if (!line.startsWith("#"))
            {
                final String setting = Stargate3DShape.normaliseSetting(line);
                if (setting.startsWith("RANGE="))
                {
                    return ShapeV3Rules.parseRange(setting.substring("RANGE=".length()));
                }
            }
        }
        return 0;
    }

    /**
     * Reads each {@code Layer#N=} block; the first layer's rows set the grid, as in a ring. It trusts the file to
     * have passed {@link ShapeV3Rules#requireValid} first, which the constructor guarantees.
     */
    private void readLayers(final String[] fileLines)
    {
        int height = -1;
        int width = -1;
        for (int i = 0; i < fileLines.length; i++)
        {
            final Matcher header = LAYER_HEADER.matcher(fileLines[i]);
            if (header.matches())
            {
                // The rules guarantee the rows follow the header directly, from the first column, with nothing between.
                final List<String> rows = rowsAfter(fileLines, i + 1);
                if (height < 0)
                {
                    height = rows.size();
                    width = cellsIn(rows.get(0));
                }
                store(Integer.parseInt(header.group(1)), rows, height, width);
            }
        }
    }

    private static List<String> rowsAfter(final String[] fileLines, final int from)
    {
        final List<String> rows = new ArrayList<>();
        for (int j = from; j < fileLines.length && fileLines[j].startsWith("["); j++)
        {
            rows.add(fileLines[j]);
        }
        return rows;
    }

    private void store(final int layer, final List<String> rows, final int height, final int width)
    {
        if (layer < 1 || layer > ShapeV3Rules.MAX_LAYER)
        {
            throw new IllegalArgumentException("Layer#" + layer + "= is out of range");
        }
        while (layers.size() <= layer)
        {
            layers.add(null);
        }
        layers.set(layer, new StargateShapeLayer(rows.toArray(new String[0]), height, width));
    }

    private static int cellsIn(final String row)
    {
        final Matcher cells = CELL.matcher(row);
        int count = 0;
        while (cells.find())
        {
            count++;
        }
        return count;
    }

    /** @return the type's name, the {@code Name=} line */
    public String getName()
    {
        return name;
    }

    /** @return {@code RANGE=} in blocks, or 0 if the file sets none (the server's {@code dhd-range} then applies) */
    public int getRange()
    {
        return range;
    }

    /** @return the layers as loaded, for the model check */
    List<StargateShapeLayer> getLayersForCheck()
    {
        return layers;
    }

    /** @return the layers by number, with a null where a number is not used; read-only */
    public List<StargateShapeLayer> getLayers()
    {
        return Collections.unmodifiableList(layers);
    }

    /** @return the {@code :A} cell, the block the button hangs on; every DHD type has one */
    public Marker getActivation()
    {
        return activation;
    }

    /** @return the {@code :D} cell, if the type hangs a dial sign */
    public Optional<Marker> getDialSign()
    {
        return Optional.ofNullable(dialSign);
    }

    /** @return the {@code :IA} cell, if the type has an iris lever */
    public Optional<Marker> getIrisLever()
    {
        return Optional.ofNullable(irisLever);
    }

    /** @return the {@code [RD]} cell, if the type dials by redstone */
    public Optional<Marker> getRedstoneDial()
    {
        return Optional.ofNullable(redstoneDial);
    }

    /** @return the {@code [RS]} cell, if the type cycles the sign by redstone */
    public Optional<Marker> getRedstoneSign()
    {
        return Optional.ofNullable(redstoneSign);
    }

    /** @return the {@code [RA]} cell, if the type gives a redstone signal while the gate is open */
    public Optional<Marker> getRedstoneActivated()
    {
        return Optional.ofNullable(redstoneActivated);
    }

    /** @return true if the type hangs a dial sign, which is what makes a DHD a sign DHD */
    public boolean hasSign()
    {
        return dialSign != null;
    }
}
