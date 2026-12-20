package com.ggdd.joytest;

import android.view.KeyEvent;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;

public class FeedbackTest {
    @Test public void allFourPlayerLightsStayOn() {
        assertArrayEquals(new byte[]{9,-111,1,7,0,8,0,0,15,0,0,0,0,0,0,0},Link.steadyLights());
    }

    @Test public void bothSidesHaveTheSameFaceLayout() {
        int[] left = {2,8,1,4}, right = {2,1,4,8};
        int[] expected = {KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_CENTER};
        for (int i=0;i<4;i++) {
            assertEquals(expected[i],JoyKeys.read(0,left[i]<<16,new byte[63],0));
            assertEquals(expected[i],JoyKeys.read(1,right[i],new byte[63],0));
        }
    }

    @Test public void packetsRepeatThreeFramesAndWrapSequence() {
        byte[] p=Rumble.packet(31,260);
        assertEquals(17,p.length);
        assertEquals(0,p[0]);
        assertEquals(0x5f,p[1]);
        assertArrayEquals(Arrays.copyOfRange(p,2,7),Arrays.copyOfRange(p,7,12));
        assertArrayEquals(Arrays.copyOfRange(p,2,7),Arrays.copyOfRange(p,12,17));
        assertArrayEquals(Rumble.packet(0,350),Rumble.packet(16,1023));
        byte[] off=Rumble.packet(0,0);
        assertArrayEquals(new byte[]{(byte)0x87,1,32,17,0},Arrays.copyOfRange(off,2,7));
    }

    @Test public void eachPatternEndsInSilence() {
        for (Rumble r:Rumble.values()) {
            assertTrue(r.amplitude(0)>0);
            assertEquals(0,r.amplitude(r.duration));
            int pulses=0;
            for(int i=0;i<r.duration;i++)
                if(r.amplitude(i)>0 && (i==0 || r.amplitude(i-1)==0)) pulses++;
            assertEquals(r==Rumble.GOLD?3:r==Rumble.CONNECT?2:1,pulses);
        }
        assertTrue(Rumble.SONG.duration<Rumble.HIT.duration);
    }
}
