package com.ggdd.dancetv;

import java.io.IOException;
import java.nio.ByteBuffer;

/** A cooked texture can contain a linear DDS surface after its 44-byte wrapper. */
final class Dds {
    static Xtx.Surface parse(ByteBuffer b, int start) throws IOException {
        if (b.limit() - start < 128 || b.getInt(start + 4) != 124
                || b.getInt(start + 76) != 32 || b.getInt(start + 84) != 0x35545844)
            throw new IOException("Expected a DXT5 surface");
        int width = b.getInt(start + 16), height = b.getInt(start + 12);
        return new Xtx.Surface(width, height, 16, 0, start + 128, b.limit() - start - 128, false);
    }
}
