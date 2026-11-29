package com.wormhole_xtreme.wormhole.model;

import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.FaceAttachable;

/**
 * The record on a gate saying "this DHD, of this type, at these blocks, belongs to me" (plan #46,
 * "Three terms"). It is what the gate's dial lever, dial sign and iris lever fields already are,
 * given a type.
 *
 * <p>In 2.0 a gate has one, the primary; the model is a list on the gate so several DHDs (piece 7)
 * need no change here. Not stored: it is built from the stored blocks, so the save format does not move.
 *
 * @param type
 *            a name from {@link DhdTypes}, or an admin's own type
 * @param holder
 *            the block the button hangs on, or null if it cannot be worked out
 * @param button
 *            the button or lever that is clicked
 * @param sign
 *            the block the dial sign hangs on, or null for a type without one
 * @param irisLever
 *            the iris lever, or null
 */
public record DhdBinding(String type, Block holder, Block button, Block sign, Block irisLever)
{
    /**
     * The block a button or lever is attached to.
     *
     * @param button
     *            the clicked block
     * @return the block behind it, or null if its state cannot be read
     */
    public static Block holderOf(final Block button)
    {
        try
        {
            // Reading block data loads the chunk, and a gate is indexed at startup before its chunk
            // is wanted; an unloaded chunk gets no holder (the button itself is indexed from saved data).
            final org.bukkit.World world = button.getWorld();
            if (world != null && !world.isChunkLoaded(button.getX() >> 4, button.getZ() >> 4))
            {
                return null;
            }
            // Only what a DHD's button can be: another directional block (a chest, a furnace) that has
            // since taken its place would give a holder that is nothing of ours.
            final org.bukkit.Material type = button.getType();
            if (type == null || !(com.wormhole_xtreme.wormhole.utils.MaterialUtils.isButton(type) || type == org.bukkit.Material.LEVER))
            {
                return null;
            }
            final BlockData data = button.getBlockData();
            if (data instanceof FaceAttachable attachable
                && attachable.getAttachedFace() != FaceAttachable.AttachedFace.WALL)
            {
                return button.getRelative(attachable.getAttachedFace() == FaceAttachable.AttachedFace.FLOOR
                    ? BlockFace.DOWN : BlockFace.UP);
            }
            if (data instanceof Directional directional)
            {
                return button.getRelative(directional.getFacing().getOppositeFace());
            }
        }
        catch (final RuntimeException e)
        {
            // Unreadable in a half-loaded world: no holder is better than a wrong one.
        }
        return null;
    }
}
