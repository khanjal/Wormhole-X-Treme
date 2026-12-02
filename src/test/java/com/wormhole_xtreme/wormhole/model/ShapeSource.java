package com.wormhole_xtreme.wormhole.model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.bukkit.block.BlockFace;

import com.wormhole_xtreme.wormhole.logic.GateGrid;

/**
 * Where a behaviour test reads its shapes from: the frozen version 2 files, which the tests have always read, or the rings the
 * plugin now ships. The two are the same cells (ShippedRingsAreTheFrozenShapesTest), so a test that reads either must say the
 * same; running it against both is what keeps the shipped rings covered once the shipped files stopped being version 2.
 */
enum ShapeSource
{
    /** The frozen copies of what 1.14 shipped. */
    FROZEN(Paths.get("src/test/resources/shapes/legacy")),

    /** The rings in the jar. */
    SHIPPED_RING(Paths.get("src/main/resources/shapes/gate"));

    private final Path directory;

    ShapeSource(final Path directory)
    {
        this.directory = directory;
    }

    /** Whether this source has a shape of that name: the old paired names are frozen files only. */
    boolean has(final String name)
    {
        final Path file = directory.resolve(name + ".shape");
        if (!Files.isRegularFile(file))
        {
            return false;
        }
        try
        {
            // Minimal and MinimalSignDial are still version 2 files in the jar, so not rings.
            return (this == FROZEN) || ShapeHeader.read(Files.readAllLines(file).toArray(new String[0])).isV3();
        }
        catch (final IOException e)
        {
            throw new java.io.UncheckedIOException(e);
        }
    }

    Stargate3DShape load(final String name) throws IOException
    {
        final String[] lines = Files.readAllLines(directory.resolve(name + ".shape")).toArray(new String[0]);
        return (this == SHIPPED_RING) ? new RingShape(lines) : new Stargate3DShape(lines);
    }

    /**
     * The grid with the cell where the button's holder stands (a ring's {@code :DHD}) at a block.
     *
     * @return the grid, or null if the shape names no such cell
     */
    GateGrid gridAtHolder(final Stargate3DShape shape, final int x, final int y, final int z, final BlockFace facing)
    {
        if (this == FROZEN)
        {
            return GateGrid.fromActivationHolder(shape, x, y, z, facing);
        }
        for (int layerIdx = 1; layerIdx < shape.getShapeLayers().size(); layerIdx++)
        {
            final StargateShapeLayer layer = shape.getShapeLayers().get(layerIdx);
            if ((layer != null) && (layer.getLayerDhdPosition().length >= 3))
            {
                return GateGrid.fromMarker(layerIdx, layer.getLayerDhdPosition(), x, y, z, facing);
            }
        }
        return null;
    }
}
