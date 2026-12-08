package com.wormhole_xtreme.wormhole.command.handlers;

import static com.wormhole_xtreme.wormhole.utils.ChatMatchers.plainContains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.logic.GateBlueprint;
import com.wormhole_xtreme.wormhole.model.MaterialGroupRegistry;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.model.preview.GatePreviews;
import com.wormhole_xtreme.wormhole.permissions.WXPermissions;
import com.wormhole_xtreme.wormhole.utils.ChatText;

/**
 * The console build ({@code gate build <shape> <name> <world> <x> <y> <z> <facing>}, which the facility scripts use) with a
 * ring and a DHD type (plan #46, piece 5b). With no ring loaded the line is the one 1.x took.
 */
class RingConsoleBuildTest
{
    private static final String[] RING = {
        "Name=Ring5", "Version=3", "GateShape=", "",
        "Layer#1=",
        "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", "",
        "Layer#2=",
        "[I][I][I][I][I]", "[I][I:W#1][I:W#1][I:W#1][I]", "[I][I:W#1][I:W#1][I:W#1][I]", "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I][I][I][I]", ""};

    private static final String[] STANDARD = {
        "Name=Standard", "Version=3", "GateShape=", "",
        "Layer#1=",
        "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][P][P][P][S]", "[S][S][S:EP][S][S]", "",
        "Layer#2=",
        "[I][I][I][I][I]", "[I][I:W#1][I:W#1][I:W#1][I]", "[I][I:W#1][I:W#1][I:W#1][I]", "[I][I:W#1][I:W#1][I:W#1][I]",
        "[I][I][I][I][I]", ""};

    private static final String[] PLAIN = {"Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"};

    private static final String[] SIGN = {"Name=Sign", "Version=3", "Type=DHD", "Layer#1=", "[S:D]", "[S:A]"};

    @TempDir
    File tempDir;

    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));
        V3ShapeRegistry.clear();
        MaterialGroupRegistry.load(null);
    }

    @AfterEach
    void tearDown() throws Exception
    {
        V3ShapeRegistry.clear();
        StargateShapeRegistry.getStargateShapes().remove("Standard");
        PluginTestSupport.remove();
    }

    private void loadRings() throws Exception
    {
        final File rings = new File(tempDir, "ring");
        final File dhds = new File(tempDir, "dhd");
        assertTrue(rings.mkdirs() && dhds.mkdirs());
        Files.write(new File(rings, "Ring5.shape").toPath(), List.of(RING));
        Files.write(new File(rings, "Standard.shape").toPath(), List.of(STANDARD));
        Files.write(new File(dhds, "Plain.shape").toPath(), List.of(PLAIN));
        Files.write(new File(dhds, "Sign.shape").toPath(), List.of(SIGN));
        V3ShapeRegistry.load(rings, dhds);
    }

    private static String refusal(final String... words)
    {
        final World world = mock(World.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class))
        {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            final String why = GateConsoleCommands.whyNotBuildable(mock(ConsoleCommandSender.class), words);
            return (why == null) ? null : ChatText.plain(why);
        }
    }

    private static String[] line(final String shape, final String... after)
    {
        final List<String> words = new ArrayList<>(List.of(shape, "Abydos", "world", "0", "64", "0", "south"));
        words.addAll(List.of(after));
        return words.toArray(new String[0]);
    }

    // ---- inert while no ring is loaded ---------------------------------------------------------

    @Test
    void withNoRingLoadedADhdOptionIsAnUnknownOptionAsItAlwaysWas() throws Exception
    {
        StargateShapeRegistry.getStargateShapes().put("Standard", new Stargate3DShape(
            Files.readAllLines(java.nio.file.Paths.get("src/test/resources/shapes/legacy/Standard.shape")).toArray(new String[0])));
        final String why = refusal(line("Standard", "dhd=Sign"));

        assertEquals("Unknown option dhd=Sign; only net= and idc= follow the facing.", why);
    }

    @Test
    void withNoRingLoadedANameThatIsNoShapeIsNoShape()
    {
        assertEquals("No shape called Ring5.", refusal(line("Ring5")));
    }

    // ---- the line, with rings ------------------------------------------------------------------

    @Test
    void aRingWithAPlainDhdIsAcceptedWithOrWithoutTheOptions() throws Exception
    {
        loadRings();

        assertNull(refusal(line("Ring5")));
        assertNull(refusal(line("Ring5", "dhd=Plain", "dhd-distance=3", "net=Lab", "idc=1234")));
    }

    @Test
    void aSignDhdIsRefusedForTheConsoleAsAVersion2SignShapeIs() throws Exception
    {
        loadRings();

        final String expected = "Ring5 dials by sign, and a sign cannot be placed for it here. Build a shape with a DHD button.";
        assertEquals(expected, refusal(line("Ring5", "dhd=Sign")));
        assertEquals("StandardSignDial dials by sign, and a sign cannot be placed for it here. Build a shape with a DHD button.",
            refusal(line("StandardSignDial")));
    }

    @Test
    void aBadDistanceAnUnknownDhdTypeAndAnUnknownShapeAreEachRefusedBeforeAnythingIsPlaced() throws Exception
    {
        loadRings();

        assertEquals("dhd-distance is a whole number of blocks, at least 1; not 0.", refusal(line("Ring5", "dhd-distance=0")));
        assertEquals("dhd-distance is a whole number of blocks, at least 1; not x.", refusal(line("Ring5", "dhd-distance=x")));
        assertEquals("Cannot build that: no DHD type called Nope is loaded.", refusal(line("Ring5", "dhd=Nope")));
        assertEquals("No shape called Nothing.", refusal(line("Nothing")));
    }

    @Test
    void anOptionOtherThanTheKnownOnesIsStillRefusedWithRingsLoaded() throws Exception
    {
        loadRings();

        assertEquals("Unknown option colour=red; only net= and idc= follow the facing.", refusal(line("Ring5", "colour=red")));
    }

    // ---- building ------------------------------------------------------------------------------

    @Test
    void theRingStandsBehindTheDhdHungWhereTheLineSaysAndThePlacingIsHandedThatStand() throws Exception
    {
        loadRings();
        final ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        final World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            previews.when(() -> GatePreviews.placeRingAt(any(), any(), any(), any(), any()))
                .thenReturn(new GatePreviews.Placed(GatePreviews.Outcome.IN_THE_WAY, List.of("stone at 1 2 3"), null, null));

            GateConsoleCommands.build(console, line("Ring5", "dhd=Plain", "dhd-distance=6"));

            final ArgumentCaptor<GateBlueprint.RingStand> stand = ArgumentCaptor.forClass(GateBlueprint.RingStand.class);
            previews.verify(() -> GatePreviews.placeRingAt(any(), any(), any(), any(), stand.capture()));
            assertEquals(GateBlueprint.ringStandAt(V3ShapeRegistry.getRings().get("Ring5"),
                V3ShapeRegistry.getDhds().get("Plain"), 0, 64, 0, BlockFace.SOUTH, 6).orElseThrow(), stand.getValue());
            assertEquals(BlockFace.SOUTH, stand.getValue().dhd().facing(), "the button faces the way the line says");
        }
        verify(console).sendMessage(plainContains("in the way: stone at 1 2 3"));
    }

    @Test
    void aGateTheDhdWouldBeLostInIsRefusedBeforeAnythingIsPlaced() throws Exception
    {
        loadRings();
        final ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        final World world = mock(World.class);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);

            // Past the DHD type's reach, so no stand is possible.
            GateConsoleCommands.build(console, line("Ring5", "dhd-distance=99"));

            previews.verify(() -> GatePreviews.placeRingAt(any(), any(), any(), any(), any()), never());
        }
        verify(console).sendMessage(plainContains("Ring5 cannot be previewed with a Plain DHD here"));
    }

    @Test
    void aPlayerWhoseDhdTypeIsWithheldIsRefusedBeforeAnythingIsPlaced() throws Exception
    {
        loadRings();
        final Player player = mock(Player.class);
        final World world = mock(World.class);
        when(player.isPermissionSet("wormhole.build-dhd.plain")).thenReturn(true);
        when(player.hasPermission(anyString())).thenReturn(false);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<WXPermissions> perms = mockStatic(WXPermissions.class);
             MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            perms.when(() -> WXPermissions.checkWXPermissions(player, WXPermissions.PermissionType.CONFIG)).thenReturn(true);
            perms.when(() -> WXPermissions.checkWXPermissions(any(Player.class), anyString(), any())).thenReturn(true);

            GateConsoleCommands.build(player, line("Ring5"));

            previews.verify(() -> GatePreviews.placeRingAt(any(), any(), any(), any(), any()), never());
        }
        verify(player).sendMessage(ChatText.error("You lack the permissions to do this."));
    }

    /**
     * Nobody stands near a console build, so the chunks a ring is searched for in are loaded for it: placing refuses unless every
     * chunk within the DHD's reach (plus eight blocks) of the ring is loaded, which a real server's travel journeys hit as
     * "part of it is in a chunk that is not loaded".
     */
    @Test
    void theChunksRoundARingAreLoadedBeforeItIsPlacedAsWellAsTheOnesItStandsIn() throws Exception
    {
        loadRings();
        final ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        final World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<GatePreviews> previews = mockStatic(GatePreviews.class))
        {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            previews.when(() -> GatePreviews.placeRingAt(any(), any(), any(), any(), any()))
                .thenReturn(new GatePreviews.Placed(GatePreviews.Outcome.NOT_LOADED, List.of(), null, null));

            GateConsoleCommands.build(console, line("Ring5"));
        }
        // The ring and its DHD stand within five blocks of 0 0; the search reaches 24 further, which is chunks -2 to 1 each way.
        verify(world).getChunkAt(0, 0);
        verify(world).getChunkAt(-2, -2);
        verify(world).getChunkAt(1, 1);
        verify(world, never()).getChunkAt(-3, 0);
        verify(world, never()).getChunkAt(2, 0);
        verify(world, never()).getChunkAt(0, 2);
    }
}
