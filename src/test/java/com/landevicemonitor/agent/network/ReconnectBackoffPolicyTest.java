package com.landevicemonitor.agent.network;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReconnectBackoffPolicyTest {

    @Test
    void defaultScheduleFollows3s5s10s15sMax30s() {
        ReconnectBackoffPolicy policy = new ReconnectBackoffPolicy();

        assertEquals(Duration.ofSeconds(3), policy.delayForAttempt(0));
        assertEquals(Duration.ofSeconds(3), policy.delayForAttempt(1));
        assertEquals(Duration.ofSeconds(5), policy.delayForAttempt(2));
        assertEquals(Duration.ofSeconds(10), policy.delayForAttempt(3));
        assertEquals(Duration.ofSeconds(15), policy.delayForAttempt(4));
        assertEquals(Duration.ofSeconds(30), policy.delayForAttempt(5));
        assertEquals(Duration.ofSeconds(30), policy.delayForAttempt(6));
        assertEquals(Duration.ofSeconds(30), policy.delayForAttempt(20));
    }

    @Test
    void rejectsEmptyOrNonPositiveCustomDelays() {
        assertThrows(IllegalArgumentException.class, () -> new ReconnectBackoffPolicy(new Duration[0]));
        assertThrows(IllegalArgumentException.class, () -> new ReconnectBackoffPolicy(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new ReconnectBackoffPolicy(Duration.ofSeconds(-1)));
    }
}
