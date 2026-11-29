package com.wormhole_xtreme.wormhole.model;

/**
 * What a shape file describes (plan #46, "Compatibility of shape files").
 *
 * <p>Only a {@code Version=3} file can be a {@link #RING} or a {@link #DHD}; every file written
 * before it, whatever it says, is {@link #LEGACY} and goes down the path it always has.
 */
public enum ShapeKind
{
    /** A {@code Version=2} (or older) file: the ring and its DHD in one template. */
    LEGACY,
    /** A {@code Version=3} ring: the shape without a DHD pillar. */
    RING,
    /** A {@code Version=3} DHD type: the cells of a DHD and nothing else. */
    DHD
}
