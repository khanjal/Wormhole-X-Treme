package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Switch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;

/**
 * Fittings that hang on the DHD of a version 3 gate (its iris lever) face the way the DHD does, not the way the
 * ring does: the two differ whenever the DHD stands to the side of the ring. The real {@code setupIrisLever} is
 * run, as {@code IrisLeverPlacementTest} runs it for a version 2 gate, whose facing is unchanged.
 */
class V3FittingsFacingTest
{
    private World world;

    @BeforeEach
    void installPlugin() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));
        world = mock(World.class);
    }

    private Block blockAt(final int x, final int y, final int z)
    {
        final Block b = mock(Block.class);
        when(b.getX()).thenReturn(x);
        when(b.getY()).thenReturn(y);
        when(b.getZ()).thenReturn(z);
        when(b.getLocation()).thenReturn(new Location(world, x, y, z));
        when(b.getWorld()).thenReturn(world);
        return b;
    }

    /** A gate whose ring faces EAST and whose DHD button faces SOUTH, with the walk from the button stubbed. */
    private Stargate sidewaysGate(final Block irisBlock, final boolean v3)
    {
        final Stargate gate = new Stargate();
        gate.setGateName("sideways");
        gate.setGateFacing(BlockFace.EAST);
        gate.setGateShape(new StargateShape());
        if (v3)
        {
            gate.setDhdFacing(BlockFace.SOUTH);
        }
        final Block button = blockAt(10, 65, 20);
        final Directional buttonData = mock(Directional.class);
        when(buttonData.getFacing()).thenReturn(BlockFace.SOUTH);
        when(button.getBlockData()).thenReturn(buttonData);
        final Block backing = blockAt(10, 65, 19);
        final Block dhdBase = blockAt(10, 64, 19);
        when(button.getRelative(BlockFace.NORTH)).thenReturn(backing);
        when(backing.getRelative(BlockFace.DOWN)).thenReturn(dhdBase);
        when(dhdBase.getRelative(BlockFace.SOUTH)).thenReturn(irisBlock);   // the DHD's facing
        gate.setGateDialLeverBlock(button);
        return gate;
    }

    @Test
    void theIrisLeverOfAVersionThreeGateIsOnTheDhdsFaceNotTheRings()
    {
        final Block irisBlock = blockAt(10, 64, 20);
        final Stargate gate = sidewaysGate(irisBlock, true);

        GateFittings.setupIrisLever(gate, false);

        assertSame(irisBlock, gate.getGateIrisLeverBlock(), "forward along the DHD's facing (south), not the ring's (east)");
    }

    @Test
    void theIrisLeverIsHungFacingTheWayTheDhdFaces()
    {
        final Block irisBlock = blockAt(10, 64, 20);
        final Switch lever = mock(Switch.class);
        when(irisBlock.getBlockData()).thenReturn(lever);
        final Stargate gate = sidewaysGate(irisBlock, true);

        GateFittings.setupIrisLever(gate, true);

        verify(lever).setFacing(BlockFace.SOUTH);
    }

    @Test
    void aGateWithNoDhdFacingKeepsTheRingsFacingForItsFittings()
    {
        final Stargate gate = sidewaysGate(blockAt(10, 64, 20), false);
        assertEquals(BlockFace.EAST, gate.getDhdBorneFacing(), "a version 2 gate is as it always was");
        gate.setDhdFacing(BlockFace.SOUTH);
        assertEquals(BlockFace.SOUTH, gate.getDhdBorneFacing());
    }
}
