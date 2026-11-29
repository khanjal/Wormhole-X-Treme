package com.wormhole_xtreme.wormhole;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.wormhole_xtreme.wormhole.model.ShapeV3Rules;

/**
 * A version 3 shape's {@code *_MATERIAL=} must name a block. Whether a material is a block is a question for the
 * server (the plain Bukkit API cannot answer without one, and on some API versions throws), so what the rule
 * refuses is checked here, with a server, and not in the Mockito suite.
 */
@OnMockServer
class ShapeV3MaterialsOnMockServerTest
{
    @BeforeAll
    static void startServer()
    {
        MockServerSupport.start();
    }

    @AfterAll
    static void stopServer()
    {
        MockServerSupport.stop();
    }

    private static List<String> problemsOf(final String setting)
    {
        return ShapeV3Rules.problems(new String[] {"Name=R", "Version=3", "GateShape=", "Layer#1=", "[S:EP]", "", setting});
    }

    @Test
    void anItemThatIsNoBlockIsRefusedAndABlockIsNot()
    {
        assertFalse(problemsOf("STARGATE_MATERIAL=DIAMOND_SWORD").isEmpty(), "a sword is not a block");
        assertFalse(problemsOf("PORTAL_MATERIAL=APPLE").isEmpty(), "nor is an apple");
        assertEquals(List.of(), problemsOf("STARGATE_MATERIAL=OBSIDIAN"));
        assertEquals(List.of(), problemsOf("PORTAL_MATERIAL=WATER"));
    }
}
