package com.wormhole_xtreme.wormhole.permissions;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;
import com.wormhole_xtreme.wormhole.model.Stargate;
import com.wormhole_xtreme.wormhole.model.StargateShape;
import com.wormhole_xtreme.wormhole.model.StargateShapeRegistry;
import com.wormhole_xtreme.wormhole.permissions.WXPermissions.PermissionType;

/**
 * {@code wormhole.build.<shape>}: building a gate of one shape without holding {@code wormhole.build} (#631).
 */
class ShapePermissionsTest
{
    private static final String OWNER = "00000000-0000-0000-0000-000000000001";

    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(mock(WormholeXTreme.class));
    }

    @AfterEach
    void tearDown() throws Exception
    {
        PluginTestSupport.forgetAllGates();
        PluginTestSupport.remove();
        StargateShapeRegistry.getStargateShapes().remove("Standard");
        StargateShapeRegistry.getStargateShapes().remove("Grand");
    }

    /** Loads a shape of that name, as the registry holds them. */
    private static void load(final String name)
    {
        final StargateShape shape = new StargateShape();
        shape.setShapeName(name);
        StargateShapeRegistry.getStargateShapes().put(name, shape);
    }

    private static Player playerWith(final String... nodes)
    {
        final Player p = mock(Player.class);
        when(p.getName()).thenReturn("visitor");
        when(p.isOp()).thenReturn(false);
        when(p.getUniqueId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-0000000000ff"));
        when(p.hasPermission(anyString())).thenReturn(false);
        for (final String node : nodes)
        {
            when(p.hasPermission(node)).thenReturn(true);
        }
        return p;
    }

    /** A gate of the shape of that name, owned by somebody else, as one found by detection is not yet owned by the builder. */
    private static Stargate gateOf(final String shapeName)
    {
        final StargateShape shape = new StargateShape();
        shape.setShapeName(shapeName);
        final Stargate gate = new Stargate();
        gate.setGateName("far");
        gate.setGateOwner(OWNER);
        gate.setGateShape(shape);
        return gate;
    }

    /** A ring called that, with a DHD type, as a 1.14 StandardSignDial loads. */
    private static Stargate ringGate(final String ring, final String dhdType)
    {
        final com.wormhole_xtreme.wormhole.model.RingShape shape = mock(com.wormhole_xtreme.wormhole.model.RingShape.class);
        when(shape.getShapeName()).thenReturn(ring);
        final Stargate gate = new Stargate();
        gate.setGateName("far");
        gate.setGateOwner(OWNER);
        gate.setGateShape(shape);
        gate.setDhdType(dhdType);
        return gate;
    }

    private static Player withheld(final String node)
    {
        final Player p = playerWith();
        when(p.isPermissionSet(node)).thenReturn(true);
        return p;
    }

    @Test
    void aSignGateOnTheStandardRingIsUsedUnderTheOldNamesNodeNotTheRings()
    {
        final Stargate sign = ringGate("Standard", "Sign");

        assertFalse(ShapePermissions.mayUse(withheld("wormhole.use.standardsigndial"), sign),
            "a rank refused StandardSignDial in 1.14 is still refused");
        assertTrue(ShapePermissions.mayUse(withheld("wormhole.use.standard"), sign),
            "and one refused only Standard could use it then, and can now");
        assertFalse(ShapePermissions.mayUse(withheld("wormhole.use.standard"), ringGate("Standard", "Plain")));
    }

    @Test
    void aRingGateWithNoStoredDhdTypeKeepsCheckingTheRingsNodeEvenIfSignPowered()
    {
        final Stargate legacy = ringGate("Standard", null);
        legacy.setGateSignPowered(true);

        assertFalse(ShapePermissions.mayUse(withheld("wormhole.use.standard"), legacy));
        assertTrue(ShapePermissions.mayUse(withheld("wormhole.use.standardsigndial"), legacy));
        assertTrue(ShapePermissions.mayBuild(playerWith("wormhole.build.standard"), legacy));
    }

    @Test
    void aSignGateOnTheStandardRingIsBuiltUnderTheOldNamesNodeAsIn114()
    {
        assertTrue(ShapePermissions.mayBuild(playerWith("wormhole.build.standardsigndial"), ringGate("Standard", "Sign")));
        assertFalse(ShapePermissions.mayBuild(playerWith("wormhole.build.standard"), ringGate("Standard", "Sign")),
            "the ring's node never built a sign gate");
        assertTrue(ShapePermissions.mayBuild(playerWith("wormhole.build.standard"), ringGate("Standard", "Plain")));
        assertFalse(ShapePermissions.mayBuild(playerWith("wormhole.build.standardsigndial"), ringGate("Standard", "Plain")));
    }

    @Test
    void horizontalSignGatesKeepTheirOldNodesToo()
    {
        assertTrue(ShapePermissions.mayBuild(playerWith("wormhole.build.horizontalsigndial"), ringGate("Horizontal", "Sign")));
        assertFalse(ShapePermissions.mayUse(withheld("wormhole.use.horizontalsigndial"), ringGate("Horizontal", "Sign")));
    }

    @Test
    void aRankHoldingOnlyAnOldSignNodeMayStartABuildBeforeAnyGateIsFound()
    {
        assertTrue(ShapePermissions.mayBuild(playerWith("wormhole.build.standardsigndial"), null));
    }

    /** The node is the shape's name in lower case, with anything but a letter, digit or underscore made an underscore. */
    @Test
    void aShapesNodeIsItsNameMadeSafe()
    {
        assertEquals("wormhole.build.standard", ShapePermissions.buildNode("Standard"));
        assertEquals("wormhole.build.grand_gate", ShapePermissions.buildNode("Grand Gate"));
        assertEquals("wormhole.build.my_shape_2", ShapePermissions.buildNode("My-Shape.2"));
        assertEquals("wormhole.build.__a", ShapePermissions.buildNode("é-A"), "everything outside a-z0-9_ becomes an underscore");
    }

    /** A name with nothing to name a node by gets none, and a word that is a node already is not given away. */
    @Test
    void aNameThatLeavesNothingOrIsTakenHasNoNode()
    {
        assertNull(ShapePermissions.buildNode(null));
        assertNull(ShapePermissions.buildNode(""));
        assertNull(ShapePermissions.buildNode("---"), "nothing but underscores would be one node for many shapes");
        assertNull(ShapePermissions.buildNode("Preview"), "wormhole.build.preview is the preview node");
        assertNull(ShapePermissions.buildNode("MinDistance"), "wormhole.build.mindistance is a node's start");
    }

    /** The wildcard: wormhole.build builds every shape, as before. */
    @Test
    void wormholeBuildStillBuildsEveryShape()
    {
        assertTrue(WXPermissions.checkWXPermissions(playerWith("wormhole.build"), gateOf("Grand"), PermissionType.BUILD));
    }

    /** The point: the shape's own node builds that shape without the wildcard. */
    @Test
    void aShapesOwnNodeBuildsThatShape()
    {
        assertTrue(WXPermissions.checkWXPermissions(playerWith("wormhole.build.standard"), gateOf("Standard"),
            PermissionType.BUILD));
    }

    /** And only that shape: the small shape's node is not the large one's. */
    @Test
    void aShapesNodeDoesNotBuildAnotherShape()
    {
        assertFalse(WXPermissions.checkWXPermissions(playerWith("wormhole.build.standard"), gateOf("Grand"),
            PermissionType.BUILD), "the Standard node says nothing about Grand");
    }

    /** A shape's name made safe reaches its node: the check reads the same word the declaration does. */
    @Test
    void theCheckUsesTheSafeNameOfTheShape()
    {
        assertTrue(WXPermissions.checkWXPermissions(playerWith("wormhole.build.grand_gate"), gateOf("Grand Gate"),
            PermissionType.BUILD));
    }

    /** The shape node is not admission to a private network: the network's build node is still wanted. */
    @Test
    void aShapeNodeStillNeedsTheNetworksBuildNode()
    {
        final Stargate gate = gateOf("Standard");
        gate.setGateNetwork(com.wormhole_xtreme.wormhole.model.StargateManager.addStargateNetwork("secret"));

        assertFalse(WXPermissions.checkWXPermissions(playerWith("wormhole.build.standard"), gate, PermissionType.BUILD));
        assertTrue(WXPermissions.checkWXPermissions(playerWith("wormhole.build.standard", "wormhole.network.build.secret"),
            gate, PermissionType.BUILD));
    }

    /** A gate with no shape known (a check before detection) is not opened by any shape node. */
    @Test
    void aGateWithNoShapeIsNotOpenedByAShapeNode()
    {
        final Stargate gate = new Stargate();
        gate.setGateOwner(OWNER);
        gate.setGateShape(null);

        assertFalse(WXPermissions.checkWXPermissions(playerWith("wormhole.build.standard"), gate, PermissionType.BUILD));
    }

    /**
     * Naming a gate before its frame is clicked is checked against the network alone, and a shape's node passes it (#631).
     *
     * <p>{@code /wormhole complete} has no gate yet at that point. Refusing a player who holds only
     * {@code wormhole.build.standard} there let them click the frame and then never finish the gate.
     */
    @Test
    void aShapeNodeOpensTheNetworkOnlyCheckBeforeAGateIsKnown()
    {
        load("Standard");

        assertTrue(WXPermissions.checkWXPermissions(playerWith("wormhole.build.standard"), "", PermissionType.BUILD));
        assertFalse(WXPermissions.checkWXPermissions(playerWith("wormhole.build.grand"), "", PermissionType.BUILD),
            "a node for a shape that is not loaded is not one to build with");
        assertFalse(WXPermissions.checkWXPermissions(playerWith(), "", PermissionType.BUILD));
    }

    /**
     * No network typed means the Public one (#631).
     *
     * <p>{@code /wormhole complete <name>} without {@code net=} passes an empty network, which was
     * read as a network called "" and needed {@code wormhole.network.build.}: a player holding
     * plain {@code wormhole.build} was refused unless they typed {@code net=Public}.
     */
    @Test
    void anEmptyNetworkIsThePublicOne()
    {
        assertTrue(WXPermissions.checkWXPermissions(playerWith("wormhole.build"), "", PermissionType.BUILD));
        assertTrue(WXPermissions.checkWXPermissions(playerWith("wormhole.build"), "  ", PermissionType.BUILD));
        assertFalse(WXPermissions.checkWXPermissions(playerWith("wormhole.build"), "secret", PermissionType.BUILD),
            "a network that is named still wants its own node");
    }

    /** Once the frame is found the shape is held to its own node, and the network to its build node. */
    @Test
    void theShapeIsCheckedOnceTheFrameIsFound()
    {
        load("Standard");
        load("Grand");

        assertTrue(WXPermissions.checkBuildOf(playerWith("wormhole.build.standard"), gateOf("Standard"), ""));
        assertFalse(WXPermissions.checkBuildOf(playerWith("wormhole.build.standard"), gateOf("Grand"), ""),
            "named first on the strength of the Standard node, the frame turned out to be Grand");
        assertTrue(WXPermissions.checkBuildOf(playerWith("wormhole.build"), gateOf("Grand"), ""),
            "the wildcard builds every shape");
        assertFalse(WXPermissions.checkBuildOf(playerWith("wormhole.build.standard"), gateOf("Standard"), "secret"),
            "the shape node is not the network's build node");
        assertTrue(WXPermissions.checkBuildOf(
            playerWith("wormhole.build.standard", "wormhole.network.build.secret"), gateOf("Standard"), "secret"));
    }

    /** As {@link #playerWith}, with one node explicitly set by a permissions plugin: false unless it is also among the nodes held. */
    private static Player playerRefused(final String refused, final String... nodes)
    {
        final Player p = playerWith(nodes);
        when(p.isPermissionSet(refused)).thenReturn(true);
        return p;
    }

    /** The use node is named as the build node is, and steers clear of the sign, dialer and compass nodes. */
    @Test
    void aShapesUseNodeIsItsNameMadeSafe()
    {
        assertEquals("wormhole.use.grand_gate", ShapePermissions.useNode("Grand Gate"));
        assertEquals("wormhole.use.preview", ShapePermissions.useNode("Preview"), "preview is a build word only");
        assertNull(ShapePermissions.useNode("Sign"), "wormhole.use.sign is the sign node");
        assertNull(ShapePermissions.useNode("Dialer"), "wormhole.use.dialer is the dialler node");
        assertNull(ShapePermissions.useNode("Compass"), "wormhole.use.compass is the compass node");
    }

    /** Nothing changes for a server that sets no use node: every shape is dialled from as before. */
    @Test
    void anUnsetUseNodeRefusesNobody()
    {
        assertTrue(WXPermissions.checkWXPermissions(playerWith("wormhole.use.dialer"), gateOf("Grand"), PermissionType.DIALER));
        assertTrue(WXPermissions.checkWXPermissions(playerWith("wormhole.use.sign"), gateOf("Grand"), PermissionType.SIGN));
    }

    /** The point: a shape's use node set false keeps a player from dialling from that shape, by sign or dialler. */
    @Test
    void aUseNodeSetFalseRefusesThatShape()
    {
        final Player p = playerRefused("wormhole.use.grand", "wormhole.use.sign", "wormhole.use.dialer");

        assertFalse(WXPermissions.checkWXPermissions(p, gateOf("Grand"), PermissionType.DIALER));
        assertFalse(WXPermissions.checkWXPermissions(p, gateOf("Grand"), PermissionType.SIGN));
        assertFalse(WXPermissions.checkWXPermissions(p, gateOf("Grand"), PermissionType.USE));
        assertTrue(WXPermissions.checkWXPermissions(p, gateOf("Standard"), PermissionType.DIALER),
            "refusing Grand says nothing about Standard");
    }

    /** A rank granted the node back, set and held, dials from the shape again. */
    @Test
    void aUseNodeSetTrueAdmits()
    {
        final Player p = playerRefused("wormhole.use.grand", "wormhole.use.dialer", "wormhole.use.grand");

        assertTrue(WXPermissions.checkWXPermissions(p, gateOf("Grand"), PermissionType.DIALER));
    }

    /** The shape node narrows and never stands in for the sign or dialler node. */
    @Test
    void aUseNodeAloneDoesNotDial()
    {
        final Player p = playerRefused("wormhole.use.grand", "wormhole.use.grand");

        assertFalse(WXPermissions.checkWXPermissions(p, gateOf("Grand"), PermissionType.DIALER));
        assertFalse(WXPermissions.checkWXPermissions(p, gateOf("Grand"), PermissionType.SIGN));
    }

    /** The owner still uses their own gate, whatever shape it is, as they do without wormhole.use.dialer. */
    @Test
    void anOwnerIsNotRefusedTheirOwnGatesShape()
    {
        final Player p = playerRefused("wormhole.use.grand");
        final Stargate gate = gateOf("Grand");
        gate.setGateOwner(p.getUniqueId().toString());

        assertTrue(WXPermissions.checkWXPermissions(p, gate, PermissionType.DIALER));
    }

    /** A use check with no gate, as a mirror's, has no shape to refuse. */
    @Test
    void aUseCheckWithNoGateHasNoShapeToRefuse()
    {
        assertTrue(WXPermissions.checkWXPermissions(playerRefused("wormhole.use.grand", "wormhole.use.dialer"),
            PermissionType.USE));
    }

    /** Declaring a node that the server refuses does not stop the shapes loading. */
    @Test
    void aRefusedDeclarationIsContained()
    {
        final Server server = mock(Server.class);
        final PluginManager manager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(manager);
        doThrow(new IllegalArgumentException("already registered"))
            .when(manager).addPermission(any(Permission.class));

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class))
        {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            ShapePermissions.declare(List.of("Standard", "Grand"));
        }

        // Two shapes' build and use nodes, and the same two for each old paired name, still checked through 2.x.
        verify(manager, times(4 + 2 * com.wormhole_xtreme.wormhole.model.ShapeAliases.names().size()))
            .addPermission(any(Permission.class));
    }

    @Test
    void theOldPairedNamesNodesAreDeclaredWithTheir114Defaults()
    {
        final Server server = mock(Server.class);
        final PluginManager manager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(manager);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class))
        {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            ShapePermissions.declare(List.of("Standard"));
        }
        verify(manager).addPermission(argThat((Permission p) -> "wormhole.build.standardsigndial".equals(p.getName())
            && (p.getDefault() == PermissionDefault.OP)));
        verify(manager).addPermission(argThat((Permission p) -> "wormhole.use.horizontalsigndial".equals(p.getName())
            && (p.getDefault() == PermissionDefault.TRUE)));
    }

    /** Declared to the server so a permissions plugin lists them, for operators by default, and not twice. */
    @Test
    void declareAddsEachShapesNodeOnce()
    {
        final Server server = mock(Server.class);
        final PluginManager manager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(manager);
        final Permission declared = mock(Permission.class);
        when(manager.getPermission("wormhole.build.grand")).thenReturn(declared);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class))
        {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            ShapePermissions.declare(List.of("Standard", "Grand", "Preview"));
        }

        verify(manager, times(1)).addPermission(argThat((Permission p) ->
            "wormhole.build.standard".equals(p.getName()) && (p.getDefault() == PermissionDefault.OP)));
        verify(manager, never()).addPermission(argThat((Permission p) -> "wormhole.build.grand".equals(p.getName())));
        verify(manager, never()).addPermission(argThat((Permission p) -> "wormhole.build.preview".equals(p.getName())));
        verify(manager, times(1)).addPermission(argThat((Permission p) ->
            "wormhole.use.standard".equals(p.getName()) && (p.getDefault() == PermissionDefault.TRUE)));
    }

    /** With no server (startup order, or a test) declaring does nothing rather than failing. */
    @Test
    void declareWithoutAServerDoesNothing()
    {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class))
        {
            bukkit.when(Bukkit::getServer).thenReturn(null);
            assertDoesNotThrow(() -> ShapePermissions.declare(List.of("Standard")));
        }
    }

    /** A server's own shape named Dhd has its node and builds exactly as before: the DHD nodes use another prefix. */
    @Test
    void aUserShapeNamedDhdBuildsExactlyAsOnTheEarlierRelease()
    {
        assertEquals("wormhole.build.dhd", ShapePermissions.buildNode("Dhd"));
        assertEquals("wormhole.build.dhd", ShapePermissions.buildNode("DHD"));
        assertEquals("wormhole.use.dhd", ShapePermissions.useNode("Dhd"));
        final org.bukkit.entity.Player player = mock(org.bukkit.entity.Player.class);
        when(player.hasPermission("wormhole.build.dhd")).thenReturn(true);
        final com.wormhole_xtreme.wormhole.model.Stargate gate = new com.wormhole_xtreme.wormhole.model.Stargate();
        final com.wormhole_xtreme.wormhole.model.StargateShape shape = new com.wormhole_xtreme.wormhole.model.StargateShape();
        shape.setShapeName("Dhd");
        gate.setGateShape(shape);
        assertTrue(ShapePermissions.mayBuild(player, gate), "a group granted wormhole.build.dhd builds a shape called Dhd");
    }

    /** No shape's build node is ever a DHD type's, whatever the two are called. */
    @Test
    void noShapeNodeIsEverADhdTypeNode()
    {
        final String[] words = {"sign", "plain", "dhd", "build-dhd.sign", "build_dhd_sign", "dhd.sign", "Sign", "wormhole.build-dhd.sign"};
        for (final String shape : words)
        {
            for (final String type : words)
            {
                final String shapeNode = ShapePermissions.buildNode(shape);
                final String typeNode = ShapePermissions.dhdBuildNode(type);
                assertTrue(shapeNode == null || typeNode == null || !shapeNode.equals(typeNode), shape + " against " + type);
            }
        }
        assertEquals("wormhole.build-dhd.sign", ShapePermissions.dhdBuildNode("Sign"));
    }

    /**
     * A rank given only {@code wormhole.build.standard} may start building once Standard is a ring: the nodes a player is
     * asked for before the gate is known count the loaded rings as well as the version 2 shapes, and rings are declared
     * to the server like any shape.
     */
    @Test
    void aRankHoldingOnlyARingsNodeCanStartBuildingItAndRingsAreDeclared() throws Exception
    {
        final java.io.File dir = java.nio.file.Files.createTempDirectory("ringperm").toFile();
        final java.io.File rings = new java.io.File(dir, "ring");
        final java.io.File dhds = new java.io.File(dir, "dhd");
        rings.mkdirs();
        dhds.mkdirs();
        java.nio.file.Files.write(new java.io.File(rings, "Standard.shape").toPath(), java.util.List.of(
            "Name=Standard", "Version=3", "GateShape=", "", "Layer#1=", "[S][S][S][S][S]", "[S][P][P][P][S]", "[S][P][P][P][S]",
            "[S][P][P][P][S]", "[S][S][S:EP][S][S]", ""));
        final PluginManager manager = mock(PluginManager.class);
        final Server server = mock(Server.class);
        when(server.getPluginManager()).thenReturn(manager);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class))
        {
            bukkit.when(Bukkit::getServer).thenReturn(server);

            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.load(rings, dhds);

            verify(manager).addPermission(argThat((Permission p) -> "wormhole.build.standard".equals(p.getName())
                && p.getDefault() == PermissionDefault.OP));
            verify(manager).addPermission(argThat((Permission p) -> "wormhole.use.standard".equals(p.getName())));
        }
        try
        {
            assertTrue(ShapePermissions.mayBuild(playerWith("wormhole.build.standard"), null));
            assertFalse(ShapePermissions.mayBuild(playerWith("wormhole.build.grand"), null));
        }
        finally
        {
            com.wormhole_xtreme.wormhole.model.V3ShapeRegistry.clear();
        }
    }
}
