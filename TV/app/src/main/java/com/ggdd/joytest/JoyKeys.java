package com.ggdd.joytest;

import android.view.KeyEvent;

public final class JoyKeys {
    private JoyKeys() {}

    public static boolean canBrowse(int side, boolean browsingSongs, boolean leftOnline, boolean rightOnline) {
        return side != 0 || !browsingSongs || !leftOnline || !rightOnline;
    }

    public static int forGame(int side, int code, boolean dancing, boolean menu, boolean bothPlaying) {
        if (dancing) {
            if (bothPlaying && side == 0) return 0;
            if (!menu && code != KeyEvent.KEYCODE_BACK) return 0;
        }
        return code;
    }

    static int read(int side, int buttons, byte[] packet, int held) {
        int face = (buttons >>> (side == 0 ? 16 : 0)) & 255;
        // Match physical positions: up X, left Y, down B, right A.
        int abxy = side == 0 ? ((face & 8) >> 3) | (face & 2) | ((face & 1) << 2) | ((face & 4) << 1) : face;
        if ((abxy & 4) != 0) return KeyEvent.KEYCODE_BACK;
        if ((face & 0x30) != 0 || (abxy & 8) != 0 || (buttons & (side == 0 ? 0x100 : 0x200)) != 0)
            return KeyEvent.KEYCODE_DPAD_CENTER;
        if ((abxy & 2) != 0) return KeyEvent.KEYCODE_BUTTON_X;
        if ((abxy & 1) != 0) return KeyEvent.KEYCODE_BUTTON_Y;
        int offset = 10 + side * 3;
        if (packet.length < offset + 3) return 0;
        int x = (packet[offset] & 255) | ((packet[offset+1] & 15) << 8);
        int y = ((packet[offset+1] & 255) >> 4) | ((packet[offset+2] & 255) << 4);
        if ((x == 0 && y == 0) || (x == 4095 && y == 4095)) return 0;
        x -= 2048;
        y -= 2048;
        int threshold = held >= KeyEvent.KEYCODE_DPAD_UP && held <= KeyEvent.KEYCODE_DPAD_RIGHT ? 580 : 900;
        if (Math.max(Math.abs(x),Math.abs(y)) < threshold) return 0;
        if (Math.abs(x) > Math.abs(y)) return x < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        return y < 0 ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_UP;
    }
}
