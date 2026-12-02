package com.wormhole_xtreme.wormhole.logic;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The "build first" hint is said once a minute to one player, and forgotten when they leave. */
class BuildHintTest
{
    private long now;

    @BeforeEach
    void setUp()
    {
        now = 1_000L;
        BuildHint.clock = () -> now;
        BuildHint.clearAll();
    }

    @AfterEach
    void tearDown()
    {
        BuildHint.clock = System::currentTimeMillis;
        BuildHint.clearAll();
    }

    @Test
    void onceThenNotAgainUntilAMinuteHasPassed()
    {
        final UUID player = UUID.randomUUID();

        assertTrue(BuildHint.tryAcquire(player));
        now += BuildHint.INTERVAL_MS - 1;
        assertFalse(BuildHint.tryAcquire(player));
        now += 1;
        assertTrue(BuildHint.tryAcquire(player));
    }

    @Test
    void eachPlayerHasTheirOwnMinuteAndLeavingForgetsIt()
    {
        final UUID one = UUID.randomUUID();
        final UUID two = UUID.randomUUID();

        assertTrue(BuildHint.tryAcquire(one));
        assertTrue(BuildHint.tryAcquire(two));
        BuildHint.clear(one);
        assertTrue(BuildHint.tryAcquire(one));
        assertFalse(BuildHint.tryAcquire(two));
        assertFalse(BuildHint.tryAcquire(null));
    }
}
