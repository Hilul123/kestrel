package dev.kestrel.core.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AiThrottleTest {
    @Test
    void intervalGrowsWithDistance() {
        assertEquals(1, AiThrottle.interval(47.9 * 47.9, 48));
        assertEquals(2, AiThrottle.interval(48 * 48, 48));
        assertEquals(2, AiThrottle.interval(95 * 95, 48));
        assertEquals(4, AiThrottle.interval(96 * 96, 48));
        assertEquals(4, AiThrottle.interval(Double.MAX_VALUE, 48));
        assertEquals(1, AiThrottle.interval(1e9, 0), "0 switches it off");
    }

    @Test
    void eachMobRunsOncePerInterval() {
        for (int id = -5; id < 20; id++) {
            for (int interval : new int[]{1, 2, 4}) {
                int runs = 0;
                for (long t = 1000; t < 1000 + interval * 10L; t++) if (!AiThrottle.skip(t, id, interval)) runs++;
                assertEquals(10, runs, "id " + id + " interval " + interval);
            }
        }
    }
}
