package com.ggdd.joytest;

import java.nio.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReportTest {
    @Test public void filtersAndSeparatesControllers() {
        assertEquals(-1,Report.side(null));
        assertEquals(-1,Report.side(new byte[]{1,0,3,126,9,0}));
        byte[] packet = {1,0,3,126,5,103,32,0,0,0,0,0,0,0,0,0};
        assertEquals(0,Report.side(packet));
        packet[5]=102;
        assertEquals(1,Report.side(packet));
        assertTrue(Report.pairing(packet));
        for (int i=10;i<16;i++) {
            packet[i]=1;
            assertFalse(Report.pairing(packet));
            packet[i]=0;
        }
        packet[5]=105;
        assertEquals(-1,Report.side(packet));
        assertFalse(Report.pairing(packet));
    }

    @Test public void decodesSignedAxesAndCountsOnlyFreshSamples() {
        Report r=new Report();
        ByteBuffer b=ByteBuffer.allocate(62).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(4,8).putInt(42,1).putShort(48,(short)-4096).putShort(58,(short)32767);
        r.accept(b.array(),100);
        assertEquals("A",r.keys);
        assertEquals(-1,r.axes[0],.001);
        assertEquals(34.8,r.axes[5],.001);
        b.putInt(4,0);
        r.accept(b.array(),110);
        assertEquals("—",r.keys);
        assertEquals("A",r.lastKey);
        r.accept(new byte[12],120);
        b.putInt(42,2);
        r.accept(b.array(),134);
        assertEquals(4,r.packets);
        assertEquals(2,r.samples);
        assertEquals(34,r.maxGap);
        r.updateRate(1000);
        assertEquals(2,r.hz,.01);
    }

    @Test public void reservedBitsDoNotHideKeyRelease() {
        Report r = new Report();
        ByteBuffer b = ByteBuffer.allocate(63).order(ByteOrder.LITTLE_ENDIAN);
        r.accept(b.putInt(4,0x80028000).array(),1);
        assertEquals("↑",r.keys);
        r.accept(b.putInt(4,0x80008000).array(),2);
        assertEquals("—",r.keys);
        assertEquals("↑",r.lastKey);
    }

    @Test public void zeroMotionBlockIsNotReady() {
        Report r=new Report();
        r.accept(new byte[62],100);
        assertEquals(0,r.samples);
    }
}
