package dev.kestrel.core.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkerCountTest {
    @Test
    void leavesCoresForGameThreads() {
        assertEquals(5, WorkerCount.worldgenThreads(0, 8, true));   // i7-9700K singleplayer
        assertEquals(6, WorkerCount.worldgenThreads(0, 8, false));  // 8-core dedicated server
        assertEquals(1, WorkerCount.worldgenThreads(0, 2, true));
        assertEquals(3, WorkerCount.worldgenThreads(3, 16, true));  // configured wins
    }
}
