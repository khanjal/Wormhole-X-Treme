package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;

/**
 * The DHD binding on a gate (plan #46, piece 2): built from the stored blocks, typed, saved as an
 * optional YAML key, and indexed apart from the frame. Nothing stored moves.
 */
class DhdBindingTest
{
    @TempDir
    File tempDir;

    private Server server;
    private World world;

    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));
        world = mock(World.class);
        when(world.getName()).thenReturn("gw");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> block(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        server = mock(Server.class);
        when(server.getWorld(anyString())).thenReturn(world);
        clearGates();
    }

    @AfterEach
    void tearDown() throws Exception
    {
        clearGates();
        PluginTestSupport.remove();
        PluginTestSupport.forgetAllGates();
    }

    private static void clearGates()
    {
        for (final Stargate s : new ArrayList<>(StargateManager.getAllGates()))
        {
            if (s != null)
            {
                StargateManager.removeStargate(s);
            }
        }
    }

    private Block block(final int x, final int y, final int z)
    {
        final Block b = mock(Block.class);
        when(b.getX()).thenReturn(x);
        when(b.getY()).thenReturn(y);
        when(b.getZ()).thenReturn(z);
        when(b.getLocation()).thenReturn(new Location(world, x, y, z));
        when(b.getWorld()).thenReturn(world);
        return b;
    }

    private Stargate gate(final String name, final int x)
    {
        final Stargate s = new Stargate();
        s.setGateName(name);
        s.setGateDialLeverBlock(block(x, 64, 20));
        s.setGatePlayerTeleportLocation(new Location(world, 65.0, 65.0, 65.0));
        s.setGateFacing(BlockFace.NORTH);
        return s;
    }

    private File gatesDir()
    {
        return new File(tempDir, "gates");
    }

    @Test
    void aGateWithNoSignIsPlainAndOneWithASignIsSign()
    {
        final Stargate plain = gate("plain", 10);
        assertEquals(DhdTypes.PLAIN, plain.getDhdType());
        assertEquals(1, plain.getDhds().size());
        assertEquals(DhdTypes.PLAIN, plain.getDhds().get(0).type());
        assertSame(plain.getGateDialLeverBlock(), plain.getDhds().get(0).button());
        assertNull(plain.getDhds().get(0).sign());

        final Stargate sign = gate("sign", 30);
        sign.setGateSignPowered(true);
        sign.setGateDialSignBlock(block(31, 64, 20));
        sign.setGateIrisLeverBlock(block(30, 63, 20));
        assertEquals(DhdTypes.SIGN, sign.getDhdType());
        final DhdBinding binding = sign.getDhds().get(0);
        assertEquals(31, binding.sign().getX());
        assertEquals(63, binding.irisLever().getY());
    }

    @Test
    void aStoredTypeWinsAndClearingItGoesBackToInferring()
    {
        final Stargate s = gate("custom", 10);
        s.setDhdType("Fancy");
        assertEquals("Fancy", s.getDhdType());
        assertEquals("Fancy", s.getDhds().get(0).type());
        s.setDhdType(null);
        assertEquals(DhdTypes.PLAIN, s.getDhdType());
    }

    @Test
    void aGateWithNoDhdIsAllowedAndHasNoBindings()
    {
        final Stargate s = new Stargate();
        s.setGateName("bare");
        assertTrue(s.getDhds().isEmpty());
        assertTrue(s.getDhdBlocks().isEmpty());
    }

    @Test
    void theDhdBlocksAreHeldApartFromTheFrame()
    {
        final Stargate s = gate("apart", 10);
        s.setGateDialSignBlock(block(11, 64, 20));
        s.setGateIrisLeverBlock(block(10, 63, 20));
        final Location frame = new Location(world, 10, 70, 20);
        s.getGateStructureBlocks().add(frame);

        assertEquals(3, s.getDhdBlocks().size(), "button, sign and iris lever; no holder with no readable block data");
        assertFalse(s.getDhdBlocks().contains(frame), "a frame block is not a DHD block");
        assertEquals(List.of(frame), s.getGateStructureBlocks(), "asking for the DHD blocks leaves the frame list alone");
    }

    @Test
    void registeringAGateIndexesItsDhdBlocksAndRemovingItReleasesThem()
    {
        final Stargate s = gate("indexed", 10);
        s.setGateDialSignBlock(block(11, 64, 20));
        StargateManager.registerStargate(s);

        assertSame(s, StargateManager.getGateFromBlock(block(10, 64, 20)));
        assertSame(s, StargateManager.getGateFromBlock(block(11, 64, 20)));

        StargateManager.removeStargate(s);
        assertNull(StargateManager.getGateFromBlock(block(10, 64, 20)));
        assertNull(StargateManager.getGateFromBlock(block(11, 64, 20)));
    }

    @Test
    void theTypeIsSavedAsAnOptionalKeyAndGateDataIsUnchanged() throws Exception
    {
        final Stargate s = gate("typed", 10);
        final byte[] before = GateSerializer.stargateToBinary(s);
        s.setDhdType("Fancy");
        assertArrayEquals(before, GateSerializer.stargateToBinary(s), "GateData does not carry the type, so a 1.14 build reads the gate");

        StargateYamlManager.saveStargate(s, gatesDir());
        final String yaml = Files.readString(new File(gatesDir(), "typed.yml").toPath(), StandardCharsets.UTF_8);
        assertTrue(yaml.contains("DhdType: Fancy"), yaml);

        StargateYamlManager.loadStargates(server, gatesDir());
        assertEquals("Fancy", StargateManager.getStargate("typed").getDhdType());
    }

    @Test
    void aFileWithoutTheKeyLoadsAndIsInferred() throws Exception
    {
        final Stargate s = gate("old", 10);
        s.setDhdType("Fancy");
        StargateYamlManager.saveStargate(s, gatesDir());
        final File file = new File(gatesDir(), "old.yml");
        final String written = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        assertTrue(written.contains("DhdType: Fancy"), "the key is there to strip");
        final String stripped = written.replaceAll("(?m)^DhdType:.*\\R", "");
        assertFalse(stripped.contains("DhdType"));
        Files.writeString(file.toPath(), stripped, StandardCharsets.UTF_8);

        StargateYamlManager.loadStargates(server, gatesDir());

        final Stargate loaded = StargateManager.getStargate("old");
        assertNotNull(loaded, "a 1.14 file with no DhdType loads");
        assertEquals(DhdTypes.PLAIN, loaded.getDhdType(), "and is inferred, not left as Fancy");
        assertEquals(1, loaded.getDhds().size());
    }

    @Test
    void anEmptyOrOddKeyIsIgnored()
    {
        final Stargate s = gate("odd", 10);
        StargateYamlManager.applyDhdType(s, "  ");
        StargateYamlManager.applyDhdType(s, 7);
        StargateYamlManager.applyDhdType(s, null);
        assertEquals(DhdTypes.PLAIN, s.getDhdType());
        StargateYamlManager.applyDhdType(s, " Sign ");
        assertEquals("Sign", s.getDhdType());
    }

    // ---- first review -----------------------------------------------------------------------

    /** A button whose block data says it hangs on {@code holder}, until {@link #pop} is called. */
    private Block buttonOn(final int x, final Block holder, final java.util.concurrent.atomic.AtomicBoolean present)
    {
        final Block b = block(x, 64, 20);
        final org.bukkit.block.data.Directional data = mock(org.bukkit.block.data.Directional.class);
        when(data.getFacing()).thenReturn(BlockFace.NORTH);
        when(b.getBlockData()).thenAnswer(call -> present.get() ? data : null);
        when(b.getType()).thenReturn(Material.STONE_BUTTON);
        when(b.getRelative(BlockFace.SOUTH)).thenReturn(holder);
        return b;
    }

    @Test
    void aGateRemovedAfterItsButtonWentIsStillFullyUnindexed()
    {
        final Block holder = block(10, 64, 21);
        final java.util.concurrent.atomic.AtomicBoolean present = new java.util.concurrent.atomic.AtomicBoolean(true);
        final Stargate s = new Stargate();
        s.setGateName("popped");
        s.setGateDialLeverBlock(buttonOn(10, holder, present));
        s.setGatePlayerTeleportLocation(new Location(world, 65.0, 65.0, 65.0));
        StargateManager.registerStargate(s);
        assertSame(s, StargateManager.getGateFromBlock(holder), "the holder is indexed while the button is there");

        present.set(false);   // popped, WorldEdit, anything: the block data can no longer be read
        StargateManager.removeStargate(s);

        assertNull(StargateManager.getGateFromBlock(holder), "what was indexed is what is released, not what is derived now");
    }

    @Test
    void removingAGateNeverReleasesABlockAnotherGateHolds()
    {
        final Block holder = block(10, 64, 21);
        final java.util.concurrent.atomic.AtomicBoolean present = new java.util.concurrent.atomic.AtomicBoolean(true);
        final Stargate a = new Stargate();
        a.setGateName("a");
        a.setGateDialLeverBlock(buttonOn(10, holder, present));
        a.setGatePlayerTeleportLocation(new Location(world, 65.0, 65.0, 65.0));
        StargateManager.registerStargate(a);
        final Stargate b = gate("b", 40);
        b.setGateIrisLeverBlock(holder);
        StargateManager.registerStargate(b);   // now the block is b's

        StargateManager.removeStargate(a);

        assertSame(b, StargateManager.getGateFromBlock(holder));
    }

    @Test
    void indexingAGateReadsNoBlockDataOfAnUnloadedChunk()
    {
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        final Block button = block(10, 64, 20);
        final Stargate s = new Stargate();
        s.setGateName("cold");
        s.setGateDialLeverBlock(button);
        s.setGatePlayerTeleportLocation(new Location(world, 65.0, 65.0, 65.0));

        StargateManager.registerStargate(s);

        verify(button, never()).getBlockData();
        assertSame(s, StargateManager.getGateFromBlock(button), "the button is still indexed, from saved data");
    }

    @Test
    void anInferredTypeIsNotFrozenIntoTheFile() throws Exception
    {
        final Stargate s = gate("later", 10);
        StargateYamlManager.saveStargate(s, gatesDir());
        final String yaml = Files.readString(new File(gatesDir(), "later.yml").toPath(), StandardCharsets.UTF_8);
        assertFalse(yaml.contains("DhdType"), "nothing set it, so nothing is written: " + yaml);

        StargateYamlManager.loadStargates(server, gatesDir());
        final Stargate loaded = StargateManager.getStargate("later");
        assertEquals(DhdTypes.PLAIN, loaded.getDhdType());
        loaded.setGateSignPowered(true);   // a sign hung later, as regen does
        assertEquals(DhdTypes.SIGN, loaded.getDhdType(), "still inferred, so it follows the sign");
    }

    @Test
    void aBlockThatIsNoButtonAnyMoreGivesNoHolder()
    {
        final Block holder = block(10, 64, 21);
        final java.util.concurrent.atomic.AtomicBoolean present = new java.util.concurrent.atomic.AtomicBoolean(true);
        final Block chest = buttonOn(10, holder, present);
        when(chest.getType()).thenReturn(Material.CHEST);   // another directional block took the button's place
        final Stargate s = new Stargate();
        s.setGateName("chest");
        s.setGateDialLeverBlock(chest);
        s.setGatePlayerTeleportLocation(new Location(world, 65.0, 65.0, 65.0));

        StargateManager.registerStargate(s);

        assertNull(StargateManager.getGateFromBlock(holder), "the chest's back neighbour is not indexed as a holder");
        assertNull(s.getDhds().get(0).holder());
    }

    @Test
    void aButtonOnAnotherGatesFrameDoesNotStealItsIndexInEitherOrder()
    {
        final Block shared = block(10, 64, 21);
        final java.util.concurrent.atomic.AtomicBoolean present = new java.util.concurrent.atomic.AtomicBoolean(true);

        // The neighbour is registered first and A's button then hangs on its frame block.
        final Stargate b = gate("b", 40);
        b.getGateStructureBlocks().add(shared.getLocation());
        StargateManager.registerStargate(b);
        final Stargate a = new Stargate();
        a.setGateName("a");
        a.setGateDialLeverBlock(buttonOn(10, shared, present));
        a.setGatePlayerTeleportLocation(new Location(world, 65.0, 65.0, 65.0));
        StargateManager.registerStargate(a);
        assertSame(b, StargateManager.getGateFromBlock(shared), "registering A does not take B's block");
        StargateManager.removeStargate(a);
        assertSame(b, StargateManager.getGateFromBlock(shared), "and removing A leaves it B's");
        StargateManager.removeStargate(b);
        assertNull(StargateManager.getGateFromBlock(shared));

        // A is registered first, then the neighbour's frame is registered over the same block.
        final Stargate a2 = new Stargate();
        a2.setGateName("a2");
        a2.setGateDialLeverBlock(buttonOn(10, shared, present));
        a2.setGatePlayerTeleportLocation(new Location(world, 65.0, 65.0, 65.0));
        StargateManager.registerStargate(a2);
        final Stargate b2 = gate("b2", 40);
        b2.getGateStructureBlocks().add(shared.getLocation());
        StargateManager.registerStargate(b2);
        StargateManager.removeStargate(a2);
        assertSame(b2, StargateManager.getGateFromBlock(shared), "removing A never unindexes what is B's now");
    }
}
