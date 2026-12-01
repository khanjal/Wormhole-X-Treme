package com.wormhole_xtreme.wormhole.command.handlers;

import static com.wormhole_xtreme.wormhole.utils.ChatMatchers.errorBody;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;

import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.command.Refresh;
import com.wormhole_xtreme.wormhole.logic.GateRederivation;
import com.wormhole_xtreme.wormhole.logic.GateRefresh;
import com.wormhole_xtreme.wormhole.model.Stargate3DShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.events.StargateShutdownEvent;
import com.wormhole_xtreme.wormhole.model.StargateDBManager;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.model.StargateShape;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.utils.ChatText;

/**
 * Running {@code /wormhole regenerate}, as opposed to the {@code exitMoved} helper that
 * {@link RegenerateCommandTest} already covers.
 *
 * <p>The command has two quite different jobs behind one name. On one gate it redoes
 * everything -- levers, redstone, sign, arrival point, light order. On {@code -all} it does
 * only the arrival point and light order, because silently rewriting every gate's levers and signs on the
 * whole server is not what an admin asked for.
 *
 * <p>Neither was covered.
 */
class RegenerateExecuteTest
{
    private CommandSender sender;

    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));

        // Not a player, so the admin node is not asked for.
        sender = mock(CommandSender.class);
        clearGates();
    }

    @AfterEach
    void tearDown() throws Exception
    {
        clearGates();
        PluginTestSupport.remove();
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

    /** A registered gate that answers everything regenerate asks of it. */
    private static Stargate registeredGate(final String name)
    {
        final Stargate gate = mock(Stargate.class);
        when(gate.getGateName()).thenReturn(name);
        StargateManager.registerStargate(gate);
        return gate;
    }

    private boolean run(final String... args)
    {
        return new RegenerateCommand().execute(sender, args);
    }

    /** With no gate named there is nothing to do, and false prints the usage line. */
    @Test
    void namingNoGateIsAUsageError()
    {
        assertFalse(run("regenerate"));

        verify(sender).sendMessage(said("No gate name specified"));
    }

    /** A gate nobody built is named back. */
    @Test
    void anUnknownGateIsNamedBack()
    {
        assertTrue(run("regenerate", "nowhere"));

        verify(sender).sendMessage(said("nowhere"));
    }

    /** One named gate gets the full refresh: lever, sign, and its arrival point. */
    @Test
    void oneGateGetsTheFullRefresh()
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.recomputeGatePlayerTeleportLocation()).thenReturn(true);

        assertTrue(run("regenerate", "alpha"));

        verify(gate).toggleDialLeverState(true);
        verify(gate).setupGateSign(true);
        verify(gate).matchDialSignMaterial();
        verify(sender).sendMessage(said("Arrival point recomputed for alpha"));
        verify(sender).sendMessage(said("Regenerated alpha."));
    }

    /** A gate whose exit cannot be worked out is not told it was. */
    @Test
    void aGateWhoseExitCannotBeComputedSaysSoByStayingQuiet()
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.recomputeGatePlayerTeleportLocation()).thenReturn(false);

        assertTrue(run("regenerate", "alpha"));

        verify(sender, never()).sendMessage(said("Arrival point recomputed"));
        verify(sender).sendMessage(said("Regenerated alpha."));
    }

    /** The iris lever is only redone on a gate that has a code to protect. */
    @Test
    void theIrisLeverIsOnlyRedoneWhenThereIsACode()
    {
        final Stargate withCode = registeredGate("coded");
        when(withCode.getGateIrisDeactivationCode()).thenReturn("secret");
        final Stargate withoutCode = registeredGate("plain");
        when(withoutCode.getGateIrisDeactivationCode()).thenReturn("");

        assertTrue(run("regenerate", "coded"));
        assertTrue(run("regenerate", "plain"));

        verify(withCode).setupIrisLever(true);
        verify(withoutCode, never()).setupIrisLever(anyBoolean());
    }

    /**
     * {@code -all} recomputes arrival points and the light order, and nothing else.
     *
     * <p>This is the difference between the two jobs. Rewriting every gate's levers, redstone
     * and sign unattended is not what was asked for, and the command says so in its own
     * comment -- so it is worth a test rather than a comment alone.
     */
    @Test
    void allTouchesOnlyTheArrivalPoints()
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.recomputeGatePlayerTeleportLocation()).thenReturn(true);

        try (MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
        {
            assertTrue(run("regenerate", "-all"));
        }

        verify(gate).recomputeGatePlayerTeleportLocation();
        verify(gate, never()).toggleDialLeverState(anyBoolean());
        verify(gate, never()).setupGateSign(anyBoolean());
        verify(gate, never()).setupRedstone(anyBoolean());
    }

    /** Only a gate whose exit actually moved is written back to disk. */
    @Test
    void onlyAMovedExitIsSaved()
    {
        final World world = mock(World.class);
        final Stargate moved = registeredGate("moved");
        when(moved.recomputeGatePlayerTeleportLocation()).thenReturn(true);
        when(moved.getGatePlayerTeleportLocation())
            .thenReturn(new Location(world, 1, 64, 1), new Location(world, 9, 64, 9));

        final Stargate settled = registeredGate("settled");
        when(settled.recomputeGatePlayerTeleportLocation()).thenReturn(true);
        when(settled.getGatePlayerTeleportLocation())
            .thenReturn(new Location(world, 5, 64, 5));

        try (MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
        {
            assertTrue(run("regenerate", "-all"));

            db.verify(() -> StargateDBManager.saveStargate(moved));
            db.verify(() -> StargateDBManager.saveStargate(settled), never());
        }
    }

    /** A gate that cannot be computed is counted and reported separately. */
    @Test
    void gatesThatCannotBeComputedAreReported()
    {
        final Stargate broken = registeredGate("broken");
        when(broken.recomputeGatePlayerTeleportLocation()).thenReturn(false);

        try (MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
        {
            assertTrue(run("regenerate", "-all"));
        }

        verify(sender).sendMessage(said("had no arrival point to work out"));
        verify(sender).sendMessage(said(": broken."));
    }

    /**
     * {@code -all} relights a gate whose shape was renumbered, and saves it, even when its
     * arrival point cannot be computed.
     */
    @Test
    void allRelightsAndSavesEveryGateWhoseOrderChanged()
    {
        final Stargate relit = registeredGate("relit");
        when(relit.recomputeGatePlayerTeleportLocation()).thenReturn(false);
        final Stargate busy = registeredGate("busy");

        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class);
             MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
        {
            rederive.when(() -> GateRederivation.rebuildLightOrder(relit)).thenReturn(GateRederivation.LightResult.REBUILT);
            rederive.when(() -> GateRederivation.rebuildLightOrder(busy)).thenReturn(GateRederivation.LightResult.BUSY);

            assertTrue(run("regenerate", "-all"));

            db.verify(() -> StargateDBManager.saveStargate(relit));
            db.verify(() -> StargateDBManager.saveStargate(busy), never());
        }

        verify(sender).sendMessage(said("1 gate now lights its chevrons"));
        verify(sender).sendMessage(said("1 gate kept its old light order"));
        verify(sender).sendMessage(said("dialling or open; run it again once they are shut: busy."));
    }

    /**
     * Every way re-deriving a gate's shape can decline names something the admin can act on.
     *
     * <p>The reporting is what is being pinned here, not the derivation --
     * {@code GateRederivationTest} runs that against real shapes in a real world of blocks.
     * What matters at this end is that an admin who ran the command is never left guessing:
     * a silent decline looks exactly like a command that worked, which is the shape of the
     * original #42 bug and not a thing to reintroduce one level up.
     */
    @Test
    void aGateWhoseShapeCannotBeReReadSaysWhichWayItFailed()
    {
        assertDeclineMentions(GateRederivation.Result.NO_ANCHOR, "records no dial button");
        assertDeclineMentions(GateRederivation.Result.NOT_DETECTED, "no longer matches shape");
        // NO_SHAPE covers two causes -- a shape that is not in the folder, and one that is
        // there but 2D -- so the message must not assert the first. A 2D shape file is any
        // without Version=2, which this release still loads, so an admin with one would
        // otherwise be sent looking for a file sitting in front of them.
        assertDeclineMentions(GateRederivation.Result.NO_SHAPE, "is not a 3D shape");
        assertDeclineDoesNotSay(GateRederivation.Result.NO_SHAPE, "is not in the shapes folder");
    }

    /**
     * Runs regenerate against a stubbed decline and checks it does <em>not</em> say something.
     *
     * @param result
     *            how re-derivation declined
     * @param forbidden
     *            wording the message must not carry
     */
    private void assertDeclineDoesNotSay(final GateRederivation.Result result, final String forbidden)
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.getGateShapeName()).thenReturn("Bespoke");

        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class))
        {
            rederive.when(() -> GateRederivation.rebuildLightOrder(gate)).thenReturn(GateRederivation.LightResult.UNCHANGED);
            rederive.when(() -> GateRederivation.rederive(gate))
                .thenReturn(new GateRederivation.Outcome(result, List.of()));

            assertTrue(run("regenerate", "alpha"));
        }

        verify(sender, never()).sendMessage(said(forbidden));
    }

    /**
     * Runs regenerate against a stubbed decline and checks the admin is told about it.
     *
     * @param result
     *            how re-derivation declined
     * @param expected
     *            wording the message has to carry
     */
    private void assertDeclineMentions(final GateRederivation.Result result, final String expected)
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.getGateShapeName()).thenReturn("Bespoke");

        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class))
        {
            rederive.when(() -> GateRederivation.rebuildLightOrder(gate)).thenReturn(GateRederivation.LightResult.UNCHANGED);
            rederive.when(() -> GateRederivation.rederive(gate))
                .thenReturn(new GateRederivation.Outcome(result, List.of()));

            assertTrue(run("regenerate", "alpha"));
        }

        verify(sender).sendMessage(said(expected));
    }

    /**
     * A gate whose markers moved is saved, and the admin is told what moved.
     *
     * <p>The save is the half that would be missed. Marker positions live in the gate file,
     * so a re-derivation nobody wrote down is undone by the next restart -- and the admin
     * would have watched the command work and then watched it stop working, which is worse
     * than it never having worked at all.
     */
    @Test
    void markersThatMovedAreSavedAndNamed()
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.getGateShapeName()).thenReturn("MinimalSignDial");

        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class);
             MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
        {
            rederive.when(() -> GateRederivation.rebuildLightOrder(gate)).thenReturn(GateRederivation.LightResult.UNCHANGED);
            rederive.when(() -> GateRederivation.rederive(gate))
                .thenReturn(new GateRederivation.Outcome(GateRederivation.Result.REDERIVED,
                    List.of(GateRederivation.Change.DIAL_INPUT, GateRederivation.Change.IRIS_LEVER)));

            assertTrue(run("regenerate", "alpha"));

            db.verify(() -> StargateDBManager.saveStargate(gate));
        }

        verify(sender).sendMessage(said("redstone dial input, iris lever"));
    }

    /** A rebuilt light order is saved, or the next restart would put the old one back. */
    @Test
    void aRebuiltLightOrderIsSavedAndSaid()
    {
        final Stargate gate = registeredGate("alpha");

        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class);
             MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
        {
            rederive.when(() -> GateRederivation.rebuildLightOrder(gate)).thenReturn(GateRederivation.LightResult.REBUILT);
            rederive.when(() -> GateRederivation.rederive(gate))
                .thenReturn(new GateRederivation.Outcome(GateRederivation.Result.REDERIVED, List.of()));

            assertTrue(run("regenerate", "alpha"));

            db.verify(() -> StargateDBManager.saveStargate(gate));
        }

        verify(sender).sendMessage(said("now lights its chevrons"));
    }

    /**
     * A gate nothing has changed underneath is neither saved nor reported.
     *
     * <p>Otherwise every regenerate writes a file and claims something moved, and the report
     * says the same thing whether or not anything was wrong -- the same failure
     * {@code exitMoved} exists to prevent for arrival points.
     */
    @Test
    void aGateWhoseMarkersAreAlreadyRightIsLeftAlone()
    {
        final Stargate gate = registeredGate("alpha");

        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class);
             MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
        {
            rederive.when(() -> GateRederivation.rebuildLightOrder(gate)).thenReturn(GateRederivation.LightResult.UNCHANGED);
            rederive.when(() -> GateRederivation.rederive(gate))
                .thenReturn(new GateRederivation.Outcome(GateRederivation.Result.REDERIVED,
                    List.of()));

            assertTrue(run("regenerate", "alpha"));

            db.verify(() -> StargateDBManager.saveStargate(gate), never());
        }

        verify(sender, never()).sendMessage(said("and moved:"));
    }

    /**
     * Regenerate never lifts a gate's redstone before re-deriving it.
     *
     * <p>An earlier draft of the re-derivation took the wires up first, so a marker that had
     * moved would not leave its old wire behind. That is wrong, and the reason is the
     * {@code [RA]} lever: {@code setupRedstone} lifts it along with the dust, and puts back a
     * fresh, unpowered one. The dust is stateless, but that lever is an <em>output</em> --
     * "this block will provide redstone charge when the gate is activated" -- so on a gate
     * that happened to be open, regenerating it would have switched off whatever the gate was
     * powering while the wormhole was still running, and nothing in the command syncs it back
     * ({@code toggleRedstoneGateActivatedPower} is not called from here).
     *
     * <p>{@code setupRedstone} already declines to overwrite an occupied cell, so a marker
     * that has not moved needs no lifting anyway. A stale wire left by one that has is
     * cosmetic and gets named in the report; a dead output on a live gate is not.
     */
    @Test
    void regenerateNeverLiftsTheRedstoneItIsAboutToReplace()
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.isGateRedstonePowered()).thenReturn(true);

        assertTrue(run("regenerate", "alpha"));

        verify(gate, never()).setupRedstone(false);
        verify(gate).setupRedstone(true);
    }

    /** A player without the admin node may not regenerate anything. */
    @Test
    void aPlayerWithoutTheConfigNodeIsRefused()
    {
        final Stargate gate = registeredGate("alpha");
        final Player player = mock(Player.class);
        when(player.getName()).thenReturn("nobody");
        when(player.isOp()).thenReturn(false);
        when(player.hasPermission(anyString())).thenReturn(false);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());

        assertTrue(new RegenerateCommand().execute(player, new String[] {"regenerate", "alpha"}));

        verify(player).sendMessage(said("ermission"));
        verify(gate, never()).toggleDialLeverState(anyBoolean());
    }

    /** Runs with one named shape loaded, and puts the registry back. */
    private static void withShape(final String name, final Runnable body)
    {
        final Map<String, StargateShape> shapes =
            StargateShapeRegistry.getStargateShapes();
        final Map<String, StargateShape> saved = new HashMap<>(shapes);
        shapes.clear();
        final Stargate3DShape shape = mock(Stargate3DShape.class);
        when(shape.getShapeName()).thenReturn(name);
        shapes.put(name, shape);
        try
        {
            body.run();
        }
        finally
        {
            shapes.clear();
            shapes.putAll(saved);
        }
    }

    /** -shape with no name after it says how to use it, and regenerates nothing. */
    @Test
    void aShapeFlagWithNoNameSaysHowToUseIt()
    {
        final Stargate gate = registeredGate("alpha");

        assertTrue(run("regenerate", "alpha", "-shape"));

        verify(sender).sendMessage(said("Name the shape"));
        verify(gate, never()).toggleDialLeverState(anyBoolean());
    }

    /** A shape nobody loaded is named back, and nothing is regenerated. */
    @Test
    void anUnknownShapeIsNamedBack()
    {
        final Stargate gate = registeredGate("alpha");

        withShape("Massive", () -> assertTrue(run("regenerate", "alpha", "-shape", "Colossal")));

        verify(sender).sendMessage(said("No gate shape called Colossal"));
        verify(gate, never()).toggleDialLeverState(anyBoolean());
    }

    /** A shape the gate fits is taken whatever its capitals, saved, reported with its gaps, and regenerated from. */
    @Test
    void aShapeTheGateFitsIsTakenSavedAndRegeneratedFrom()
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.getGateShapeName()).thenReturn("Standard");

        withShape("Massive", () -> {
            try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class);
                 MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
            {
                rederive.when(() -> GateRederivation.adoptShape(any(), any()))
                    .thenReturn(new GateRederivation.ShapeFit(true, 99, 100, List.of(new GateRederivation.Gap(1, 2, 3, Material.AIR)), null));
                rederive.when(() -> GateRederivation.rederive(gate))
                    .thenReturn(new GateRederivation.Outcome(GateRederivation.Result.REDERIVED, List.of()));
                rederive.when(() -> GateRederivation.rebuildLightOrder(gate)).thenReturn(GateRederivation.LightResult.UNCHANGED);

                assertTrue(run("regenerate", "alpha", "-shape", "massive"));

                db.verify(() -> StargateDBManager.saveStargate(gate));
            }
        });

        verify(sender).sendMessage(said("99 of 100 frame blocks"));
        verify(sender).sendMessage(said("1 2 3 (AIR)"));
        // The parts a player looks for stand out: the gate and shape as names, the block as a block.
        verify(sender).sendMessage(contains(ChatText.name("alpha") + " is now "
            + ChatText.name("Massive")));
        verify(sender).sendMessage(contains(ChatText.material("AIR")));
        verify(gate).toggleDialLeverState(true);
    }

    /** A shape the gate does not fit is refused, and the gate is not regenerated under it. */
    @Test
    void aShapeTheGateDoesNotFitIsRefused()
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.getGateShapeName()).thenReturn("Standard");

        withShape("Massive", () -> {
            try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class);
                 MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
            {
                rederive.when(() -> GateRederivation.adoptShape(any(), any()))
                    .thenReturn(new GateRederivation.ShapeFit(false, 20, 100, List.of(), null));

                assertTrue(run("regenerate", "alpha", "-shape", "Massive"));

                db.verify(() -> StargateDBManager.saveStargate(gate), never());
            }
        });

        verify(sender).sendMessage(said("stays Standard:"));
        verify(gate, never()).toggleDialLeverState(anyBoolean());
    }

    /** Loads a ring called Ring5 and a Plain DHD type, as a server on 2.0 has them; the caller clears them. */
    private static void loadRingForRegen() throws Exception
    {
        final java.io.File root = java.nio.file.Files.createTempDirectory("ringregen").toFile();
        final java.io.File rings = new java.io.File(root, "ring");
        final java.io.File dhds = new java.io.File(root, "dhd");
        rings.mkdirs();
        dhds.mkdirs();
        java.nio.file.Files.write(new java.io.File(rings, "Ring5.shape").toPath(), List.of(
            "Name=Ring5", "Version=3", "GateShape=", "", "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]",
            "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""));
        java.nio.file.Files.write(new java.io.File(rings, "Standard.shape").toPath(), List.of(
            "Name=Standard", "Version=3", "GateShape=", "", "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]",
            "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""));
        java.nio.file.Files.write(new java.io.File(dhds, "Plain.shape").toPath(), List.of(
            "Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"));
        java.nio.file.Files.write(new java.io.File(dhds, "Sign.shape").toPath(), List.of(
            "Name=Sign", "Version=3", "Type=DHD", "Layer#1=", "[S:D]", "[S:A]"));
        com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.load(rings, dhds);
    }

    /** A ring can be named for a gate recorded under the wrong shape, as a version 2 shape can, and so can an old paired name. */
    @Test
    void aRingOrAnOldPairedNameCanBeNamedForAGate() throws Exception
    {
        loadRingForRegen();
        try
        {
            final Stargate gate = registeredGate("alpha");
            try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class);
                 MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
            {
                rederive.when(() -> GateRederivation.adoptShape(any(), any()))
                    .thenReturn(new GateRederivation.ShapeFit(true, 16, 16, List.of(), null));
                rederive.when(() -> GateRederivation.rederive(gate))
                    .thenReturn(new GateRederivation.Outcome(GateRederivation.Result.REDERIVED, List.of()));
                rederive.when(() -> GateRederivation.rebuildLightOrder(gate)).thenReturn(GateRederivation.LightResult.UNCHANGED);

                assertTrue(run("regenerate", "alpha", "-shape", "ring5"));
                assertTrue(run("regenerate", "alpha", "-shape", "StandardSignDial"));

                rederive.verify(() -> GateRederivation.adoptShape(gate,
                    com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5")));
                rederive.verify(() -> GateRederivation.adoptShape(gate,
                    com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Standard")));
            }
        }
        finally
        {
            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.clear();
        }
    }

    /** A player the server bars from the gate's DHD type may not give it a ring. */
    @Test
    void aPlayerBarredFromTheGatesDhdTypeMayNotGiveItARing() throws Exception
    {
        loadRingForRegen();
        try
        {
            final Player player = mock(Player.class);
            when(player.hasPermission(anyString())).thenReturn(true);
            when(player.isPermissionSet("wormhole.build-dhd.sign")).thenReturn(true);
            when(player.hasPermission("wormhole.build-dhd.sign")).thenReturn(false);
            final Stargate gate = registeredGate("alpha");
            when(gate.getDhdType()).thenReturn("Sign");
            try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class))
            {
                new RegenerateCommand().execute(player, new String[] {"regenerate", "alpha", "-shape", "Ring5"});

                rederive.verify(() -> GateRederivation.adoptShape(any(), any()), never());
            }
            verify(player).sendMessage(said("You lack the permissions"));
        }
        finally
        {
            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.clear();
        }
    }

    /** A message whose words, colours aside, contain the text: what a player reads. */
    private static String said(final String text)
    {
        return ArgumentMatchers.argThat(
            m -> (m != null) && ChatText.plain(m).contains(text));
    }

    /** With no gate named, a player's next DHD click is waited for, as /wormhole refresh did. */
    @Test
    void noGateNamedWaitsForAPlayersDhdClick()
    {
        final Player player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        when(player.isOp()).thenReturn(true);
        try
        {
            assertTrue(new RegenerateCommand().execute(player, new String[] { "regenerate" }));
            assertTrue(Refresh.isPendingRefresh(player));
            assertFalse(Refresh.isPendingClearLiquid(player));
            verify(player).sendMessage(said("Click the DHD of the gate to regenerate it."));

            assertTrue(new RegenerateCommand().execute(player, new String[] { "regenerate", "-water" }));
            assertTrue(Refresh.isPendingClearLiquid(player), "-water carries to the click");
        }
        finally
        {
            Refresh.removePendingRefresh(player);
        }
    }

    /** By name, the whole gate is detected afresh first, and the rest is done on the fresh gate. */
    @Test
    void aNamedGateIsDetectedAfreshAndRegeneratedAsThatGate()
    {
        final Stargate gate = registeredGate("alpha");
        final Stargate fresh = mock(Stargate.class);
        when(fresh.getGateName()).thenReturn("alpha");
        when(fresh.getGateShapeName()).thenReturn("Grand");

        try (MockedStatic<GateRefresh> refresh =
                 mockStatic(GateRefresh.class);
             MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
        {
            refresh.when(() -> GateRefresh.refresh(any(), any(), any())).thenReturn(fresh);

            assertTrue(run("regenerate", "alpha"));
        }

        verify(sender).sendMessage(said("Re-detected alpha from its frame as Grand"));
        verify(fresh).toggleDialLeverState(true);
        verify(gate, never()).toggleDialLeverState(anyBoolean());
    }

    /** -water clears what stands in the opening; without it, the water is only pointed out. */
    @Test
    void waterIsClearedOnlyWhenAskedAndPointedOutOtherwise()
    {
        final Stargate gate = registeredGate("alpha");
        final Block puddle = mock(Block.class);
        when(gate.strandedLiquid()).thenReturn(List.of(puddle, puddle));
        when(gate.clearStrandedLiquid()).thenReturn(2);

        assertTrue(run("regenerate", "alpha"));
        verify(gate, never()).clearStrandedLiquid();
        verify(sender).sendMessage(said("2 water or lava blocks stand in alpha's opening"));

        assertTrue(run("regenerate", "alpha", "-water"));
        verify(gate).clearStrandedLiquid();
        verify(sender).sendMessage(said("Cleared 2 water or lava blocks left standing in alpha."));
    }

    /**
     * An open gate is shut down before it is regenerated, rather than left open and its geometry
     * left alone: its far end holds the gate being replaced.
     */
    @Test
    void anOpenGateIsShutDownThenRegenerated()
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.isGateActive()).thenReturn(true);

        assertTrue(run("regen", "alpha"));

        verify(gate).shutdownStargate(true, StargateShutdownEvent.Reason.MANUAL);
        verify(sender).sendMessage(said("Shut alpha down to regenerate it."));
        verify(gate).toggleDialLeverState(true);
    }

    /** A gate lit by its button and waiting for /dial is darkened before it is regenerated. */
    @Test
    void aGateWaitingForDialIsDarkenedThenRegenerated()
    {
        final Stargate gate = registeredGate("alpha");
        when(gate.isGateLightsActive()).thenReturn(true);

        assertTrue(run("regen", "alpha"));

        verify(gate).lightStargate(false);
        verify(gate).stopActivationTimer();
        verify(sender).sendMessage(said("Shut alpha down to regenerate it."));
    }

    /** A gate whose frame no longer fits its shape is named on its own line, separate from the busy ones. */
    @Test
    void allNamesTheGatesWhoseFrameNoLongerFits()
    {
        final Stargate bent = registeredGate("bent");
        final Stargate alsoBent = registeredGate("Abydos");
        when(bent.recomputeGatePlayerTeleportLocation()).thenReturn(true);
        when(alsoBent.recomputeGatePlayerTeleportLocation()).thenReturn(true);

        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class);
             MockedStatic<StargateDBManager> db = mockStatic(StargateDBManager.class))
        {
            rederive.when(() -> GateRederivation.rebuildLightOrder(any())).thenReturn(GateRederivation.LightResult.DOES_NOT_FIT);

            assertTrue(run("regenerate", "-all"));
        }

        verify(sender).sendMessage(said("2 gates kept their old light order because the frame no longer fits the shape"));
        verify(sender).sendMessage(said(": Abydos, bent."));
        verify(sender, never()).sendMessage(said("dialling or open"));
    }

    /** Regenerating a gate whose name sign stood in its frame says where the block went back. */
    @Test
    void aNameSignTakenOutOfTheFrameIsReported()
    {
        final Stargate gate = registeredGate("alpha");
        final Block restored = mock(Block.class);
        when(restored.getX()).thenReturn(1);
        when(restored.getY()).thenReturn(64);
        when(restored.getZ()).thenReturn(-3);

        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class))
        {
            rederive.when(() -> GateRederivation.restoreFrameUnderSigns(gate)).thenReturn(List.of(restored));
            rederive.when(() -> GateRederivation.rebuildLightOrder(gate)).thenReturn(GateRederivation.LightResult.UNCHANGED);
            rederive.when(() -> GateRederivation.rederive(gate))
                .thenReturn(new GateRederivation.Outcome(GateRederivation.Result.REDERIVED, List.of()));

            assertTrue(run("regen", "alpha"));
        }

        verify(sender).sendMessage(said("Took a sign out of alpha's frame at"));
        verify(sender).sendMessage(said("1 64 -3"));
    }

    /** A mistyped -shape changes no blocks: the name sign is only taken out once the command is good. */
    @Test
    void aMalformedShapeCommandLeavesTheNameSignAlone()
    {
        final Stargate gate = registeredGate("alpha");

        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class))
        {
            assertTrue(run("regen", "alpha", "-shape"));
            assertTrue(run("regen", "alpha", "-shape", "NoSuchShape"));

            rederive.verify(() -> GateRederivation.restoreFrameUnderSigns(gate), never());
        }

        verify(sender).sendMessage(said("Name the shape"));
        verify(sender).sendMessage(said("No gate shape called"));
    }

    /** A block placed by -fill, at a place a message can name. */
    private static Block placedBlock()
    {
        final Block block = mock(Block.class);
        when(block.getType()).thenReturn(Material.OBSIDIAN);
        when(block.getX()).thenReturn(5998);
        when(block.getY()).thenReturn(141);
        when(block.getZ()).thenReturn(3);
        return block;
    }

    /** Runs regen with fillFrame answering as given, and re-derivation doing nothing. */
    private void runWithFill(final Stargate gate, final GateRederivation.Fill fill, final String... args)
    {
        try (MockedStatic<GateRederivation> rederive = mockStatic(GateRederivation.class))
        {
            rederive.when(() -> GateRederivation.restoreFrameUnderSigns(gate)).thenReturn(List.of());
            rederive.when(() -> GateRederivation.fillFrame(gate)).thenReturn(fill);
            rederive.when(() -> GateRederivation.rebuildLightOrder(gate)).thenReturn(GateRederivation.LightResult.UNCHANGED);
            rederive.when(() -> GateRederivation.rederive(gate))
                .thenReturn(new GateRederivation.Outcome(GateRederivation.Result.REDERIVED, List.of()));

            assertTrue(run(args));
            rederive.verify(() -> GateRederivation.fillFrame(gate), times(
                Arrays.asList(args).contains("-fill") ? 1 : 0));
        }
    }

    /** -fill names every block it placed. */
    @Test
    void fillNamesTheBlocksItPlaced()
    {
        final Stargate gate = registeredGate("Lithium");
        final GateRederivation.Gap gap = new GateRederivation.Gap(5998, 141, 3, Material.AIR);

        runWithFill(gate, new GateRederivation.Fill(List.of(placedBlock()), List.of(gap), List.of(), 4),
            "regen", "Lithium", "-fill");

        verify(sender).sendMessage(said("Placed OBSIDIAN at 5998 141 3."));
    }

    /** Without -fill nothing is filled, and nothing claims to have been. */
    @Test
    void withoutFillNothingIsPlaced()
    {
        final Stargate gate = registeredGate("Lithium");

        runWithFill(gate, new GateRederivation.Fill(List.of(placedBlock()), List.of(), List.of(), 4),
            "regen", "Lithium");

        verify(sender, never()).sendMessage(said("Placed "));
        verify(sender).sendMessage(said("Regenerated"));
    }

    /** More missing than the cap is refused, with the numbers. */
    @Test
    void fillRefusesMoreThanItsCap()
    {
        final Stargate gate = registeredGate("Lithium");
        final GateRederivation.Gap gap = new GateRederivation.Gap(0, 64, 0, Material.AIR);

        runWithFill(gate, new GateRederivation.Fill(List.of(), List.of(gap, gap, gap, gap, gap), List.of(), 4),
            "regen", "Lithium", "-fill");

        verify(sender).sendMessage(errorBody("Not filling Lithium: 5 blocks are missing, more than the 4 -fill will place."
            + " Check the shape, and where it is laid."));
    }

    /** A solid block in the frame is named, and left for a person. */
    @Test
    void fillNamesASolidBlockItWillNotReplace()
    {
        final Stargate gate = registeredGate("Lithium");
        final GateRederivation.Gap stone = new GateRederivation.Gap(5998, 141, 3, Material.STONE);

        runWithFill(gate, new GateRederivation.Fill(List.of(), List.of(stone), List.of(stone), 4),
            "regen", "Lithium", "-fill");

        verify(sender).sendMessage(errorBody("Not filling Lithium: 5998 141 3 holds STONE. Clear it, or place the block"
            + " yourself."));
    }

    /** -fill with no gate named is refused: the click form cannot fill, and saying so beats ignoring it. */
    @Test
    void fillWithNoGateNamedIsRefusedRatherThanIgnored()
    {
        final Player player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        when(player.isOp()).thenReturn(true);

        assertTrue(new RegenerateCommand().execute(player, new String[] { "regen", "-fill" }));

        verify(player).sendMessage(said("Name the gate to fill"));
        verify(player, never()).sendMessage(said("Click the DHD"));
    }
}
