package com.ggdd.joytest;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

final class Report {
    private static final String[] KEYS = {
        "Y","X","B","A","SR","SL","R","ZR","−","+","R3","L3","HOME","截图","C","",
        "↓","↑","→","←","SR","SL","L","ZL","GR","GL"
    };

    static int side(byte[] data) {
        if (data == null || data.length < 16 || data[3] != 0x7e || data[4] != 5) return -1;
        int pid = (data[5]&255) | ((data[6]&255)<<8);
        return pid == 0x2067 ? 0 : pid == 0x2066 ? 1 : -1;
    }

    static boolean pairing(byte[] data) {
        if (side(data) < 0) return false;
        for (int i=10;i<16;i++) if (data[i]!=0) return false;
        return true;
    }

    int packets, samples, length, stamp, buttons;
    long lastMotion, maxGap, windowStart;
    int baseline;
    double hz;
    String keys = "—", lastKey = "—";
    final float[] axes = new float[6];

    void accept(byte[] data, long now) {
        packets++;
        length = data.length;
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int pressed = length >= 8 ? b.getInt(4) & 0x03ff7fff : buttons;
        if (pressed != buttons) {
            buttons = pressed;
            StringBuilder s = new StringBuilder();
            for (int i=0; i<KEYS.length; i++)
                if ((buttons & (1<<i)) != 0) s.append(KEYS[i]).append(' ');
            keys = buttons == 0 ? "—" : s.toString().trim();
            if (buttons != 0) lastKey = keys;
        }
        if (length < 60 || (samples > 0 && b.getInt(42) == stamp)) return;
        if (b.getLong(48) == 0 && b.getInt(56) == 0) return;
        stamp = b.getInt(42);
        if (samples++ > 0) maxGap = Math.max(maxGap, now-lastMotion);
        lastMotion = now;
        for (int i=0; i<6; i++)
            axes[i] = b.getShort(48+2*i) * (i<3 ? 1f/4096 : 34.8f/32767);
    }

    String line(int i) {
        return String.format(Locale.US,"%6.2f   %6.2f   %6.2f", axes[i],axes[i+1],axes[i+2]);
    }

    void updateRate(long now) {
        if (now-windowStart < 1000) return;
        hz = (samples-baseline)*1000.0/(now-windowStart);
        baseline = samples;
        windowStart = now;
    }
}
