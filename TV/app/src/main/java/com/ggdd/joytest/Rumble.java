package com.ggdd.joytest;

/** Pulse lengths alternate between vibration and silence, in milliseconds. */
enum Rumble {
    CONNECT(260, 90, 85, 90),
    SONG(170, 55),
    HIT(290, 105),
    GOLD(350, 85, 60, 85, 60, 160);

    final int duration;
    private final int strength;
    private final int[] lengths;

    Rumble(int strength, int... lengths) {
        this.strength = strength;
        this.lengths = lengths;
        int total = 0;
        for (int ms : lengths) total += ms;
        duration = total;
    }

    int amplitude(long elapsed) {
        for (int i=0; i<lengths.length; i++) {
            elapsed -= lengths[i];
            if (elapsed < 0) return i%2 == 0 ? strength : 0;
        }
        return 0;
    }

    // BLE output holds three identical five-byte frames and a four-bit packet counter.
    static byte[] packet(int sequence, int amplitude) {
        int level = Math.max(0, Math.min(350,amplitude));
        long frame = 0x187L | ((long)level << 10) | (0x112L << 20) | ((long)level << 30);
        byte[] out = new byte[17];
        out[1] = (byte)(0x50 | (sequence & 15));
        for (int i=0; i<15; i++) out[2+i] = (byte)(frame >>> (8*(i%5)));
        return out;
    }
}
