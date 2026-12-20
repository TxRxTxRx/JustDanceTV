package com.ggdd.dancetv;

import org.junit.Test;
import static org.junit.Assert.*;

public class JoyScoringTest {
    @Test public void timingIsSymmetricAndCapped() {
        for (int sign : new int[]{-1,1}) {
            assertEquals("A", JoyScoring.judge(sign * 150, 600, 5, false));
            assertEquals("B", JoyScoring.judge(sign * 260, 600, 5, false));
            assertEquals("C", JoyScoring.judge(sign * 380, 600, 5, false));
            assertEquals("D", JoyScoring.judge(sign * 500, 600, 5, false));
            assertNull(JoyScoring.judge(sign * 501, 600, 5, false));
        }
    }

    @Test public void shortMovesUseTheirOwnWindow() {
        assertEquals("A", JoyScoring.judge(30, 100, 5, false));
        assertEquals("B", JoyScoring.judge(31, 100, 5, false));
        assertEquals("C", JoyScoring.judge(61, 100, 5, false));
        assertEquals("D", JoyScoring.judge(91, 100, 5, false));
        assertNull(JoyScoring.judge(151, 100, 5, false));
    }

    @Test public void goldRequiresTimingAndStrength() {
        assertEquals("C", JoyScoring.judge(0, 500, 2.99, true));
        assertEquals("B", JoyScoring.judge(0, 500, 3, true));
        assertEquals("Y", JoyScoring.judge(180, 500, 4.5, true));
        assertEquals("B", JoyScoring.judge(181, 500, 5, true));
        assertEquals("C", JoyScoring.judge(70, 100, 5, true));
    }

    @Test public void pointsPreserveLocalWeights() {
        int[] weights = {20,10,8,5,0,-5,-5,0};
        String[] grades = {"Y","A","B","C","D","X","E",null};
        for (int i = 0; i < grades.length; i++) assertEquals(weights[i], JoyScoring.points(grades[i]));
    }
}
