package com.wormhole_xtreme.wormhole.command;

import static com.wormhole_xtreme.wormhole.utils.ChatMatchers.plainContains;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.stubbing.OngoingStubbing;

import com.wormhole_xtreme.wormhole.config.ConfigTestSupport;
import com.wormhole_xtreme.wormhole.config.ConfigManager.ConfigKeys;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.StargateShape;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.logic.StargateHelper;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.utils.ChatText;

/**
 * Unit tests for the `/wormhole complete` command parsing and robustness.
 */
class CompleteCommandTest
{
    @BeforeEach
    void beforeEach()
    {
        // Ensure plugin reference exists to avoid NPEs during logging
        final WormholeXTreme pluginMock = mock(WormholeXTreme.class);
        try
        {
            PluginTestSupport.install(pluginMock);
        }
        catch (final Throwable ignore) { /* the stub server is only needed by some paths */ }
    }

    @AfterEach
    void afterEach()
    {
        // no-op cleanup; tests remove any pending completion they create
    }

    @Test
    void completeHandlesIdcWithSeparatedValue()
    {
        final Player player = mock(Player.class);
        when(player.isOp()).thenReturn(true);
        when(player.getName()).thenReturn("tester");
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());

        // Ensure no existing gate with this name
        final String gateName = "NickelUnit";
        final Stargate existing = StargateManager.getStargate(gateName);
        if (existing != null)
        {
            StargateManager.removeStargate(existing);
        }

        StargateManager.removeIncompleteStargate(player);

        final String[] args = { gateName, "idc=", "test" };

        final Complete subject = new Complete();
        final boolean result = subject.onCommand(player, null, "wormhole", args);

        assertTrue(result, "onCommand should return true for complete invocation");

        final String[] pending = Complete.getPendingCompletion(player);
        assertNotNull(pending, "Pending completion should have been registered");
        assertEquals(gateName, pending[0]);
        assertEquals("test", pending[1]);
        assertEquals("", pending[2]);

        Complete.removePendingCompletion(player);
    }

    @Test
    void completeHandlesEmptyIdcToken()
    {
        final Player player = mock(Player.class);
        when(player.isOp()).thenReturn(true);
        when(player.getName()).thenReturn("tester2");
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());

        final String gateName = "NickelUnit2";
        final Stargate existing = StargateManager.getStargate(gateName);
        if (existing != null)
        {
            StargateManager.removeStargate(existing);
        }

        StargateManager.removeIncompleteStargate(player);

        final String[] args = { gateName, "idc=" };

        final Complete subject = new Complete();
        final boolean result = subject.onCommand(player, null, "wormhole", args);

        assertTrue(result);

        final String[] pending = Complete.getPendingCompletion(player);
        assertNotNull(pending);
        assertEquals(gateName, pending[0]);
        assertEquals("", pending[1]);
        assertEquals("", pending[2]);

        Complete.removePendingCompletion(player);
    }


    /** A player who may build, with no gate of their own part-built. */
    private static Player builder()
    {
        final Player p = mock(Player.class);
        when(p.isOp()).thenReturn(true);
        when(p.getName()).thenReturn("builder");
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        StargateManager.removeIncompleteStargate(p);
        Complete.removePendingCompletion(p);
        return p;
    }

    /**
     * A name of twelve characters or more is refused.
     *
     * <p>The limit is what fits a sign, and it is checked before anything else so a name that
     * cannot be shown never reaches a half-built gate.
     */
    @Test
    void aNameTooLongForASignIsRefused()
    {
        final Player player = builder();

        new Complete().onCommand(player, null, "wormhole", new String[] {"TwelveCharsX"});

        verify(player).sendMessage(contains("TwelveCharsX"));
        assertNull(Complete.getPendingCompletion(player),
            "a refused name must not leave a completion waiting");
    }

    /** A name somebody else already used is refused rather than quietly taking it over. */
    @Test
    void aNameAlreadyInUseIsRefused()
    {
        final Player player = builder();
        final Stargate taken = new Stargate();
        taken.setGateName("Taken");
        StargateManager.registerStargate(taken);
        try
        {
            new Complete().onCommand(player, null, "wormhole", new String[] {"Taken"});

            assertNull(Complete.getPendingCompletion(player),
                "a name already in use must not start a completion");
        }
        finally
        {
            StargateManager.removeStargate(taken);
        }
    }

    /**
     * With nothing part-built, the command waits for a click rather than failing.
     *
     * <p>This is the interactive path: the player names the gate first and then clicks the
     * DHD, which is how a gate built without {@code /wormhole build} gets completed.
     */
    @Test
    void withNothingPartBuiltTheCommandWaitsForAClick()
    {
        final Player player = builder();

        new Complete().onCommand(player, null, "wormhole", new String[] {"Fresh", "net=Private"});

        final String[] pending = Complete.getPendingCompletion(player);
        assertNotNull(pending, "the command should be waiting for the DHD click");
        assertEquals("Fresh", pending[0]);
        assertEquals("Private", pending[2], "the network given on the command line is kept");
        verify(player).sendMessage(plainContains("Click the DHD"));

        Complete.removePendingCompletion(player);
    }

    /**
     * A gate that will not complete names the half-built one it found.
     *
     * <p>This message and the one the interactive click path sends are the only thing that
     * differs between the two completion routes, so it is worth holding still before they
     * are merged.
     */
    @Test
    void aRefusedCompletionNamesTheHalfBuiltGate()
    {
        final Player player = builder();
        final Stargate halfBuilt = new Stargate();
        halfBuilt.setGateName("Partial");
        StargateManager.addIncompleteStargate(player, halfBuilt);
        try (MockedStatic<StargateManager> mgr =
            Mockito.mockStatic(StargateManager.class, Mockito.CALLS_REAL_METHODS))
        {
            mgr.when(() -> StargateManager.completeStargate(ArgumentMatchers.any(),
                ArgumentMatchers.anyString(), ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString())).thenReturn(false);

            new Complete().onCommand(player, null, "wormhole", new String[] {"Fresh"});
        }

        verify(player).sendMessage(plainContains("Completing Partial failed"));
        StargateManager.removeIncompleteStargate(player);
    }

    /**
     * Completing a part-built gate reads its design again, so a dial sign hung since it was
     * detected is taken up. Placing a preview detects the gate before a sign can be hung.
     */
    @Test
    void completingReadsThePartBuiltGateAgain()
    {
        final Stargate fresh = new Stargate();
        final Stargate completed = completeWhileDetectionAnswers(builder("rereader"),
            detection -> detection.thenReturn(fresh), null);
        assertSame(fresh, completed, "the stored detection was completed, not a fresh one");
    }

    /**
     * A version 3 gate held for completion is read again as its own ring and DHD, not by version 2 detection, which cannot
     * read a ring: a dial sign hung on its DHD after it was placed is taken up when it is completed.
     */
    @Test
    void aRingGateHeldForCompletionIsReadAgainByItsOwnRingAndDhd() throws Exception
    {
        final Player player = builder("ringer");
        final java.io.File dir = java.nio.file.Files.createTempDirectory("ringread").toFile();
        final java.io.File rings = new java.io.File(dir, "ring");
        final java.io.File dhds = new java.io.File(dir, "dhd");
        rings.mkdirs();
        dhds.mkdirs();
        java.nio.file.Files.write(new java.io.File(rings, "Ring5.shape").toPath(), java.util.List.of(
            "Name=Ring5", "Version=3", "GateShape=", "", "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]",
            "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""));
        java.nio.file.Files.write(new java.io.File(dhds, "Plain.shape").toPath(), java.util.List.of(
            "Name=Plain", "Version=3", "Type=DHD", "Layer#1=", "[S:A]"));
        com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.load(rings, dhds);
        try
        {
            final Stargate held = new Stargate();
            held.setGateName("Held");
            held.setGateShape(com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().get("Ring5"));
            StargateManager.addIncompleteStargate(player, held);
            final Stargate signed = new Stargate();
            signed.setGateName("Held");
            signed.setGateSignPowered(true);
            final Stargate[] completed = new Stargate[1];
            try (MockedStatic<StargateHelper> helper = Mockito.mockStatic(StargateHelper.class);
                MockedStatic<com.wormhole_xtreme.wormhole.logic.DhdFirstDetection> detection =
                    Mockito.mockStatic(com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.class, Mockito.CALLS_REAL_METHODS);
                MockedStatic<StargateManager> mgr = Mockito.mockStatic(StargateManager.class, Mockito.CALLS_REAL_METHODS))
            {
                detection.when(() -> com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.redetectGate(ArgumentMatchers.eq(held),
                    ArgumentMatchers.any(), ArgumentMatchers.any()))
                    .thenReturn(new com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.Outcome(signed, null));
                mgr.when(() -> StargateManager.completeStargate(ArgumentMatchers.any(), ArgumentMatchers.anyString(),
                    ArgumentMatchers.anyString(), ArgumentMatchers.anyString())).thenAnswer(call ->
                    {
                        completed[0] = StargateManager.getIncompleteStargate(player);
                        return false;
                    });

                new Complete().onCommand(player, null, "wormhole", new String[] {"Named"});

                helper.verifyNoInteractions();
            }
            assertSame(signed, completed[0], "the gate read again, with its sign, was the one completed");
        }
        finally
        {
            StargateManager.removeIncompleteStargate(player);
            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.clear();
        }
    }

    /**
     * A dial sign found by another shape wins over the held one. Horizontal and its sign twin
     * share a frame, and without a sign the plain one is detected first.
     */
    @Test
    void aSignFoundByAnotherShapeWinsOverTheHeldShape()
    {
        final Stargate plain = new Stargate();
        final Stargate signed = new Stargate();
        signed.setGateSignPowered(true);
        final Stargate completed = completeWhileDetectionAnswers(builder("signer"),
            detection -> detection.thenReturn(plain), signed);
        assertSame(signed, completed, "the held shape's reading, without a sign, was completed");
    }

    /** Another shape without a sign does not replace the held shape's reading. */
    @Test
    void anotherShapeWithoutASignLeavesTheHeldShape()
    {
        final Stargate plain = new Stargate();
        final Stargate other = new Stargate();
        final Stargate completed = completeWhileDetectionAnswers(builder("keeper"),
            detection -> detection.thenReturn(plain), other);
        assertSame(plain, completed, "a different shape with no sign replaced the held one");
    }

    /**
     * A shape that throws on the second reading leaves the first to be completed, rather than
     * failing the command with a usage message about arguments that were fine.
     */
    @Test
    void aReReadingThatThrowsCompletesTheGateAsFirstDetected()
    {
        final Player player = builder("thrower");
        final Stargate completed = completeWhileDetectionAnswers(player,
            detection -> detection.thenThrow(new IllegalStateException("malformed shape")), null);
        assertEquals("Held", completed.getGateName(), "the gate first detected was not the one completed");
        verify(player, never()).sendMessage(contains("Invalid arguments"));
    }

    /**
     * A shape-only builder is held to the shape the gate reads as at completion (#631).
     *
     * <p>The sign twin of a frame is another shape, found when {@code complete} reads the design
     * again. A player holding only {@code wormhole.build.standard} was let through the first click
     * as Standard and would have completed the other shape without its node.
     */
    @Test
    void aReReadingThatChangesTheShapeIsCheckedAgainstTheNewShape()
    {
        final Player player = builder("shaper");
        when(player.isOp()).thenReturn(false);
        when(player.hasPermission("wormhole.build.standard")).thenReturn(true);
        final StargateShape standard = new StargateShape();
        final StargateShape signed = new StargateShape();
        signed.setShapeName("StandardSignDial");
        StargateShapeRegistry.getStargateShapes().put("Standard", standard);
        final Stargate held = new Stargate();
        held.setGateName("Held");
        held.setGateShape(standard);
        final Stargate twin = new Stargate();
        twin.setGateName("Held");
        twin.setGateShape(signed);
        twin.setGateSignPowered(true);
        StargateManager.addIncompleteStargate(player, held);
        try (MockedStatic<StargateHelper> helper = Mockito.mockStatic(StargateHelper.class);
            MockedStatic<StargateManager> mgr =
                Mockito.mockStatic(StargateManager.class, Mockito.CALLS_REAL_METHODS))
        {
            helper.when(() -> StargateHelper.checkStargate(ArgumentMatchers.any(), ArgumentMatchers.any(),
                ArgumentMatchers.any())).thenReturn(held);
            helper.when(() -> StargateHelper.checkNewStargate(ArgumentMatchers.any(), ArgumentMatchers.any()))
                .thenReturn(twin);

            new Complete().onCommand(player, null, "wormhole", new String[] {"Named"});

            mgr.verify(() -> StargateManager.completeStargate(ArgumentMatchers.any(),
                ArgumentMatchers.anyString(), ArgumentMatchers.anyString(), ArgumentMatchers.anyString()),
                never());
        }
        finally
        {
            StargateManager.removeIncompleteStargate(player);
            StargateShapeRegistry.getStargateShapes().remove("Standard");
        }
        verify(player).sendMessage(ChatText.error("You lack the permissions to do this."));
    }

    /**
     * Holds a part-built gate called Held, runs {@code complete Named} with the second
     * detection of the held shape answering as told and a scan of every shape finding
     * {@code anyShape}, and returns the gate that reached completion.
     */
    private static Stargate completeWhileDetectionAnswers(final Player player,
        final Consumer<OngoingStubbing<Stargate>> answer,
        final Stargate anyShape)
    {
        final Stargate held = new Stargate();
        held.setGateName("Held");
        StargateManager.addIncompleteStargate(player, held);
        final Stargate[] completed = new Stargate[1];
        try (MockedStatic<StargateHelper> helper =
                Mockito.mockStatic(StargateHelper.class);
            MockedStatic<StargateManager> mgr =
                Mockito.mockStatic(StargateManager.class, Mockito.CALLS_REAL_METHODS))
        {
            answer.accept(helper.when(() -> StargateHelper.checkStargate(
                ArgumentMatchers.any(), ArgumentMatchers.any(),
                ArgumentMatchers.any())));
            helper.when(() -> StargateHelper.checkNewStargate(
                ArgumentMatchers.any(), ArgumentMatchers.any())).thenReturn(anyShape);
            mgr.when(() -> StargateManager.completeStargate(ArgumentMatchers.any(),
                ArgumentMatchers.anyString(), ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString())).thenAnswer(call -> {
                    completed[0] = StargateManager.getIncompleteStargate(player);
                    return false;
                });

            new Complete().onCommand(player, null, "wormhole", new String[] {"Named"});
        }
        finally
        {
            StargateManager.removeIncompleteStargate(player);
        }
        assertNotNull(completed[0], "nothing reached completion");
        return completed[0];
    }

    private static Player builder(final String name)
    {
        final Player player = builder();
        when(player.getName()).thenReturn(name);
        return player;
    }

    /**
     * -cancel drops a completion waiting for its DHD click, and makes no gate.
     *
     * <p>The waiting message told players to type {@code complete cancel}, which nothing handled:
     * it started another completion, for a gate called cancel.
     */
    @Test
    void cancelDropsAWaitingCompletionAndMakesNoGate()
    {
        final Player player = builder("canceller");
        new Complete().onCommand(player, null, "wormhole", new String[] { "Waiting" });
        assertNotNull(Complete.getPendingCompletion(player), "waiting for the DHD click");

        assertTrue(new Complete().onCommand(player, null, "wormhole", new String[] { Complete.CANCEL }));

        assertNull(Complete.getPendingCompletion(player), "nothing left waiting, and no gate called -cancel");
        verify(player).sendMessage(contains("Gate completion cancelled."));
        verify(player).sendMessage(plainContains("Run /wormhole gate complete -cancel to cancel."));
    }

    /** A ring choice standing alone is a thing to cancel, and -cancel says it was. */
    @Test
    void cancelOfARingChoiceAloneConfirmsItWasCancelled()
    {
        final Player player = builder("ringer");
        final com.wormhole_xtreme.wormhole.model.StargateShape ring = org.mockito.Mockito.mock(
            com.wormhole_xtreme.wormhole.model.StargateShape.class);
        org.mockito.Mockito.when(ring.getShapeName()).thenReturn("Ring5");
        try (org.mockito.MockedStatic<com.wormhole_xtreme.wormhole.model.V3ShapeRegistry> rings =
            org.mockito.Mockito.mockStatic(com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.class))
        {
            rings.when(com.wormhole_xtreme.wormhole.model.V3ShapeRegistry::getRings)
                .thenReturn(java.util.Map.of("Ring5", org.mockito.Mockito.mock(com.wormhole_xtreme.wormhole.model.RingShape.class)));
            StargateManager.addPlayerBuilderRing(player, ring, "Plain");
            assertNotNull(StargateManager.getPlayerBuilderDhd(player), "the choice stands");

            assertTrue(new Complete().onCommand(player, null, "wormhole", new String[] { Complete.CANCEL }));
        }

        assertNull(StargateManager.getPlayerBuilderDhd(player));
        verify(player).sendMessage(contains("Gate completion cancelled."));
    }

    /** -help gives the usage, and makes nothing; help is a name like any other. */
    @Test
    void helpTakesADash()
    {
        final Player player = builder("helper");

        new Complete().onCommand(player, null, "wormhole", new String[] { "-help" });

        assertNull(Complete.getPendingCompletion(player));
        verify(player).sendMessage(plainContains("Usage: /wormhole complete <name>"));

        new Complete().onCommand(player, null, "wormhole", new String[] { "help" });
        assertEquals("help", Complete.getPendingCompletion(player)[0], "a gate called help, waiting for its DHD");
        Complete.removePendingCompletion(player);
    }

    /** A gate name may not start with a dash, since words that do are options. */
    @Test
    void aGateNameStartingWithADashIsRefused()
    {
        final Player player = builder("dasher");

        new Complete().onCommand(player, null, "wormhole", new String[] { "-gate" });

        assertNull(Complete.getPendingCompletion(player));
        verify(player).sendMessage(plainContains("cannot start with -;"));
    }

    /**
     * A gate is not completed for a player at their gate quota, and nothing is charged (#633).
     *
     * <p>The frame can stand when the quota is reached through another route, so completing asks again, as it
     * does for spacing, before any fare.
     */
    @Test
    void aPlayerAtTheirQuotaDoesNotCompleteAGate()
    {
        final Player player = builder("limited");
        ConfigTestSupport.set(ConfigKeys.MAX_GATES_PER_PLAYER, 1);
        final Stargate mine = new Stargate();
        mine.setGateName("Mine");
        mine.setGateOwner(player.getUniqueId().toString());
        final Stargate held = new Stargate();
        held.setGateName("Held");
        StargateManager.addIncompleteStargate(player, held);
        try (MockedStatic<StargateManager> mgr =
            Mockito.mockStatic(StargateManager.class, Mockito.CALLS_REAL_METHODS))
        {
            mgr.when(StargateManager::getAllGatesUnsorted).thenReturn(List.of(mine));

            final boolean done = Complete.completeAndCharge(player, "Named", "", "", "failed", null);

            assertFalse(done);
            mgr.verify(() -> StargateManager.completeStargate(ArgumentMatchers.any(),
                ArgumentMatchers.anyString(), ArgumentMatchers.anyString(), ArgumentMatchers.anyString()),
                never());
        }
        finally
        {
            StargateManager.removeIncompleteStargate(player);
            ConfigTestSupport.clear();
        }
        verify(player).sendMessage(plainContains("Gates owned: 1. Your limit: 1."));
    }
}
