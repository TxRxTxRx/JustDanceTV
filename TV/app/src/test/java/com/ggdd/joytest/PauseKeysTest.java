package com.ggdd.joytest;

import android.view.KeyEvent;
import org.junit.Test;
import static org.junit.Assert.*;

public class PauseKeysTest {
    private final byte[] packet = new byte[63];

    @Test public void onlyThePlayingControllersBOpensPause() {
        for (int side=0; side<2; side++) {
            for (int bit=0; bit<26; bit++) {
                int code = JoyKeys.read(side,1<<bit,packet,0);
                int expected = bit == (side==0 ? 16 : 2) ? KeyEvent.KEYCODE_BACK : 0;
                assertEquals(expected, JoyKeys.forGame(side,code,true,false,false));
                assertEquals(side==0 ? 0 : expected, JoyKeys.forGame(side,code,true,false,true));
            }
        }
    }

    @Test public void onlyRightControlsTwoPlayerPauseAndBothCanSelectBeforePlay() {
        for (int key : new int[]{KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_BUTTON_X,KeyEvent.KEYCODE_BUTTON_Y}) {
            assertEquals(0,JoyKeys.forGame(0,key,true,true,true));
            assertEquals(key,JoyKeys.forGame(1,key,true,true,true));
            assertEquals(key,JoyKeys.forGame(0,key,true,true,false));
            assertEquals(key,JoyKeys.forGame(0,key,false,false,true));
            if (key!=KeyEvent.KEYCODE_BACK) assertEquals(0,JoyKeys.forGame(1,key,true,false,true));
        }
    }
}
