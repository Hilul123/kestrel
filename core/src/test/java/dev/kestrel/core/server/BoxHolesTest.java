package dev.kestrel.core.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BoxHolesTest {
    @Test
    void touchingIsNotOverlapping() {
        BoxHoles h = new BoxHoles();
        h.add(0, 0, 0, 10, 10, 10);
        assertFalse(h.overlapsAny(10, 0, 0, 20, 10, 10));
        assertTrue(h.overlapsAny(9.75, 0.25, 0.25, 19.75, 9.75, 9.75));
        assertEquals(1, h.size());
    }

    @Test
    void negativeCoordinatesAndBigBoxes() {
        BoxHoles h = new BoxHoles();
        h.add(-200, -64, -200, -100, 0, 150);
        assertTrue(h.overlapsAny(-150, -10, 100, -149, -9, 101));
        assertFalse(h.overlapsAny(-99, -10, 100, -98, -9, 101));
    }

    @Test
    void matchesBruteForce() {
        Random r = new Random(42);
        BoxHoles h = new BoxHoles();
        List<double[]> all = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            double[] b = box(r);
            h.add(b[0], b[1], b[2], b[3], b[4], b[5]);
            all.add(b);
        }
        for (int i = 0; i < 5000; i++) {
            double[] q = box(r);
            for (int k = 0; k < 3; k++) { q[k] += 0.25; q[k + 3] -= 0.25; }
            boolean expected = false;
            for (double[] b : all)
                if (q[0] < b[3] && q[3] > b[0] && q[1] < b[4] && q[4] > b[1] && q[2] < b[5] && q[5] > b[2]) expected = true;
            assertEquals(expected, h.overlapsAny(q[0], q[1], q[2], q[3], q[4], q[5]));
        }
    }

    private static double[] box(Random r) {
        int x = r.nextInt(400) - 200, y = r.nextInt(100) - 64, z = r.nextInt(400) - 200;
        return new double[]{x, y, z, x + 1 + r.nextInt(40), y + 1 + r.nextInt(20), z + 1 + r.nextInt(40)};
    }
}
