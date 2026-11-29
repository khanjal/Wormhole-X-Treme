package com.wormhole_xtreme.wormhole.logic;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.wormhole_xtreme.wormhole.command.Complete;

/**
 * What lets a button press search for a version 3 gate: a request to complete one, which expires and is
 * dropped when the player leaves. New code, so coverage of it; version 2's own pending completion is not changed.
 */
class DhdIntentTest
{
    private final long[] now = {1_000L};

    @BeforeEach
    void setUp()
    {
        DhdIntent.clock = () -> now[0];
    }

    @AfterEach
    void tearDown()
    {
        DhdIntent.clock = System::currentTimeMillis;
    }

    @Test
    void aRequestLetsAPressSearchUntilItExpires()
    {
        final UUID id = UUID.randomUUID();
        assertFalse(DhdIntent.active(id), "an ordinary player never searches");
        DhdIntent.arm(id);
        assertTrue(DhdIntent.active(id));
        now[0] += DhdIntent.TTL_MS - 1;
        assertTrue(DhdIntent.active(id));
        now[0] += 2;
        assertFalse(DhdIntent.active(id), "and it does not last for ever");
    }

    @Test
    void leavingOrChangingWorldClearsIt()
    {
        final UUID id = UUID.randomUUID();
        DhdIntent.arm(id);
        DhdIntent.clear(id);
        assertFalse(DhdIntent.active(id));
    }

    @Test
    void askingToCompleteArmsItAndFinishingClearsIt()
    {
        final Player player = mock(Player.class);
        final UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);

        Complete.addPendingCompletion(player, "alpha", "", "");
        assertTrue(DhdIntent.active(id));
        assertNotNull(Complete.getPendingCompletion(player), "version 2's own pending completion is as it was");
        Complete.removePendingCompletion(player);

        assertFalse(DhdIntent.active(id));
    }

    @Test
    void aPlayerWithNoIdIsNeverArmedAndNothingThrows()
    {
        DhdIntent.arm(null);
        DhdIntent.clear(null);
        assertFalse(DhdIntent.active(null));
    }
}
