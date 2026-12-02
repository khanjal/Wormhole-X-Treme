package com.wormhole_xtreme.wormhole;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;

import com.wormhole_xtreme.wormhole.command.Complete;
import com.wormhole_xtreme.wormhole.command.Refresh;
import com.wormhole_xtreme.wormhole.command.handlers.RegenerateCommand;
import com.wormhole_xtreme.wormhole.config.ConfigManager;
import com.wormhole_xtreme.wormhole.events.StargateShutdownEvent;
import com.wormhole_xtreme.wormhole.integration.RegionFlags;
import com.wormhole_xtreme.wormhole.logic.DhdFirstDetection;
import com.wormhole_xtreme.wormhole.logic.StargateHelper;
import com.wormhole_xtreme.wormhole.model.GateQuota;
import com.wormhole_xtreme.wormhole.model.GateSpacing;
import com.wormhole_xtreme.wormhole.model.RingShape;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateDBManager;
import com.wormhole_xtreme.wormhole.model.StargateManager;
import com.wormhole_xtreme.wormhole.model.StargateShape;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.model.preview.GatePreviews;
import com.wormhole_xtreme.wormhole.permissions.StargateRestrictions;
import com.wormhole_xtreme.wormhole.model.V3ShapeRegistry;
import com.wormhole_xtreme.wormhole.permissions.ShapePermissions;
import com.wormhole_xtreme.wormhole.permissions.WXPermissions;
import com.wormhole_xtreme.wormhole.permissions.WXPermissions.PermissionType;
import com.wormhole_xtreme.wormhole.utils.ChatText;
import com.wormhole_xtreme.wormhole.utils.MaterialUtils;
import com.wormhole_xtreme.wormhole.utils.Messages;
import com.wormhole_xtreme.wormhole.utils.WorldUtils;

/**
 * What happens when a player clicks a gate's controls.
 *
 * <p>Covers the buttons, levers and signs a gate is worked by: activating a gate, dialling
 * it, cycling a dial sign's target, opening and closing an iris, and completing a gate that
 * has been built but not yet named.
 *
 * <p>Split out of {@link WormholeXTremePlayerListener}, which had grown to hold both this
 * and everything about a player moving through a gate. The two share nothing but the player,
 * and keeping them apart means a change to how a gate is dialled cannot disturb how someone
 * travels through one.
 *
 * <p>Static throughout. The class is public for {@link #offerNewGate} alone, which
 * {@code gate preview place} shares with a pressed button; everything else stays package-private. The listener still owns the
 * {@code @EventHandler} and calls in here.
 */
public final class GateInteractionHandler
{
    /** How near the dialling gate a player has to be to hear that the far end closed it. */
    private static final double FAR_END_NOTICE_RADIUS = 8;

    /** Static helpers only. */
    private GateInteractionHandler()
    {
    }

    /**
     * Button lever hit.
     *
     * @return true, if successful
     */
    private static boolean buttonLeverHit(final Player player, final Block clickedBlock,
                                          final BlockFace direction)
    {
        if (handlePendingCompletion(player, clickedBlock, direction))
        {
            return true;
        }

        if (handlePendingRefresh(player, clickedBlock, direction))
        {
            return true;
        }

        final Stargate stargate = StargateManager.getGateFromBlock(clickedBlock);
        if (stargate != null)
        {
            handleLeverClick(player, clickedBlock, stargate);
            return true;
        }
        return handleNewGateAttempt(player, clickedBlock, direction);
    }

    /**
     * Works out which of a gate's two levers a click was aimed at, and acts on it.
     *
     * <p>The dial lever and the iris lever sit one block apart on the Standard layout, so
     * an exact match is taken before adjacency, and when the click is next to both the dial
     * wins. Otherwise reaching for the dial on a gate with an iris would sometimes shut the
     * iris instead.
     */
    private static void handleLeverClick(final Player player, final Block clickedBlock,
                                         final Stargate stargate)
    {
        // isSameBlock and isAdjacent both answer false for a null lever, so a gate without
        // one needs no guard of its own here.
        final Block dial = stargate.getGateDialLeverBlock();
        final Block iris = irisLeverOf(stargate);
        final boolean dialSame = WorldUtils.isSameBlock(dial, clickedBlock);
        final boolean irisSame = WorldUtils.isSameBlock(iris, clickedBlock);
        final boolean dialAdj = WorldUtils.isAdjacent(dial, clickedBlock);
        final boolean irisAdj = WorldUtils.isAdjacent(iris, clickedBlock);
        if (!dialSame && !irisSame && !dialAdj && !irisAdj)
        {
            return;
        }

        // Gate owners and ops bypass permission checks. A sign-powered gate is worked
        // through its sign, so that is the node its dial lever asks about.
        final boolean isOwner = player.isOp() || stargate.isOwner(player);
        final boolean mayDial = isOwner || WXPermissions.checkWXPermissions(player, stargate,
            stargate.isGateSignPowered() ? PermissionType.SIGN : PermissionType.DIALER);
        final boolean mayIris = isOwner || WXPermissions.checkWXPermissions(player, stargate, PermissionType.DIALER);

        // Exact match first, adjacency second, and the dial ahead of the iris within each.
        // The two levers sit one block apart on the Standard layout, so a click near one is
        // usually near the other; preferring the iris would shut it when somebody reached
        // for the dial.
        if (dialSame && mayDial)
        {
            handleGateActivationSwitch(stargate, player);
        }
        else if (irisSame && !dialSame && mayIris)
        {
            toggleIrisDefault(stargate);
        }
        else if (dialAdj && mayDial)
        {
            handleGateActivationSwitch(stargate, player);
        }
        else if (irisAdj && !dialAdj && mayIris)
        {
            toggleIrisDefault(stargate);
        }
        else
        {
            player.sendMessage(ChatText.noPermission(player));
        }
    }

    /** The iris lever sets the gate's default, which is saved now rather than lost to a crash. */
    private static void toggleIrisDefault(final Stargate stargate)
    {
        stargate.toggleIrisActive(true);
        StargateDBManager.saveStargate(stargate);
    }

    /**
     * The gate's iris lever, or null when it has no code.
     *
     * <p>A gate with no code keeps its iris spot but no lever there, so a lever a player puts
     * on it must not shut an iris nothing could open again, nor count as part of the gate.
     */
    static Block irisLeverOf(final Stargate stargate)
    {
        final String code = stargate.getGateIrisDeactivationCode();
        return ((code == null) || code.isEmpty()) ? null : stargate.getGateIrisLeverBlock();
    }

    /**
     * Treats the click as somebody finishing a gate they have just built.
     *
     * @return true if the click was on a valid gate design
     */
    private static boolean handleNewGateAttempt(final Player player, final Block clickedBlock,
                                                final BlockFace direction)
    {
        final BlockFace facing = resolveClickDirection(clickedBlock, direction);
        if (facing == null)
        {
            return false;
        }

        final boolean building = StargateManager.hasBuildIntent(player);
        final Stargate newGate = detectGateDesign(player, clickedBlock, facing);
        if (newGate == null)
        {
            // The player may have clicked beside the DHD rather than on it, so probe the
            // surrounding blocks. See findGateFromNearbyDial for why this is filtered
            // rather than brute-forced.
            if (!findGateFromNearbyDial(clickedBlock, player))
            {
                // Only when no nearby gate has just been announced: "build first" and "/wormhole gate complete"
                // are different answers to the same press.
                if (!building)
                {
                    hintToBuildFirst(player, clickedBlock, facing);
                }
                WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, player.getName() + " has pressed a button or lever but did not find any properly created gates.");
            }
            return false;
        }
        offerNewGate(player, clickedBlock, newGate);
        return true;
    }

    /**
     * A press that could have been on a ring's DHD, with nothing being built, finds nothing and used to say nothing. Tells the
     * player, once a minute, how to start: only where rings are loaded, to someone who may build, and for a block a DHD type
     * fits with frame material close by, so a button on a wall far from any gate is never remarked on.
     */
    private static void hintToBuildFirst(final Player player, final Block clickedBlock, final BlockFace facing)
    {
        // The once-a-minute check goes before the one that reads up to 2,000 blocks, so repeat presses do not pay for it.
        if (V3ShapeRegistry.getRings().isEmpty()
            || !com.wormhole_xtreme.wormhole.logic.BuildHint.due(player.getUniqueId())
            || !com.wormhole_xtreme.wormhole.logic.DhdFirstDetection.mightBeDhd(clickedBlock, facing)
            || !WXPermissions.checkWXPermissions(player, PermissionType.BUILD)
            || !com.wormhole_xtreme.wormhole.logic.BuildHint.tryAcquire(player.getUniqueId()))
        {
            return;
        }
        player.sendMessage(ChatText.info(Messages.get(player, "gate.design.build-first",
            ChatText.command("/wormhole gate build <ring>"), ChatText.command(COMPLETE_COMMAND))));
    }

    /**
     * Holds a gate just found for its builder to name with {@code /wormhole gate complete}, if they
     * may build it.
     *
     * @param player
     *            who built it
     * @param button
     *            its DHD button or lever
     * @param newGate
     *            the gate detection found
     */
    public static void offerNewGate(final Player player, final Block button, final Stargate newGate)
    {
        // The frame now stands where a preview of it was drawn.
        GatePreviews.builtAt(button.getWorld(), button.getX(), button.getY(), button.getZ());

        if (!WXPermissions.checkWXPermissions(player, newGate, PermissionType.BUILD))
        {
            withdrawOffer(player, newGate);
            player.sendMessage(ChatText.noPermission(player));
            return;
        }
        // A DHD type is the server's to restrict, for a ring-and-DHD gate; a version 2 gate has its DHD built in.
        if (DhdFirstDetection.isVersion3(newGate) && !ShapePermissions.mayBuildDhd(player, newGate.getDhdType()))
        {
            withdrawOffer(player, newGate);
            player.sendMessage(ChatText.noPermission(player));
            return;
        }
        if (RegionFlags.refusesBuild(player, newGate))
        {
            withdrawOffer(player, newGate);
            return;
        }
        final String tooClose = GateSpacing.refusal(player, newGate);
        if (tooClose != null)
        {
            withdrawOffer(player, newGate);
            player.sendMessage(ChatText.error(tooClose));
            return;
        }
        final String overQuota = GateQuota.refusal(player);
        if (overQuota != null)
        {
            withdrawOffer(player, newGate);
            player.sendMessage(ChatText.error(overQuota));
            return;
        }

        StargateManager.addIncompleteStargate(player, newGate);
        announceValidDesign(player, newGate);
    }

    /** Forgets a gate its builder may not have, putting its sign back as it was. */
    private static void withdrawOffer(final Player player, final Stargate newGate)
    {
        if (newGate.isGateSignPowered())
        {
            newGate.resetTeleportSign();
        }
        StargateManager.removeIncompleteStargate(player);
    }

    /**
     * The direction the click was aimed along.
     *
     * <p>The caller supplies one for a click it already understands. Otherwise the block's
     * own orientation is used, and a block that has none cannot be the front of a gate.
     *
     * @return the direction, or null if there is none to be had
     */
    private static BlockFace resolveClickDirection(final Block clickedBlock, final BlockFace direction)
    {
        if (direction != null)
        {
            return direction;
        }
        if (clickedBlock.getBlockData() instanceof Directional clicked)
        {
            return clicked.getFacing();
        }
        return null;
    }

    /**
     * Looks for a finished gate around the clicked block.
     *
     * <p>A player part-way through {@code /wormhole build} has named a shape, and only that
     * shape is tried. Everyone else gets every shipped shape tried in turn.
     */
    private static Stargate detectGateDesign(final Player player, final Block clickedBlock,
        final BlockFace facing)
    {
        final StargateShape shape = StargateManager.getPlayerBuilderShape(player);
        final String chosenDhd = StargateManager.getPlayerBuilderDhd(player);
        if (shape instanceof RingShape ring)
        {
            return StargateShapeRegistry.isEnabled(ring.getShapeName())
                ? detectChosenRing(player, clickedBlock, facing, ring, chosenDhd) : null;
        }
        if (shape != null)
        {
            return StargateShapeRegistry.isEnabled(shape.getShapeName())
                ? StargateHelper.checkStargate(clickedBlock, facing, shape) : null;
        }
        WormholeXTreme.getThisPlugin().prettyLog(Level.FINEST, "Attempting to find any gate shapes!");
        return StargateHelper.checkNewStargate(clickedBlock, facing);
    }

    /**
     * A player who chose a ring with {@code /wormhole gate build} presses a DHD button: only that ring, and the DHD
     * type they chose, are searched for. The player is told why when nothing was found.
     */
    private static Stargate detectChosenRing(final Player player, final Block clickedBlock, final BlockFace facing,
        final RingShape ring, final String dhdType)
    {
        if (!WXPermissions.checkWXPermissions(player, PermissionType.BUILD))
        {
            player.sendMessage(ChatText.noPermission(player));
            return null;
        }
        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detectIn(player.getUniqueId(), clickedBlock, facing, ring,
            dhdType);
        if (outcome == DhdFirstDetection.Outcome.WAIT)
        {
            player.sendMessage(ChatText.error(Messages.get(player, "gate.design.dhd-wait")));
            return null;
        }
        if (outcome.ambiguity() != null)
        {
            player.sendMessage(ChatText.error(outcome.ambiguity()));
            return null;
        }
        if (outcome.gate() == null)
        {
            player.sendMessage(ChatText.error(Messages.get(player, "gate.design.ring-not-found",
                ChatText.name(ring.getShapeName()), ChatText.command("/wormhole gate complete " + Complete.CANCEL))));
            return null;
        }
        // Found: the build is done. Until now the choice is kept, so a press that waited or found nothing is
        // followed by one that searches for the same ring and DHD type.
        StargateManager.finishPlayerBuild(player);
        return outcome.gate();
    }

    /** What a version 3 attempt came to, and whether the player was already told why it failed. */
    private record Version3(Stargate gate, boolean told) {}

    private static Version3 tryVersion3(final Player player, final Block clickedBlock, final BlockFace facing)
    {
        if (V3ShapeRegistry.getRings().isEmpty())
        {
            return new Version3(null, false);
        }
        if (!com.wormhole_xtreme.wormhole.logic.DhdIntent.active(player.getUniqueId()))
        {
            // A completion is pending (the caller found it) but the request that lets a press search has lapsed. Say so
            // only if this click could have been on a version 3 DHD; a version 2 builder's mis-click gets the version 2
            // diagnostics, as it always did.
            if (!DhdFirstDetection.mightBeDhd(clickedBlock, facing))
            {
                return new Version3(null, false);
            }
            player.sendMessage(ChatText.error(Messages.get(player, "gate.design.complete-lapsed")));
            return new Version3(null, true);
        }
        if (!WXPermissions.checkWXPermissions(player, PermissionType.BUILD))
        {
            player.sendMessage(ChatText.noPermission(player));
            return new Version3(null, true);
        }
        final DhdFirstDetection.Outcome outcome = DhdFirstDetection.detect(player.getUniqueId(), clickedBlock, facing);
        if (outcome == DhdFirstDetection.Outcome.WAIT)
        {
            // Said only if this click could have been on a version 3 DHD: a version 2 builder's mis-click gets the
            // version 2 diagnostics, as it always did.
            if (!DhdFirstDetection.mightBeDhd(clickedBlock, facing))
            {
                return new Version3(null, false);
            }
            player.sendMessage(ChatText.error(Messages.get(player, "gate.design.dhd-wait")));
            return new Version3(null, true);
        }
        if (outcome.ambiguity() != null)
        {
            player.sendMessage(ChatText.error(outcome.ambiguity()));
            return new Version3(null, true);
        }
        final Stargate gate = outcome.gate();
        if (gate != null && !ShapePermissions.mayBuildDhd(player, gate.getDhdType()))
        {
            player.sendMessage(ChatText.noPermission(player));
            return new Version3(null, true);
        }
        return new Version3(gate, false);
    }

    /**
     * Tells the player their design is good and what to type next.
     *
     * <p>A sign-powered gate goes through the same {@code /wormhole complete} flow, so the
     * player can still give it a network and an IDC; the only difference is that its sign may
     * already carry the name, in which case the suggested command is filled in.
     */
    static void announceValidDesign(final Player player, final Stargate newGate)
    {
        if (!newGate.isGateSignPowered())
        {
            player.sendMessage(ChatText.info(Messages.get(player, "gate.design.valid")));
            player.sendMessage(completeHint(player, NAME_PLACEHOLDER));
            return;
        }
        player.sendMessage(ChatText.info(Messages.get(player, "gate.design.valid-sign")));
        final String signName = newGate.getGateName();
        player.sendMessage(completeHint(player, signName.isEmpty() ? NAME_PLACEHOLDER : signName));
    }

    /** What to type to finish a gate; {@code name} is the sign's own, or {@code <name>} to be filled in. */
    static String completeHint(final Player player, final String name)
    {
        return ChatText.info(Messages.get(player, "gate.design.complete-hint", ChatText.command(COMPLETE_COMMAND),
            ChatText.name(name), "[idc=IDC] [net=NET]"));
    }

    /** What finishes a gate a player has built. */
    private static final String COMPLETE_COMMAND = "/wormhole complete";

    /** What a hint shows where the player picks the gate's name. */
    private static final String NAME_PLACEHOLDER = "<name>";

    /** The facings tried when nothing says which way the gate is built. */
    private static final BlockFace[] ALL_FACINGS = {
        BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST,
        BlockFace.WEST, BlockFace.UP, BlockFace.DOWN };

    /**
     * Answers a click that an interactive {@code /wormhole complete} was waiting for.
     *
     * <p>{@code direction} is refined here from the clicked block's own orientation when
     * the caller did not supply one. That refinement stays local: the only caller passes
     * null, and the refresh below probes all four faces anyway when it has none.
     *
     * @return true if the click was spent on a pending completion
     */
    private static boolean handlePendingCompletion(final Player player, final Block clickedBlock,
                                                   final BlockFace direction)
    {
        final String[] pending = Complete.getPendingCompletion(player);
        if (pending == null)
        {
            return false;
        }
        try
        {
            Stargate found = detectAnyFacing(clickedBlock, resolveClickDirection(clickedBlock, direction));
            boolean told = false;
            if (found == null && resolveClickDirection(clickedBlock, direction) != null)
            {
                final Version3 v3 = tryVersion3(player, clickedBlock, resolveClickDirection(clickedBlock, direction));
                found = v3.gate();
                told = v3.told();
            }
            if (found == null && told)
            {
                return true;
            }
            if (found == null)
            {
                player.sendMessage(ChatText.error(Messages.get(player, "gate.design.none-clicked")));
                logDetectionDiagnostics(player, clickedBlock);
                return true;
            }
            completeDetectedGate(player, found, pending);
            Complete.removePendingCompletion(player);
        }
        catch (final RuntimeException e)
        {
            // This block completes a gate the player asked for, charges them, and messages
            // them. It used to log here and say nothing to the player, who was left clicking
            // a DHD that answered with silence.
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING,
                "Interactive /wormhole complete failed for " + player.getName(), e);
            player.sendMessage(ChatText.error(Messages.get(player, "gate.design.complete-failed")));
            Complete.removePendingCompletion(player);
        }
        return true;
    }

    /**
     * Looks for a gate at the clicked block, trying every facing if need be.
     *
     * <p>A malformed shape can throw out of detection. That is one facing's problem, so the
     * sweep notes it and carries on rather than giving up on the other five.
     */
    private static Stargate detectAnyFacing(final Block clickedBlock, final BlockFace first)
    {
        if (first != null)
        {
            final Stargate found = detectQuietly(clickedBlock, first);
            if (found != null)
            {
                return found;
            }
        }
        for (final BlockFace face : ALL_FACINGS)
        {
            final Stargate found = detectQuietly(clickedBlock, face);
            if (found != null)
            {
                return found;
            }
        }
        return null;
    }

    /** One detection attempt, where a malformed shape is a miss rather than a failure. */
    private static Stargate detectQuietly(final Block clickedBlock, final BlockFace face)
    {
        try
        {
            return StargateHelper.checkNewStargate(clickedBlock, face);
        }
        catch (final RuntimeException e)
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.FINE,
                "Shape detection failed for face " + face, e);
            return null;
        }
    }

    /** Registers the detected gate and completes it, charging for it if the server does. */
    private static void completeDetectedGate(final Player player, final Stargate found,
        final String[] pending)
    {
        // The name came first, with only a network to check it against; the shape is known now.
        if (!WXPermissions.checkBuildOf(player, found, pending[2]))
        {
            player.sendMessage(ChatText.noPermission(player));
            return;
        }
        if (RegionFlags.refusesBuild(player, found))
        {
            return;
        }
        StargateManager.addIncompleteStargate(player, found);
        Complete.completeAndCharge(player, pending[0], pending[1], pending[2],
            Messages.get(player, "gate.design.complete-failed-detected"), null);
    }

    /** Reports what is around the clicked block when detection found nothing. */
    private static void logDetectionDiagnostics(final Player player, final Block clickedBlock)
    {
        final WormholeXTreme plugin = WormholeXTreme.getThisPlugin();
        if ((plugin == null) || !plugin.isLoggable(Level.FINE))
        {
            return;
        }
        plugin.prettyLog(Level.FINE, "+/wormhole complete diag: running detailed detection diagnostics for player=" + player.getName());
        for (final BlockFace face : ALL_FACINGS)
        {
            try
            {
                final Block holding = clickedBlock.getRelative(WorldUtils.getInverseDirection(face));
                final Block below = holding.getRelative(BlockFace.DOWN);
                plugin.prettyLog(Level.FINE, "+/wormhole complete diag: face=" + face
                    + " holding=" + holding.getLocation() + " holdingType=" + holding.getType()
                    + " below=" + below.getLocation() + " belowType=" + below.getType());
            }
            catch (final RuntimeException ignore)
            {
                // diagnostics only
            }
        }
        plugin.prettyLog(Level.FINE, "+/wormhole complete diag: end diagnostics");
    }

    /**
     * Answers a click that {@code /wormhole gate regenerate} with no gate name (or
     * {@code /wormhole refresh}) was waiting for: regenerates the gate whose DHD was clicked.
     *
     * @return true if the click was spent on a pending regenerate
     */
    private static boolean handlePendingRefresh(final Player player, final Block clickedBlock,
                                                final BlockFace direction)
    {
        if (!Refresh.isPendingRefresh(player))
        {
            return false;
        }
        final boolean clearLiquid = Refresh.isPendingClearLiquid(player);
        Refresh.removePendingRefresh(player);
        RegenerateCommand.regenerateClicked(player, clickedBlock,
            direction, clearLiquid);
        return true;
    }

    /**
     * Handle gate activation switch.
     * 
     * @return true, if successful
     */
    static boolean handleGateActivationSwitch(final Stargate stargate, final Player player)
    {
        if (stargate.isGateActive() || stargate.isGateLightsActive())
        {
            return closeOrDeactivate(stargate, player);
        }
        // Shutting a gate down stays allowed; only opening one is a region's to refuse.
        if (RegionFlags.refusesUse(player, stargate))
        {
            return false;
        }
        if (stargate.isGateSignPowered())
        {
            return dialFromSign(stargate, player);
        }
        return activateForDialling(stargate, player);
    }

    /**
     * Puts an open or lit gate back to rest.
     *
     * <p>Three cases, in the order they are worth trying: an open wormhole is closed, a gate
     * this player activated is deactivated, and a gate left lit by somebody else is
     * force-cleared. The last exists because an activation mapping can outlive the player it
     * belongs to -- they log out, or the mapping is lost -- and without it the gate would stay
     * lit with no way for anyone to put it out.
     *
     * <p>With {@code destination-shutdown} on, an open gate a wormhole arrives at is closed from
     * its dialling end first.
     *
     * @param stargate
     *            the gate that is open or lit
     * @param player
     *            the player working the switch
     * @return true if the gate was acted on
     */
    static boolean closeOrDeactivate(final Stargate stargate, final Player player)
    {
        if (stargate.getGateTarget() != null)
        {
            //Shutdown stargate
            stargate.shutdownStargate(true, StargateShutdownEvent.Reason.MANUAL);
            player.sendMessage(ChatText.info(Messages.get(player, "common.gate-shutdown")));
            return true;
        }

        // Ahead of the removal below, which would drop the player's activation of some other gate.
        if (stargate.isGateActive() && shutFromDestination(stargate, player))
        {
            return true;
        }

        final Stargate s2 = StargateManager.removeActivatedStargate(player);
        if ((s2 != null) && (stargate.getGateId() == s2.getGateId()))
        {
            clearActivation(stargate);
            player.sendMessage(ChatText.info(Messages.get(player, "common.gate-deactivated")));
            return true;
        }

        if (stargate.isGateLightsActive() && !stargate.isGateActive())
        {
            // The gate is cleared whatever happens from here, so this arm is always a success.
            forceClearStaleActivation(stargate, player);
            return true;
        }

        player.sendMessage(ChatText.error(Messages.get(player, "common.gate-remote-active")));
        return false;
    }

    /**
     * Closes the wormhole arriving at this gate from its dialling end, when the server allows it.
     *
     * <p>Shutting the dialling gate closes both ends through the path its own lever takes.
     *
     * @param destination
     *            the open gate the wormhole arrives at
     * @param player
     *            the player working its lever
     * @return true if a wormhole was closed
     */
    static boolean shutFromDestination(final Stargate destination, final Player player)
    {
        if (!ConfigManager.isDestinationShutdown())
        {
            return false;
        }
        final Stargate source = StargateManager.findIncomingSource(destination);
        if (source == null)
        {
            return false;
        }
        source.shutdownStargate(true, StargateShutdownEvent.Reason.MANUAL);
        player.sendMessage(ChatText.info(Messages.get(player, "common.gate-shutdown")));
        try
        {
            tellFarEnd(source, player);
        }
        catch (final RuntimeException e)
        {
            // Best effort: the wormhole is already closed, and a lost notice must not undo that.
            WormholeXTreme.getThisPlugin().prettyLog(Level.WARNING,
                "Could not tell players at " + source.getGateName() + " the far end closed it", e);
        }
        return true;
    }

    /**
     * Tells the players standing at the dialling gate that the far end closed the wormhole.
     *
     * @param source
     *            the dialling gate
     * @param closer
     *            the player who closed it, already told, so never told twice
     */
    static void tellFarEnd(final Stargate source, final Player closer)
    {
        final World world = source.getGateWorld();
        final Location at = source.getGatePlayerTeleportLocation();
        if ((world == null) || (at == null))
        {
            return;
        }
        world.getPlayers().stream()
            .filter(p -> (p != closer) && world.equals(p.getWorld())
                && (p.getLocation().toVector().distanceSquared(at.toVector())
                    <= (FAR_END_NOTICE_RADIUS * FAR_END_NOTICE_RADIUS)))
            .forEach(p -> p.sendMessage(ChatText.info(Messages.get(p, "common.far-end-closed"))));
    }

    /**
     * Stops a gate's activation timer and puts its lever and lights out.
     *
     * <p>The four calls have to go together and in this order: the timer would otherwise fire
     * against a gate that is already dark, and the lever reads {@code isGateActive} to decide
     * which way to throw, so clearing the flag before touching it is what makes it go down.
     *
     * @param stargate
     *            the gate to clear
     */
    static void clearActivation(final Stargate stargate)
    {
        stargate.stopActivationTimer();
        stargate.setGateActive(false);
        stargate.toggleDialLeverState(false);
        stargate.lightStargate(false);
    }

    /**
     * Clears a gate left lit by an activation that no longer has a player behind it.
     *
     * <p>Both people are told, when there is somebody to tell: whoever pressed the button
     * learns whose activation they cleared, and the original activator learns their pending
     * activation is gone rather than finding the gate mysteriously dark later.
     *
     * @param stargate
     *            the lit gate
     * @param player
     *            the player clearing it
     */
    static void forceClearStaleActivation(final Stargate stargate, final Player player)
    {
        // Stop timers and clear visual state. Deliberately before the activator lookup, which
        // is only needed to write the messages below: removeActivatorForStargate tolerates a
        // null gate and returns null, so calling it first says nothing about whether the gate
        // exists and leaves every dereference after it looking unguarded. Clearing first is
        // the dereference that settles it. The two do not interact -- one touches timers,
        // lever and lights, the other only the activated-gate map -- so the order is free.
        clearActivation(stargate);
        // Attempt to force-clear stale activation mapping so gate can be deactivated.
        final Player activator = StargateManager.removeActivatorForStargate(stargate);

        if (activator == null)
        {
            player.sendMessage(ChatText.info(Messages.get(player, "gate.activate.deactivated")));
            return;
        }

        try
        {
            player.sendMessage(ChatText.info(Messages.get(player, "gate.activate.deactivated-by",
                ChatText.name(activator.getName()))));
            if (activator.isOnline())
            {
                activator.sendMessage(ChatText.info(Messages.get(activator, "gate.activate.cleared-by",
                    ChatText.name(player.getName()))));
            }
        }
        catch (final Exception e)
        {
            player.sendMessage(ChatText.info(Messages.get(player, "gate.activate.deactivated")));
        }
    }

    /**
     * Dials a closed sign gate to whatever its sign is showing.
     *
     * @param stargate
     *            the closed sign-powered gate
     * @param player
     *            the player working the switch
     * @return true if the gates connected
     */
    static boolean dialFromSign(final Stargate stargate, final Player player)
    {
        final boolean isOwnerInner = player.isOp() || stargate.isOwner(player);
        if (!isOwnerInner && !WXPermissions.checkWXPermissions(player, stargate, PermissionType.SIGN))
        {
            final String msg = "Permission denied for sign usage: player='" + player.getName() + "' gate='" + stargate.getGateName() + "' owner='" + stargate.getGateOwner() + "'";
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO, msg);
            player.sendMessage(ChatText.noPermission(player));
            return false;
        }

        // Asked whenever there is no destination object, not just when the sign object is
        // missing: after a load a gate can have both its sign and its saved index and still no
        // destination, which is exactly the case that left the first press after a restart
        // dialling nothing. Resolving is immediate and does not advance the selection, so the
        // gate dials what the sign has been showing all along.
        if ((stargate.getGateDialSignTarget() == null) && (stargate.getGateDialSignBlock() != null))
        {
            stargate.refreshDialSignTarget();
        }

        final Stargate target = stargate.getGateDialSignTarget();
        if (target == null)
        {
            player.sendMessage(ChatText.error(Messages.get(player, "common.target-invalid")));
            return false;
        }
        if (StargateRestrictions.isCrossWorldRefused(stargate.getGateWorld(), target.getGateWorld()))
        {
            player.sendMessage(ChatText.error(Messages.get(player, "common.cross-world-disabled")));
            return false;
        }

        if (stargate.dialStargate(target, false))
        {
            player.sendMessage(ChatText.info(Messages.get(player, "gate.activate.connected")));
            return true;
        }
        player.sendMessage(ChatText.error(Messages.get(player, "common.gate-remote-active")));
        return false;
    }

    /**
     * Lights a closed dial gate and waits for the player to name a destination.
     *
     * @param stargate
     *            the closed gate
     * @param player
     *            the player activating it
     * @return true, always
     */
    static boolean activateForDialling(final Stargate stargate, final Player player)
    {
        //Activate Stargate
        player.sendMessage(ChatText.info(Messages.get(player, "common.gate-activated")));
        player.sendMessage(ChatText.info(Messages.get(player, "gate.activate.chevrons-locked")));
        player.sendMessage(ChatText.info(Messages.get(player, "gate.activate.type-to-dial",
            ChatText.usageBody("/dial <gate> [idc]"))));
        StargateManager.addActivatedStargate(player, stargate);
        stargate.startActivationTimer(player);
        stargate.lightAllChevrons();
        return true;
    }

    /**
     * Handle player interact event.
     * 
     * @return true, if successful
     */
    static boolean handlePlayerInteractEvent(final PlayerInteractEvent event)
    {
        final Block clickedBlock = event.getClickedBlock();
        final Player player = event.getPlayer();

        if ((clickedBlock != null) && (MaterialUtils.isButton(clickedBlock.getType()) || (clickedBlock.getType() == Material.LEVER)))
        {
            logActivatorClick(player, clickedBlock);
            if (buttonLeverHit(player, clickedBlock, null))
            {
                return true;
            }
        }
        else if ((clickedBlock != null) && (MaterialUtils.isWallSign(clickedBlock.getType())))
        {
            final Stargate stargate = StargateManager.getGateFromBlock(clickedBlock);
            if (stargate != null)
            {
                if (WXPermissions.checkWXPermissions(player, stargate, PermissionType.SIGN)
                    || player.isOp() || stargate.isOwner(player))
                {
                    // Right-click advances forward; left-click goes backward.
                    final boolean forward = (event.getAction() == Action.RIGHT_CLICK_BLOCK);
                    stargate.tryClickTeleportSign(clickedBlock, player, forward);
                }
                else
                {
                    player.sendMessage(ChatText.noPermission(player));
                }
                // Always cancel the interact event for a registered gate sign block
                // so the sign editor never opens regardless of tryClickTeleportSign outcome.
                return true;
            }
        }
        return false;
    }

    /**
     * Says a possible dial block was clicked, if anybody is listening.
     *
     * <p>Its own method rather than a guard inline: the guard is a branch, and the method it
     * would have sat in is already at the cognitive-complexity threshold. Worth guarding at all
     * because {@code getLocation()} allocates, and this line was built on every button and
     * lever click whatever the server was logging at.
     *
     * @param player
     *            whoever clicked
     * @param clickedBlock
     *            the button or lever they clicked
     */
    private static void logActivatorClick(final Player player, final Block clickedBlock)
    {
        final WormholeXTreme plugin = WormholeXTreme.getThisPlugin();
        if ((plugin == null) || !plugin.isLoggable(Level.FINE))
        {
            return;
        }
        plugin.prettyLog(Level.FINE, "PlayerInteract: " + player.getName()
            + " clicked potential activator at " + clickedBlock.getLocation()
            + " type=" + clickedBlock.getType());
    }

    /** Faces probed when a candidate dial block does not report its own orientation. */
    private static final BlockFace[] PROBE_FACES = { BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST,
        BlockFace.WEST, BlockFace.UP, BlockFace.DOWN };

    /**
     * Checks whether a block could be the dial device of an as-yet-unregistered gate.
     *
     * <p>A DHD is always something a player can click: a button, which the plugin swaps
     * for a lever on first activation, or a lever already.
     *
     * @param block
     *            the candidate
     * @return true if it could be a dial block
     */
    private static boolean isPossibleDialBlock(final Block block)
    {
        if (block == null)
        {
            return false;
        }
        final Material type = block.getType();
        return type == Material.LEVER || MaterialUtils.isButton(type);
    }

    /**
     * Looks for a complete but unregistered gate whose dial block sits next to the block
     * the player actually clicked.
     *
     * <p>This exists because a player can click the frame beside their lever rather than
     * the lever itself. It used to brute-force the problem: 26 surrounding blocks against
     * 6 faces each, so 156 full detection calls per click, every one of them running a
     * geometry check against every registered shape. That fires on any click on a
     * directional block — a lever, a button, stairs, a furnace, a sign — so on a busy
     * server it ran constantly and almost always found nothing.
     *
     * <p>It is now filtered on two cheap facts before any geometry work happens. A
     * candidate must look like a dial block, and the block it is mounted on must be a
     * frame material some shape or palette actually uses. A candidate that reports its own
     * orientation is probed on that face alone rather than all six. In the overwhelmingly
     * common case — a click near no gate at all — this does a couple of dozen block reads
     * and no shape scans whatsoever.
     *
     * @param clickedBlock
     *            the block the player clicked
     * @param player
     *            the clicking player
     * @return true if a candidate gate was found and the player was told about it
     */
    static boolean findGateFromNearbyDial(final Block clickedBlock, final Player player)
    {
        for (final Block candidate : blocksAround(clickedBlock))
        {
            if (!isPossibleDialBlock(candidate))
            {
                continue;
            }
            final Stargate nearbyGate = unregisteredGateAt(candidate);
            if (nearbyGate != null)
            {
                announceNearbyGate(nearbyGate, candidate, player);
                return true;
            }
        }
        return false;
    }

    /**
     * The 26 blocks touching this one, the block itself excluded.
     *
     * <p>The caller has already tried the clicked block directly, so probing it again would
     * report a gate the direct path just declined to report.
     *
     * @param clickedBlock
     *            the block at the centre
     * @return its neighbours
     */
    private static List<Block> blocksAround(final Block clickedBlock)
    {
        final World world = clickedBlock.getWorld();
        final List<Block> out = new ArrayList<>(26);
        for (int dx = -1; dx <= 1; dx++)
        {
            for (int dy = -1; dy <= 1; dy++)
            {
                for (int dz = -1; dz <= 1; dz++)
                {
                    if (dx == 0 && dy == 0 && dz == 0)
                    {
                        continue;
                    }
                    out.add(world.getBlockAt(clickedBlock.getX() + dx,
                        clickedBlock.getY() + dy, clickedBlock.getZ() + dz));
                }
            }
        }
        return out;
    }

    /**
     * The complete but unregistered gate this candidate dial belongs to, if there is one.
     *
     * <p>Already-registered gates are skipped: otherwise placing a lever anywhere near a
     * finished gate would prompt the player to complete a gate that already exists.
     *
     * @param candidate
     *            a block that could be a dial
     * @return the gate, or null
     */
    private static Stargate unregisteredGateAt(final Block candidate)
    {
        for (final BlockFace face : probeFaces(candidate))
        {
            final Stargate found = unregisteredGateFacing(candidate, face);
            if (found != null)
            {
                return found;
            }
        }
        return null;
    }

    /**
     * The unregistered gate this block would be the dial of, looking one way.
     *
     * <p>Three separate reasons for there to be nothing here: the block behind is not frame
     * material so no shape can match; no shape matches anyway; or a shape matches but its
     * dial already belongs to a gate that is registered, which makes this a known gate rather
     * than a found one.
     *
     * @param candidate
     *            a block that could be a dial
     * @param face
     *            the direction to look
     * @return the gate, or null
     */
    private static Stargate unregisteredGateFacing(final Block candidate, final BlockFace face)
    {
        final Block holder = candidate.getRelative(WorldUtils.getInverseDirection(face));
        if (!StargateHelper.isPossibleGateFrameMaterial(holder.getType()))
        {
            return null;
        }
        final Stargate nearbyGate = StargateHelper.checkNewStargate(candidate, face);
        if (nearbyGate == null)
        {
            return null;
        }
        final Block nearbyDial = nearbyGate.getGateDialLeverBlock();
        if ((nearbyDial != null) && (StargateManager.getGateFromBlock(nearbyDial) != null))
        {
            return null;
        }
        return nearbyGate;
    }

    /**
     * Gets the faces worth probing for a candidate dial block: the one it actually faces
     * when it reports an orientation, otherwise all six.
     *
     * @param candidate
     *            the candidate dial block
     */
    private static BlockFace[] probeFaces(final Block candidate)
    {
        final BlockData data = candidate.getBlockData();
        if (data instanceof Directional directional)
        {
            return new BlockFace[] { directional.getFacing() };
        }
        return PROBE_FACES;
    }

    /**
     * Registers a detected-but-unnamed gate against the player and tells them how to
     * finish it, or explains why they may not.
     *
     * @param nearbyGate
     *            the detected gate
     * @param candidate
     *            the dial block it was detected from, for the denial log line
     * @param player
     *            the clicking player
     */
    private static void announceNearbyGate(final Stargate nearbyGate, final Block candidate, final Player player)
    {
        if (WXPermissions.checkWXPermissions(player, nearbyGate, PermissionType.BUILD))
        {
            if (RegionFlags.refusesBuild(player, nearbyGate))
            {
                return;
            }
            final String tooClose = GateSpacing.refusal(player, nearbyGate);
            if (tooClose != null)
            {
                player.sendMessage(ChatText.error(tooClose));
                return;
            }
            final String overQuota = GateQuota.refusal(player);
            if (overQuota != null)
            {
                player.sendMessage(ChatText.error(overQuota));
                return;
            }
            StargateManager.addIncompleteStargate(player, nearbyGate);
            player.sendMessage(ChatText.info(Messages.get(player, "gate.design.nearby",
                ChatText.command(COMPLETE_COMMAND), ChatText.name(NAME_PLACEHOLDER))));
        }
        else
        {
            WormholeXTreme.getThisPlugin().prettyLog(Level.INFO,
                "Permission denied on nearby/gate-detection: player='" + player.getName()
                + "' nearbyBlock='" + candidate.getLocation().toString() + "'");
            player.sendMessage(ChatText.noPermission(player));
        }
    }
}
