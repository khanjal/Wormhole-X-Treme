package com.wormhole_xtreme.wormhole.permissions;

import java.util.Collection;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;

import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;

/**
 * The permission nodes for each gate shape, {@code wormhole.build.<shape>} and
 * {@code wormhole.use.<shape>} (#631).
 *
 * <p>{@code wormhole.build} stays the wildcard: a player holding it builds every shape, as before.
 * A server that wants a rank to build only the small shape leaves {@code wormhole.build} off that
 * rank and gives it {@code wormhole.build.standard}. The node is the shape's name, lower case, with
 * every character that is not a letter, a digit or an underscore made an underscore.
 *
 * <p>The use node narrows instead: everyone holds it unless it is set false, and it is wanted on
 * top of {@code wormhole.use.sign} or {@code wormhole.use.dialer} wherever those are asked of a
 * gate of that shape: dialling, its levers, its sign and, with wormhole-use-is-teleport, entering it.
 */
public final class ShapePermissions
{
    /** What a shape's build node begins with. */
    static final String BUILD_PREFIX = "wormhole.build.";

    /** What a shape's use node begins with. */
    static final String USE_PREFIX = "wormhole.use.";

    /**
     * Words after {@code wormhole.build.} that are nodes already: a shape called "Preview" would
     * otherwise be built by anybody who may preview. Such a shape has no node of its own.
     */
    private static final Set<String> TAKEN = Set.of("preview", "mindistance");

    /** What a DHD type's build node begins with: {@code wormhole.build-dhd.<type>} (plan #46, decision 10). A dash, not a dot: a shape's node word has no dash, so no shape's name can ever reach this prefix, and a server's own shape called "dhd" keeps its {@code wormhole.build.dhd}. */
    static final String DHD_PREFIX = "wormhole.build-dhd.";

    /** As {@link #TAKEN}, after {@code wormhole.use.}. */
    private static final Set<String> TAKEN_USE = Set.of("sign", "dialer", "compass");

    /** Static helpers only. */
    private ShapePermissions()
    {
    }

    /**
     * The node that lets a player build a shape.
     *
     * @param shapeName
     *            the shape's declared name
     * @return its node, or null if the name leaves nothing to name one by, or the word is taken
     */
    public static String buildNode(final String shapeName)
    {
        return node(BUILD_PREFIX, TAKEN, shapeName);
    }

    /**
     * The node a player needs to use a gate of a shape.
     *
     * @param shapeName
     *            the shape's declared name
     * @return its node, or null if the name leaves nothing to name one by, or the word is taken
     */
    public static String useNode(final String shapeName)
    {
        return node(USE_PREFIX, TAKEN_USE, shapeName);
    }

    /**
     * The node that lets a player build with a DHD type.
     *
     * @param dhdType
     *            the type's declared name
     * @return its node, or null if the name leaves nothing to name one by
     */
    public static String dhdBuildNode(final String dhdType)
    {
        return node(DHD_PREFIX, Set.of(), dhdType);
    }

    /**
     * Whether a player may build with a DHD type: yes unless its node is set false, so a server that
     * does nothing loses nothing. A server that used to withhold {@code wormhole.build.standardsigndial}
     * to restrict sign gates sets {@code wormhole.build-dhd.sign} false instead.
     *
     * @param player
     *            who is building
     * @param dhdType
     *            the type's name
     * @return false only if the type's node is set and not held
     */
    public static boolean mayBuildDhd(final Player player, final String dhdType)
    {
        final String node = dhdBuildNode(dhdType);
        return (node == null) || !player.isPermissionSet(node) || player.hasPermission(node);
    }

    /**
     * Declares the nodes of each DHD type to the server, everyone holding them by default.
     *
     * @param dhdTypes
     *            the types now loaded
     */
    public static void declareDhdTypes(final Collection<String> dhdTypes)
    {
        final PluginManager manager = Optional.ofNullable(Bukkit.getServer()).map(Server::getPluginManager).orElse(null);
        if (manager == null)
        {
            return;
        }
        for (final String type : dhdTypes)
        {
            declareOne(manager, dhdBuildNode(type), "Allow building a gate with a " + type + " DHD.", PermissionDefault.TRUE);
        }
    }

    /** A shape's name made safe after a prefix, or null as {@link #buildNode} says. */
    private static String node(final String prefix, final Set<String> taken, final String shapeName)
    {
        if (shapeName == null)
        {
            return null;
        }
        final String word = shapeName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        return (word.replace("_", "").isEmpty() || taken.contains(word)) ? null : (prefix + word);
    }

    /**
     * Whether a player may use a gate of this shape: yes unless its use node is set false.
     *
     * @param player
     *            who is using it
     * @param gate
     *            the gate used, or null where none is involved, as for a mirror
     * @return false only if the shape's node is set and not held
     */
    static boolean mayUse(final Player player, final Stargate gate)
    {
        if ((gate == null) || (gate.getGateShape() == null))
        {
            return true;
        }
        final String node = useNode(nodeNameOf(gate));
        // Not hasPermission alone: a node the server never declared defaults to op.
        return (node == null) || !player.isPermissionSet(node) || player.hasPermission(node);
    }

    /**
     * Whether a player's own node for the gate's shape lets them build it.
     *
     * @param player
     *            who is building
     * @param gate
     *            the gate found, or null if none is known yet, as when a gate is named before its
     *            frame is clicked: then any shape's node will do, and the shape is checked once
     *            the frame is found
     * @return true if they hold the shape's node
     */
    static boolean mayBuild(final Player player, final Stargate gate)
    {
        if (gate == null)
        {
            return holdsAny(player);
        }
        if (gate.getGateShape() == null)
        {
            return false;
        }
        final String node = buildNode(nodeNameOf(gate));
        return (node != null) && player.hasPermission(node);
    }

    /**
     * The name a gate's shape nodes are made from. A ring with a sign DHD is what 1.14 called {@code StandardSignDial}
     * (and so on), and who may build or use one must not change with the upgrade, so through 2.x it keeps checking that
     * old name's nodes, whichever of the old file or the new pair the gate came from.
     */
    private static String nodeNameOf(final Stargate gate)
    {
        final String shapeName = gate.getGateShape().getShapeName();
        if (!(gate.getGateShape() instanceof com.wormhole_xtreme.wormhole.model.RingShape))
        {
            return shapeName;
        }
        final String stored = gate.getStoredDhdType();
        if ((stored == null) || stored.isEmpty())
        {
            // No DHD type on file, as for a gate the legacy importer recorded under the plain ring name: in 1.14 that
            // checked the ring's node whatever the sign flag said, and the type inferred from it must not change that.
            return shapeName;
        }
        return com.wormhole_xtreme.wormhole.model.ShapeAliases.nameFor(shapeName, stored).orElse(shapeName);
    }

    /** Whether a player holds the node of any shape loaded. */
    private static boolean holdsAny(final Player player)
    {
        return java.util.stream.Stream.of(StargateShapeRegistry.getStargateShapes().keySet().stream(),
                com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.getRings().keySet().stream(),
                com.wormhole_xtreme.wormhole.model.ShapeAliases.names().stream()).flatMap(s -> s)
            .map(ShapePermissions::buildNode)
            .anyMatch(node -> (node != null) && player.hasPermission(node));
    }

    /**
     * Declares the nodes of each shape to the server, so a permissions plugin can list and
     * complete them. Operators have the build nodes by default, as they have {@code wormhole.build};
     * everyone has the use nodes.
     *
     * @param shapeNames
     *            the shapes now loaded
     */
    public static void declare(final Collection<String> shapeNames)
    {
        // None before the server exists (a test, or startup order): then there is nothing to declare to.
        final PluginManager manager = Optional.ofNullable(Bukkit.getServer()).map(Server::getPluginManager).orElse(null);
        if (manager == null)
        {
            return;
        }
        // The old paired names too, with their 1.14 defaults: their nodes are still checked through 2.x.
        final java.util.Set<String> names = new java.util.LinkedHashSet<>(shapeNames);
        names.addAll(com.wormhole_xtreme.wormhole.model.ShapeAliases.names());
        for (final String name : names)
        {
            declareOne(manager, buildNode(name), "Allow building a " + name + " gate.", PermissionDefault.OP);
            declareOne(manager, useNode(name), "Allow using a " + name + " gate.", PermissionDefault.TRUE);
        }
    }

    /** Declares one node unless it is null or declared already. */
    private static void declareOne(final PluginManager manager, final String node, final String description,
        final PermissionDefault byDefault)
    {
        try
        {
            if ((node != null) && (manager.getPermission(node) == null))
            {
                manager.addPermission(new Permission(node, description, byDefault));
            }
        }
        catch (final RuntimeException refused)
        {
            // A node that is not declared still works; it is only not listed. Loading shapes goes on.
            WormholeXTreme.getThisPlugin().prettyLog(Level.FINE, "Could not declare " + node, refused);
        }
    }
}
