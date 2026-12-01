package com.wormhole_xtreme.wormhole.model.preview;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.FaceAttachable;

import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Cell;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint.Part;
import com.wormhole_xtreme.wormhole.logic.StargateHelper;
import com.wormhole_xtreme.wormhole.logic.DhdRange;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.preview.GatePreviews.Outcome;
import com.wormhole_xtreme.wormhole.model.preview.GatePreviews.Placed;
import com.wormhole_xtreme.wormhole.model.ring.RingIndex;
import com.wormhole_xtreme.wormhole.plugin.CoreProtectLog;

/**
 * Turns a preview into real blocks for {@code gate preview place}, after checking every block it would
 * take, so a refusal leaves the world as it was.
 */
final class PreviewPlacer
{
    /** How many blocks in the way are named; the guide marks the rest. */
    private static final int NAMED = 5;

    private PreviewPlacer() {}

    static Placed place(final GatePreview preview, final boolean overAGate)
    {
        if (!StargateHelper.isPossibleGateFrameMaterial(preview.palette().structure()))
        {
            return refused(Outcome.NOT_FINDABLE);
        }
        final List<Cell> all = new ArrayList<>(preview.cells());
        all.addAll(preview.opening());
        final Outcome unreachable = unreachable(preview.world(), all);
        if (unreachable != null)
        {
            return refused(unreachable);
        }
        final boolean ring = preview.shape() instanceof RingShape;
        final Outcome beyond = ring ? ringUnreachable(preview, all) : null;
        if (beyond != null)
        {
            return refused(beyond);
        }
        final Stargate under = overAGate ? gateUnder(preview.world(), all) : null;
        final List<String> inTheWay = inTheWay(preview, all, under);
        if (!inTheWay.isEmpty())
        {
            return new Placed(Outcome.IN_THE_WAY, inTheWay, null, null);
        }
        return placeAndFind(preview, under, ring ? new ArrayList<>() : null);
    }

    /**
     * Builds the blocks and finds the gate they made. A ring (which has an undo list) that is not kept, whether it
     * was not found, found nothing to repair, or something threw part-way through building or searching, is put
     * back as it was, last block first, not left standing as stray blocks.
     */
    private static Placed placeAndFind(final GatePreview preview, final Stargate under, final List<Runnable> undo)
    {
        Placed result = null;
        boolean handled = false;
        try
        {
            final Block button = build(preview, undo);
            result = (under != null) ? repaired(under, button) : find(preview, button);
        }
        catch (final RuntimeException broken)
        {
            handled = true;
            takeBack(undo, broken, true);
            throw broken;
        }
        finally
        {
            if (result == null && !handled)
            {
                // An Error is on its way out: take the ring back, and keep what a step throws as a RuntimeException from replacing it
                // (a second Error from a step can: it is not caught, so it propagates in place of the first).
                takeBack(undo, null, false);
            }
        }
        if (result.outcome() != Outcome.PLACED && result.outcome() != Outcome.REPAIRED)
        {
            takeBack(undo, null, true);
        }
        return result;
    }

    private static Placed repaired(final Stargate under, final Block button)
    {
        return (button == null) ? refused(Outcome.NOT_FOUND) : new Placed(Outcome.REPAIRED, List.of(), under, button);
    }

    /**
     * Runs every undo step, last first, whatever one of them throws. A step's exception does not stop the steps
     * after it: the first failure is kept, the others are added to it as suppressed, and when it is not the one
     * already in flight it is thrown once every step has run (if {@code mayThrow}). An Error from a step is never
     * caught: it propagates once the remaining steps have run, so it is never swallowed for a later RuntimeException (a later Error replaces an earlier one).
     */
    static void takeBack(final List<Runnable> undo, final RuntimeException inFlight, final boolean mayThrow)
    {
        if (undo == null)
        {
            return;
        }
        final RuntimeException[] failure = {inFlight};
        runSteps(undo, undo.size() - 1, failure);
        if (mayThrow && failure[0] != inFlight)
        {
            throw failure[0];
        }
    }

    /**
     * Runs the steps from an index down to the first, in a loop. Only when a step throws an Error, which is not
     * caught, does the {@code finally} run the steps still to come, one level deeper for each such Error.
     */
    private static void runSteps(final List<Runnable> undo, final int from, final RuntimeException[] failure)
    {
        for (int i = from; i >= 0; i--)
        {
            boolean stepEnded = false;
            try
            {
                undo.get(i).run();
                stepEnded = true;
            }
            catch (final RuntimeException failed)
            {
                stepEnded = true;
                if (failure[0] == null)
                {
                    failure[0] = failed;
                }
                else if (failure[0] != failed)
                {
                    failure[0].addSuppressed(failed);
                }
            }
            finally
            {
                if (!stepEnded)
                {
                    runSteps(undo, i - 1, failure);
                }
            }
        }
    }

    /** Finds the gate the placed blocks made. */
    private static Placed find(final GatePreview preview, final Block button)
    {
        com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.Outcome found = null;
        Stargate gate = null;
        if (button != null && preview.shape() instanceof RingShape ringShape)
        {
            found = GatePreviews.ringDetector.find(button, preview.grid().facing(), ringShape, frameOf(preview),
                preview.dhdType(), preview.grid().facing());
            gate = found.gate();
        }
        else if (button != null)
        {
            gate = GatePreviews.detector.find(button, preview.grid().facing(), preview.shape());
        }
        if (gate == null && found != null && found.ambiguity() != null)
        {
            return new Placed(Outcome.NOT_FOUND, List.of(found.ambiguity()), null, null);
        }
        return (gate == null) ? refused(Outcome.NOT_FOUND) : new Placed(Outcome.PLACED, List.of(), gate, button);
    }

    /** The keys of the ring's own frame and chevron blocks, which a gate found from the DHD must have exactly. */
    private static java.util.Set<String> frameOf(final GatePreview preview)
    {
        final java.util.Set<String> keys = new java.util.TreeSet<>();
        for (final Cell cell : preview.cells())
        {
            if (!cell.dhd() && (cell.part() == Part.FRAME || cell.part() == Part.CHEVRON))
            {
                keys.add(cell.x() + "," + cell.y() + "," + cell.z());
            }
        }
        return keys;
    }

    /**
     * Why a version 3 ring cannot be placed, before one block is: any cell outside the world's height, and any
     * chunk its search would need (the ring's reach around every cell) that is not loaded.
     */
    private static Outcome ringUnreachable(final GatePreview preview, final List<Cell> all)
    {
        final World world = preview.world();
        final int reach = DhdRange.MAX + 8;
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (final Cell cell : all)
        {
            if (cell.y() < world.getMinHeight() || cell.y() >= world.getMaxHeight())
            {
                return Outcome.OUTSIDE_BORDER;
            }
            minX = Math.min(minX, cell.x());
            maxX = Math.max(maxX, cell.x());
            minZ = Math.min(minZ, cell.z());
            maxZ = Math.max(maxZ, cell.z());
        }
        for (int cx = (minX - reach) >> 4; cx <= (maxX + reach) >> 4; cx++)
        {
            for (int cz = (minZ - reach) >> 4; cz <= (maxZ + reach) >> 4; cz++)
            {
                if (!world.isChunkLoaded(cx, cz))
                {
                    return Outcome.NOT_LOADED;
                }
            }
        }
        return null;
    }

    /** Why some cell cannot be built in, or null if every one can. */
    private static Outcome unreachable(final World world, final List<Cell> all)
    {
        final WorldBorder border = world.getWorldBorder();
        for (final Cell cell : all)
        {
            if (!world.isChunkLoaded(cell.x() >> 4, cell.z() >> 4))
            {
                return Outcome.NOT_LOADED;
            }
            if (!border.isInside(new Location(world, cell.x(), cell.y(), cell.z())))
            {
                return Outcome.OUTSIDE_BORDER;
            }
        }
        return null;
    }

    /**
     * Places every block not already right, frame first and the button last so it has a block to hang
     * on. A dial sign is left to the builder to write.
     *
     * @return the button's block, or null for a shape without one
     */
    private static Block build(final GatePreview preview, final java.util.List<Runnable> undo)
    {
        Block button = null;
        for (final Cell cell : preview.cells())
        {
            final Block block = preview.world().getBlockAt(cell.x(), cell.y(), cell.z());
            if (cell.part() == Part.BUTTON)
            {
                button = block;
            }
            // A dial sign is left to the builder to write, except for a version 3 ring with a sign DHD: its type is
            // only found with the sign hung, so it is placed (blank) with the rest.
            final boolean placeSign = cell.part() == Part.DIAL_SIGN && undo != null;
            if ((cell.part() != Part.DIAL_SIGN || placeSign) && !alreadyRight(preview, cell, block))
            {
                final BlockData data = PreviewFrame.blockDataFor(preview, cell);
                if (data instanceof FaceAttachable attached)
                {
                    attached.setAttachedFace(FaceAttachable.AttachedFace.WALL);
                }
                if (undo != null)
                {
                    final BlockData before = block.getBlockData();
                    undo.add(() ->
                    {
                        // CoreProtect was told of the placement, so it is told of the removal and of what stands again.
                        CoreProtectLog.removed(CoreProtectLog.PLUGIN_USER, block);
                        block.setBlockData(before, false);
                        CoreProtectLog.placing(CoreProtectLog.PLUGIN_USER, block, before.getMaterial(), before);
                    });
                }
                CoreProtectLog.placing(CoreProtectLog.PLUGIN_USER, block, data.getMaterial(), data);
                block.setBlockData(data, false);
            }
        }
        return button;
    }

    /**
     * Whether a block can stay as it is: what detection takes there, and in the button's place a button
     * or lever hung on the wall facing the builder, as a placed button would be. A lever is a DHD as
     * much as a button is; the plugin swaps one for the other itself.
     */
    private static boolean alreadyRight(final GatePreview preview, final Cell cell, final Block block)
    {
        if (BuildGuide.of(cell, preview.palette(), block.getType()) != BuildGuide.State.PLACED)
        {
            return false;
        }
        final BlockData data = block.getBlockData();
        return (cell.part() != Part.BUTTON)
            || ((data instanceof FaceAttachable attached) && (attached.getAttachedFace() == FaceAttachable.AttachedFace.WALL)
                && (data instanceof Directional directional) && (directional.getFacing() == preview.grid().facing()));
    }

    /**
     * A gate owning a block the preview covers, or null. Any block a ring or another gate owns stays
     * in the way, so a preview over more than one is still refused.
     */
    private static Stargate gateUnder(final World world, final List<Cell> all)
    {
        for (final Cell cell : all)
        {
            if (GatePreviews.occupied.at(world, cell.x(), cell.y(), cell.z()))
            {
                final Stargate gate = GatePreviews.gateAt.at(world, cell.x(), cell.y(), cell.z());
                if (gate != null)
                {
                    return gate;
                }
            }
        }
        return null;
    }

    /**
     * Every block the gate needs that holds something else, and every one a gate or ring owns, apart
     * from the gate it stands over.
     */
    private static List<String> inTheWay(final GatePreview preview, final List<Cell> all, final Stargate under)
    {
        final World world = preview.world();
        final List<String> found = new ArrayList<>();
        int more = 0;
        for (final Cell cell : all)
        {
            final Material there = world.getBlockAt(cell.x(), cell.y(), cell.z()).getType();
            final boolean owned = ownedByAnother(world, cell, under);
            final boolean taken = owned || ((cell.part() == Part.PORTAL) ? BuildGuide.blocksOpening(there)
                : (BuildGuide.of(cell, preview.palette(), there) == BuildGuide.State.WRONG));
            if (!taken)
            {
                continue;
            }
            if (found.size() < NAMED)
            {
                found.add((owned ? "a gate or ring" : there.name().toLowerCase(Locale.ROOT)) + " at " + cell.x() + " "
                    + cell.y() + " " + cell.z());
            }
            else
            {
                more++;
            }
        }
        if (more > 0)
        {
            found.add(more + " more");
        }
        return found;
    }

    /** Whether a gate or ring other than the one the preview stands over owns this block. */
    private static boolean ownedByAnother(final World world, final Cell cell, final Stargate under)
    {
        return GatePreviews.occupied.at(world, cell.x(), cell.y(), cell.z())
            && ((under == null) || (GatePreviews.gateAt.at(world, cell.x(), cell.y(), cell.z()) != under));
    }

    private static Placed refused(final Outcome outcome)
    {
        return new Placed(outcome, List.of(), null, null);
    }

    /** The gate a block belongs to, or null. */
    static Stargate gateAt(final World world, final int x, final int y, final int z)
    {
        return StargateManager.getGateFromBlock(world.getBlockAt(x, y, z));
    }

    /** Whether a block belongs to a gate or a ring already standing. */
    static boolean occupied(final World world, final int x, final int y, final int z)
    {
        return (StargateManager.getGateFromBlock(world.getBlockAt(x, y, z)) != null)
            || (RingIndex.volumeAt(world.getName(), x, y, z) != null)
            || (RingIndex.perimeterAt(world.getName(), x, y, z) != null);
    }
}
