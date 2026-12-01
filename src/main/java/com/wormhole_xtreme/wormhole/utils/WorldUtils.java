package com.wormhole_xtreme.wormhole.utils;

import java.util.logging.Level;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import com.wormhole_xtreme.wormhole.WormholeXTreme;

/**
 * WormholeXTreme WorldUtils.
 * 
 * @author Ben Echols (Lologarithm)
 */
public class WorldUtils
{
    /** Static helpers only; never instantiated. */
    private WorldUtils()
    {
    }


    /**
     * Gets the degrees from block face.
     * 
     * @return the yaw facing that way, south being 0; anything but the four compass faces gives 0
     */
    public static Float getDegreesFromBlockFace(final BlockFace blockFace)
    {
        switch (blockFace)
        {
            case NORTH :
                return (float) 180;
            case EAST :
                return (float) 270;
            case SOUTH :
                return (float) 0;
            case WEST :
                return (float) 90;
            default :
                return (float) 0;
        }
    }

    // The ice-related predicates that used to live here have moved to MaterialUtils.

    /**
     * Gets the inverse direction.
     * 
     * @return the opposite face, or the face itself when it has no opposite here
     */
    public static BlockFace getInverseDirection(final BlockFace bf)
    {
        switch (bf)
        {
            case NORTH :
                return BlockFace.SOUTH;
            case SOUTH :
                return BlockFace.NORTH;
            case EAST :
                return BlockFace.WEST;
            case WEST :
                return BlockFace.EAST;
            case NORTH_EAST :
                return BlockFace.SOUTH_WEST;
            case SOUTH_WEST :
                return BlockFace.NORTH_EAST;
            case NORTH_WEST :
                return BlockFace.SOUTH_EAST;
            case SOUTH_EAST :
                return BlockFace.NORTH_WEST;
            case UP :
                return BlockFace.DOWN;
            case DOWN :
                return BlockFace.UP;
            default :
                return bf;
        }
    }

    /**
     * Gets the perpendicular right direction.
     * 
     * @return the face to the right of one looking along it; up and down map to east and west
     */
    public static BlockFace getPerpendicularRightDirection(final BlockFace bf)
    {
        switch (bf)
        {
            case NORTH, UP:
                return BlockFace.EAST;
            case SOUTH, DOWN:
                return BlockFace.WEST;
            case EAST :
                return BlockFace.SOUTH;
            case WEST :
                return BlockFace.NORTH;
            case NORTH_EAST :
                return BlockFace.SOUTH_EAST;
            case SOUTH_WEST :
                return BlockFace.NORTH_WEST;
            case NORTH_WEST :
                return BlockFace.NORTH_EAST;
            case SOUTH_EAST :
                return BlockFace.SOUTH_WEST;
            default :
                return bf;
        }
    }

    /**
     * Checks if is same block.
     * 
     * @return true if both are non-null and share coordinates; the world is not compared
     */
    public static boolean isSameBlock(final Block b1, final Block b2)
    {
        if ((b1 == null) || (b2 == null))
        {
            return false;
        }

        return (b1.getX() == b2.getX()) && (b1.getY() == b2.getY()) && (b1.getZ() == b2.getZ());
    }

    /**
     * Checks whether two locations sit in different blocks.
     *
     * <p>Movement events fire many times per block travelled — a walking player or a
     * rolling minecart generates them continuously — but gate detection only has anything
     * to say when the block changes. This is the first-line guard on those handlers.
     *
     * @param from
     *            the previous location
     * @param to
     *            the current location; either being null counts as a change
     * @return true if the block coordinates differ
     */
    public static boolean hasChangedBlock(final Location from, final Location to)
    {
        if (from == null || to == null)
        {
            return true;
        }
        return from.getBlockX() != to.getBlockX()
            || from.getBlockY() != to.getBlockY()
            || from.getBlockZ() != to.getBlockZ();
    }

    /**
     * Returns true if two blocks are within a 1-block radius (inclusive) of each other.
     */
    public static boolean isAdjacent(final Block b1, final Block b2)
    {
        if ((b1 == null) || (b2 == null))
        {
            return false;
        }
        final int dx = Math.abs(b1.getX() - b2.getX());
        final int dy = Math.abs(b1.getY() - b2.getY());
        final int dz = Math.abs(b1.getZ() - b2.getZ());
        return (dx <= 1) && (dy <= 1) && (dz <= 1);
    }

    /**
     * Force-loads the 3x3 chunk neighbourhood centred on the given location.
     * Called when a stargate connection is established so the destination terrain
     * is ready before any entity teleports through.
     *
     * @param loc the centre of the area to pre-load
     */
    public static void forceLoadDestinationChunks(final Location loc)
    {
        if (loc == null || loc.getWorld() == null)
        {
            return;
        }
        final World w = loc.getWorld();
        final int cx = loc.getBlockX() >> 4;
        final int cz = loc.getBlockZ() >> 4;
        for (int dx = -1; dx <= 1; dx++)
        {
            for (int dz = -1; dz <= 1; dz++)
            {
                loadChunkQuietly(w, cx + dx, cz + dz);
            }
        }
    }

    /**
     * Loads one chunk, and keeps going if it cannot.
     *
     * <p>Asked of a chunk the server already has too. A chunk that is resident only because something loaded it a
     * moment ago (a console build's search for the DHD, say) has no holder and is gone a tick later, so skipping it
     * leaves the wormhole with an unloaded neighbourhood; the load call is what keeps the chunk, and it costs
     * nothing on a chunk that is already there. A real server found out: a console-built ring gate dialled straight
     * after its build lost the chunks round its opening, and nothing standing in it could be swept through.
     *
     * <p>Its own method rather than a third level of nesting inside the loop above. Guarding
     * the log line -- which is worth doing, since the line was built on every pass whether or
     * not anybody was listening -- put an {@code if} inside an {@code if} inside two loops
     * inside a {@code try}, which is more shape than nine chunk loads deserve.
     *
     * <p>Each chunk keeps its own {@code try}, exactly as it had one inside the loop before:
     * one chunk that cannot be loaded must not stop the eight around it from being.
     *
     * @param w
     *            the world to load in
     * @param chunkX
     *            chunk x, which is block x shifted right four
     * @param chunkZ
     *            chunk z, which is block z shifted right four
     */
    private static void loadChunkQuietly(final World w, final int chunkX, final int chunkZ)
    {
        try
        {
            if (WormholeXTreme.getThisPlugin().isLoggable(Level.FINE))
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Pre-loading destination chunk (" + chunkX + "," + chunkZ + ") on: " + w.getName());
            }
            w.loadChunk(chunkX, chunkZ);
        }
        catch (final RuntimeException ignore) { /* pre-loading is an optimisation, not a requirement */ }
    }


    /**
     * Finds the nearest place a player can actually stand near {@code preferred}, searching
     * up before down.
     *
     * <p>A stored teleport target — a gate's arrival point, a beam destination, a place — is
     * only ever as good as the terrain was the moment it was recorded. Building up or digging
     * out around it afterward does not move the stored coordinates, so an exact teleport
     * there can land somebody buried in a block that has since risen to meet them, or
     * hanging in the air a lowered ground line no longer reaches. This walks outward from the
     * stored point until it finds somewhere that is actually standable, rather than trusting
     * the record.
     *
     * <p>Up is searched first, then down, both out to 3 blocks — matching
     * {@code max-ceiling-drop}-style reasoning elsewhere in this plugin: a small, bounded
     * search that only exists to correct terrain drift since the point was set, not to go
     * hunting for ground far from where an admin actually put it.
     *
     * @param preferred the stored location; returned as-is if it or its world is null
     * @return the nearest standable location to {@code preferred}, or {@code preferred}
     *         itself (cloned) if nothing nearby qualifies
     */
    public static Location findSafePlayerLocation(final Location preferred)
    {
        if (preferred == null || preferred.getWorld() == null)
        {
            return preferred;
        }
        final World w = preferred.getWorld();
        final int x = preferred.getBlockX();
        final int z = preferred.getBlockZ();
        final int baseY = preferred.getBlockY();

        // Prefer the exact stored location if it is safe, then search upward, then down.
        for (int dy = 0; dy <= 3; dy++)
        {
            if (isStandableAt(w, x, baseY + dy, z))
            {
                return new Location(w, x + 0.5, (double) baseY + dy, z + 0.5, preferred.getYaw(), preferred.getPitch());
            }
        }

        for (int dy = 1; dy <= 3; dy++)
        {
            final int y = baseY - dy;
            if (y < w.getMinHeight())
            {
                break;
            }
            if (isStandableAt(w, x, y, z))
            {
                return new Location(w, x + 0.5, y, z + 0.5, preferred.getYaw(), preferred.getPitch());
            }
        }

        // Fallback to the original preferred location
        return preferred.clone();
    }

    /**
     * Checks whether a player can stand at the given block: head and feet clear, solid
     * ground underneath.
     *
     * <p>The blocks are null-checked rather than wrapped in a catch. A world can return
     * null for an unloaded or out-of-range column, and "no block there" is an ordinary
     * answer meaning not standable — not an error worth swallowing.
     *
     * @param w
     *            the world
     * @param x
     *            block x
     * @param y
     *            block y of the player's feet
     * @param z
     *            block z
     * @return true if a player can stand there
     */
    // Never null on a server; the null checks are for test worlds that stub no blocks.
    @SuppressWarnings("java:S2589")
    public static boolean isStandableAt(final World w, final int x, final int y, final int z)
    {
        final Block feet = w.getBlockAt(x, y, z);
        final Block head = w.getBlockAt(x, y + 1, z);
        final Block below = w.getBlockAt(x, y - 1, z);
        if (feet == null || head == null || below == null)
        {
            return false;
        }
        return feet.isPassable() && head.isPassable() && !below.isPassable();
    }

    /**
     * Makes sure the chunk holding a block is resident.
     *
     * <p>The chunk coordinates come from the block's own, shifted, rather than from
     * {@code Block.getChunk()}. Asking a block for its chunk <em>loads</em> that chunk, which
     * made the guard below unreachable -- by the time {@code isChunkLoaded} was asked, the
     * answer was always yes, because asking the question had already done the loading. The
     * work still happened; it just happened outside the branch that was there to decide
     * whether it should.
     *
     * @param b
     *            a block in the chunk to load
     */
    public static void scheduleChunkLoad(final Block b)
    {
        final World w = b.getWorld();
        final int cX = b.getX() >> 4;
        final int cZ = b.getZ() >> 4;
        if ( !w.isChunkLoaded(cX, cZ))
        {
            if (WormholeXTreme.getThisPlugin().isLoggable(Level.FINE))
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Loading chunk: " + cX + "," + cZ + " on: " + w.getName());
            }
            w.loadChunk(cX, cZ);
        }
    }

    /**
     * Releases the chunk holding a block, if the server still has it.
     *
     * <p>Shifted coordinates rather than {@code Block.getChunk()} for the reason given on
     * {@link #scheduleChunkLoad}, and here the old version was actively counterproductive:
     * asking the block for its chunk loaded a chunk that had already been unloaded, purely so
     * this could ask the server to unload it again.
     *
     * @param b
     *            a block in the chunk to release
     */
    public static void scheduleChunkUnload(final Block b)
    {
        final World w = b.getWorld();
        final int cX = b.getX() >> 4;
        final int cZ = b.getZ() >> 4;
        if (w.isChunkLoaded(cX, cZ))
        {
            if (WormholeXTreme.getThisPlugin().isLoggable(Level.FINE))
            {
                WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Scheduling chunk unload: " + cX + "," + cZ + " on: " + w.getName());
            }
            w.unloadChunkRequest(cX, cZ);
        }
    }
}
