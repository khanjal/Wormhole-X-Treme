package com.wormhole_xtreme.wormhole.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.wormhole_xtreme.wormhole.PluginTestSupport;
import com.wormhole_xtreme.wormhole.WormholeXTreme;

/**
 * Each shipped ring is, cell for cell, the version 2 shape it replaced, less the DHD (plan #46, piece 4).
 *
 * <p>31 test files read the frozen version 2 copies in {@code shapes/legacy} so that they could go on running when the
 * shipped files became rings. That left the rings themselves untested for everything those tests covered: the iris, the
 * ripple, the chevron and light order, the reference block. This closes it from the other side. If every marker, order,
 * material and setting of the ring is the frozen shape's, the behaviour tests that read the frozen shapes say the same
 * of the ring; the iris spiral, chevron order and ripple tests also run against the rings themselves ({@link ShapeSource}).
 */
class ShippedRingsAreTheFrozenShapesTest
{
    @BeforeEach
    void setUp() throws Exception
    {
        PluginTestSupport.install(org.mockito.Mockito.mock(WormholeXTreme.class));
        V3ShapeRegistry.clear();
        V3ShapeRegistry.load(new File("src/main/resources/shapes/gate"), new File("src/main/resources/shapes/dhd"));
    }

    @AfterEach
    void tearDown() throws Exception
    {
        V3ShapeRegistry.clear();
        PluginTestSupport.remove();
    }

    private static Stargate3DShape frozen(final String name) throws Exception
    {
        return new Stargate3DShape(Files.readAllLines(Paths.get("src/test/resources/shapes/legacy/" + name + ".shape"))
            .toArray(new String[0]));
    }

    private static Set<String> cells(final List<Integer[]> positions)
    {
        final Set<String> found = new TreeSet<>();
        for (final Integer[] p : positions)
        {
            found.add(p[1] + "," + p[2]);
        }
        return found;
    }

    private static String cell(final int[] position)
    {
        return position.length < 3 ? "none" : position[1] + "," + position[2];
    }

    private static List<List<String>> ordered(final List<List<Integer[]>> waves)
    {
        final List<List<String>> out = new ArrayList<>();
        for (final List<Integer[]> wave : waves)
        {
            out.add(wave == null ? List.of() : new ArrayList<>(cells(wave)));
        }
        return out;
    }

    @ParameterizedTest
    @ValueSource(strings = {"Standard", "Horizontal", "Large", "Grand", "Massive"})
    void aShippedRingIsItsFrozenVersion2ShapeLessTheDhd(final String name) throws Exception
    {
        final Stargate3DShape old = frozen(name);
        final RingShape ring = V3ShapeRegistry.getRings().get(name);
        assertNotNull(ring, name + " ships as a ring");
        assertEquals(old.getShapeLayers().size(), ring.getShapeLayers().size(), name + " has the same layers");

        for (int i = 1; i < old.getShapeLayers().size(); i++)
        {
            final StargateShapeLayer was = old.getShapeLayers().get(i);
            final StargateShapeLayer is = ring.getShapeLayers().get(i);
            if (was == null)
            {
                assertTrue(is == null, name + " layer " + i);
                continue;
            }
            final String where = name + " layer " + i + ": ";
            // The DHD cells are the holder of the button and of the iris lever: the ring has the one :DHD marker instead.
            final Set<String> frame = cells(was.getLayerBlockPositions());
            frame.remove(cell(was.getLayerActivationPosition()));
            frame.remove(cell(was.getLayerIrisActivationPosition()));
            frame.remove(cell(was.getLayerDialSignPosition()));
            assertEquals(frame, cells(is.getLayerBlockPositions()), where + "frame");
            assertEquals(cells(was.getLayerChevronPositions()), cells(is.getLayerChevronPositions()), where + "chevrons");
            assertEquals(cells(was.getLayerLenientChevronPositions()), cells(is.getLayerLenientChevronPositions()),
                where + "lenient chevrons");
            assertEquals(ordered(was.getLayerLightPositions()), ordered(is.getLayerLightPositions()), where + "light order");
            assertEquals(cells(was.getLayerPortalPositions()), cells(is.getLayerPortalPositions()), where + "portal");
            assertEquals(ordered(was.getLayerWooshPositions()), ordered(is.getLayerWooshPositions()), where + "woosh order");
            assertEquals(cell(was.getLayerNameSignPosition()), cell(is.getLayerNameSignPosition()), where + "name sign");
            assertEquals(cell(was.getLayerPlayerExitPosition()), cell(is.getLayerPlayerExitPosition()), where + "player exit");
            assertEquals(cell(was.getLayerMinecartExitPosition()), cell(is.getLayerMinecartExitPosition()), where + "minecart exit");
            // Where the holder of the button stood is where the ring draws its DHD.
            assertEquals(cell(was.getLayerActivationPosition()), cell(is.getLayerDhdPosition()), where + "the DHD's spot");
            assertEquals("none", cell(is.getLayerIrisActivationPosition()), where + "no iris lever in a ring");
            assertEquals("none", cell(is.getLayerRedstoneDialActivationPosition()), where + "no redstone dial in a ring");
            assertEquals("none", cell(is.getLayerRedstoneSignActivationPosition()), where + "no sign cycler in a ring");
            assertEquals("none", cell(is.getLayerRedstoneGateActivatedPosition()), where + "no activated output in a ring");
        }
        // A ring has no activation layer; its :DHD layer is the old one, as each layer's DHD spot above says.
    }

    @ParameterizedTest
    @ValueSource(strings = {"Standard", "Horizontal", "Large", "Grand", "Massive"})
    void aShippedRingHasItsFrozenShapesSettings(final String name) throws Exception
    {
        final Stargate3DShape old = frozen(name);
        final RingShape ring = V3ShapeRegistry.getRings().get(name);

        assertEquals(old.getShapeWooshTicks(), ring.getShapeWooshTicks(), "woosh ticks");
        assertEquals(old.getShapeLightTicks(), ring.getShapeLightTicks(), "light ticks");
        assertEquals(old.getShapeWooshDepth(), ring.getShapeWooshDepth(), "woosh depth");
        assertEquals(old.getShapeSoundScale(), ring.getShapeSoundScale(), "sound scale");
        assertEquals(old.getShapeUseCost(), ring.getShapeUseCost(), "use cost");
        assertEquals(old.getShapeIrisMaterial(), ring.getShapeIrisMaterial(), "iris material");
        assertEquals(old.hasExplicitIrisMaterial(), ring.hasExplicitIrisMaterial(), "iris material is explicit");
        assertEquals(old.getShapePortalMaterial(), ring.getShapePortalMaterial(), "portal material");
        assertEquals(old.hasExplicitPortalMaterial(), ring.hasExplicitPortalMaterial(), "portal material is explicit");
        assertEquals(old.getShapeStructureMaterial(), ring.getShapeStructureMaterial(), "structure material");
        assertEquals(old.hasExplicitStructureMaterial(), ring.hasExplicitStructureMaterial(), "structure material is explicit");
        assertEquals(old.getShapeLightMaterial(), ring.getShapeLightMaterial(), "light material");
        assertEquals(old.getShapeChevronMaterial(), ring.getShapeChevronMaterial(), "chevron material");
        assertEquals(old.getShapeSignMaterial(), ring.getShapeSignMaterial(), "sign material");
        assertArrayEquals(old.getShapeEnterPosition(), ring.getShapeEnterPosition(), "entry");
        assertArrayEquals(old.getShapeReferenceVector(), ring.getShapeReferenceVector(), "reference block");
        assertArrayEquals(old.getShapeToGateCorner(), ring.getShapeToGateCorner(), "gate corner");
    }
}
