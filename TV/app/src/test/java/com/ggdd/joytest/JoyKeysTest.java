package com.ggdd.joytest;

import android.view.KeyEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class JoyKeysTest {
    private final byte[] packet=new byte[63];

    @Test public void sidesDoNotShareButtons() {
        assertEquals(KeyEvent.KEYCODE_BUTTON_X,JoyKeys.read(0,1<<17,packet,0));
        assertEquals(0,JoyKeys.read(1,1<<17,packet,0));
        assertEquals(0,JoyKeys.read(0,8,packet,0));
        assertEquals(KeyEvent.KEYCODE_DPAD_CENTER,JoyKeys.read(1,8,packet,0));
        assertEquals(KeyEvent.KEYCODE_BACK,JoyKeys.read(1,4,packet,0));
    }

    @Test public void onlyRightBrowsesWhenBothAreOnline() {
        assertFalse(JoyKeys.canBrowse(0,true,true,true));
        assertTrue(JoyKeys.canBrowse(1,true,true,true));
        assertTrue(JoyKeys.canBrowse(0,true,true,false));
        assertTrue(JoyKeys.canBrowse(1,true,false,true));
        assertTrue(JoyKeys.canBrowse(0,false,true,true));
    }

    @Test public void shouldersNeitherNavigateNorMaskFaceButtons() {
        for (int shoulders : new int[]{64,128,192}) {
            assertEquals(0,JoyKeys.read(1,shoulders,packet,0));
            assertEquals(KeyEvent.KEYCODE_DPAD_CENTER,JoyKeys.read(1,shoulders|8,packet,0));
            assertEquals(KeyEvent.KEYCODE_BACK,JoyKeys.read(1,shoulders|4,packet,0));
            assertEquals(0,JoyKeys.read(0,shoulders<<16,packet,0));
            assertEquals(KeyEvent.KEYCODE_DPAD_CENTER,JoyKeys.read(0,(shoulders|4)<<16,packet,0));
            assertEquals(KeyEvent.KEYCODE_BACK,JoyKeys.read(0,(shoulders|1)<<16,packet,0));
        }
    }

    @Test public void sticksAreIndependentAndReleaseAtCenter() {
        packet[11]=15;
        packet[12]=(byte)128;
        packet[14]=8;
        packet[15]=16;
        assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT,JoyKeys.read(0,0,packet,0));
        assertEquals(KeyEvent.KEYCODE_DPAD_DOWN,JoyKeys.read(1,0,packet,0));
        packet[11]=11;
        assertEquals(0,JoyKeys.read(0,0,packet,0));
        assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT,JoyKeys.read(0,0,packet,KeyEvent.KEYCODE_DPAD_RIGHT));
        packet[11]=8;
        assertEquals(0,JoyKeys.read(0,0,packet,KeyEvent.KEYCODE_DPAD_RIGHT));
    }
}
