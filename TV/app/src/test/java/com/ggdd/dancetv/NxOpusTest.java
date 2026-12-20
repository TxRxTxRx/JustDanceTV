package com.ggdd.dancetv;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;
import static org.junit.Assert.*;

public class NxOpusTest {
    private static byte[] silentPacket(int data) {
        ByteBuffer b = ByteBuffer.allocate(data + 51).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, 0x494b4152).putInt(12, 0x2020784e).putInt(20, data).putInt(24, 3);
        b.putInt(44, 0x6e496441).putInt(48, data - 4).putInt(52, 4).putInt(data - 4, 800);
        b.putInt(data, 0x80000001).put(data + 9, (byte) 2).putInt(data + 12, 48000);
        b.putInt(data + 16, 32).putInt(data + 28, 120).putInt(data + 32, 0x80000004);
        b.putInt(data + 36, 11).order(ByteOrder.BIG_ENDIAN).putInt(data + 40, 3);
        b.position(data + 48);
        b.put(new byte[]{(byte) 0xfc, (byte) 0xff, (byte) 0xfe});
        return b.array();
    }

    private static NxOpus.Reader shortReads(byte[] input) {
        return (position, bytes, offset, length) -> {
            int n = Math.min(3, Math.min(length, input.length - (int) position));
            if (n <= 0) return -1;
            System.arraycopy(input, (int) position, bytes, offset, n);
            return n;
        };
    }

    @Test public void preservesPacketsAndTrimsPaddingAtDifferentDataOffsets() throws Exception {
        for (int data : new int[]{88, 96, 4504}) {
            byte[] input = silentPacket(data);
            assertTrue(NxOpus.isNx(shortReads(input)));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            NxOpus.remux(shortReads(input), input.length, out);
            byte[] bytes = out.toByteArray();
            assertFalse(NxOpus.isNx(shortReads(bytes)));
            assertEquals("OpusHead", new String(bytes, 28, 8, "US-ASCII"));
            ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(120, b.getShort(38));
            int last = bytes.length - 31;
            assertEquals(4, bytes[last + 5]);
            assertEquals(920, b.getLong(last + 6));
            for (int i = 1; i <= 3; i++) assertEquals(input[input.length - i], bytes[bytes.length - i]);
        }
    }

    @Test public void rejectsUnknownHeadersTruncatedInputAndOutOfBoundsPackets() {
        byte[] input = silentPacket(88);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThrows(IOException.class, () -> NxOpus.isNx(shortReads(new byte[4])));
        assertThrows(IOException.class, () -> NxOpus.remux(shortReads(input), input.length - 1, out));
        input[128] = 127;
        assertThrows(IOException.class, () -> NxOpus.remux(shortReads(input), input.length, out));
    }
}
