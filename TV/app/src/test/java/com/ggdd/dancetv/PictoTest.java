package com.ggdd.dancetv;

import java.io.*;
import java.nio.*;
import org.json.JSONArray;
import org.junit.Test;
import static org.junit.Assert.*;

public class PictoTest {
    private byte[] surface(int wrapper) {
        ByteBuffer data = ByteBuffer.allocate(wrapper + 160).order(ByteOrder.LITTLE_ENDIAN);
        data.putInt(wrapper, 0x20534444).putInt(wrapper + 4, 124);
        data.putInt(wrapper + 12, 4).putInt(wrapper + 16, 8);
        data.putInt(wrapper + 76, 32).putInt(wrapper + 84, 0x35545844);
        int start = wrapper + 128;
        data.put(start, (byte)255).putShort(start + 8, (short)0xf800);
        data.put(start + 16, (byte)128).putShort(start + 24, (short)0x07e0);
        return data.array();
    }

    @Test public void linearBlocksRetainAlphaAndColorWithOrWithoutWrapper() throws Exception {
        for (int offset : new int[]{0, 44}) {
            byte[] data = surface(offset);
            assertArrayEquals(new int[]{0xffff0000, 0x8000ff00}, Xtx.pixels(data, true).argb);
            Xtx.Pixels full = Xtx.pixels(data, false);
            assertEquals(8, full.width);
            assertEquals(0xffff0000, full.argb[24]);
            assertEquals(0x8000ff00, full.argb[31]);
        }
    }

    @Test public void rejectsBadHeadersAndTruncatedBlocks() {
        byte[] data = surface(44);
        for (int length : new int[]{0, 47, 128, 203})
            assertThrows(IOException.class, () -> Xtx.pixels(java.util.Arrays.copyOf(data, length), true));
        data[128] = 0;
        assertThrows(IOException.class, () -> Xtx.pixels(data, true));
    }

    @Test public void atlasUsesWholeTapeIncludingSkippedIntroAndPrefersExplicitIndices() throws Exception {
        JSONArray clips = new JSONArray("[{__class:'PictogramClip',PictoPath:'b',StartTime:0},"
                + "{__class:'PictogramClip',PictoPath:'A'},"
                + "{__class:'PictogramClip',PictoPath:'b'}]");
        assertEquals(1, new PictoAtlas(clips).index("B"));
        clips.getJSONObject(0).put("AtlIndex", 0);
        assertNull(new PictoAtlas(clips).path());
        clips.getJSONObject(1).put("AtlIndex", 1);
        assertEquals(0, new PictoAtlas(clips).index("b"));
        clips.getJSONObject(1).put("AtlIndex", 0);
        assertNull(new PictoAtlas(clips).path());
    }

    @Test public void bufferingAndMemoryPressureLimitReadAhead() {
        assertEquals(0, PictoLoader.ahead(true, 12000, false));
        assertEquals(6000, PictoLoader.ahead(false, 15000, true));
        assertEquals(6000, PictoLoader.ahead(false, 2000, false));
        assertEquals(10000, PictoLoader.ahead(false, 5100, false));
        assertEquals(13000, PictoLoader.ahead(false, 13000, false));
        assertEquals(15000, PictoLoader.ahead(false, Long.MAX_VALUE, false));
    }

    @Test public void retriesAreBoundedAndIsolatedByPathAndSong() {
        PictoLoader.Retries state = new PictoLoader.Retries();
        state.failed("a", 0, false);
        assertFalse(state.ready("a", 200));
        assertTrue(state.ready("a", 250));
        state.failed("a", 250, false);
        state.failed("a", 750, false);
        assertFalse(state.ready("a", 12000));
        assertTrue(state.ready("b", 0));
        state.failed("b", 0, true);
        assertFalse(state.ready("b", 12000));
        assertTrue(new PictoLoader.Retries().ready("a", 0));
    }
}
