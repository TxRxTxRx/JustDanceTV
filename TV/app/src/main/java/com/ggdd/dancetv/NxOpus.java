package com.ggdd.dancetv;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Remux the 48 kHz, 20 ms Opus packets in Legacy NX audio without decoding them. */
final class NxOpus {
    interface Reader {
        int read(long position, byte[] bytes, int offset, int length) throws IOException;
    }

    static boolean isNx(Reader reader) throws IOException {
        byte[] magic = new byte[4];
        readFully(reader, 0, magic, 4);
        switch (ByteBuffer.wrap(magic).getInt()) {
            case 0x4f676753: return false; // OggS
            case 0x52414b49: return true;  // RAKI
            default: throw new IOException("无法识别主音轨格式");
        }
    }

    private static void readFully(Reader reader, long pos, byte[] dst, int count) throws IOException {
        for (int offset = 0; offset < count;) {
            int n = reader.read(pos + offset, dst, offset, count - offset);
            if (n <= 0) throw new EOFException("主音轨不完整");
            offset += n;
        }
    }

    private static void require(boolean ok) throws IOException {
        if (!ok) throw new IOException("NX Opus 音轨格式不支持或数据不完整");
    }

    static void remux(Reader reader, long length, OutputStream out) throws IOException {
        require(length >= 128 && length <= 64_000_000);
        byte[] buf = new byte[65536];
        readFully(reader, 0, buf, (int) Math.min(length, buf.length));
        ByteBuffer header = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        require(header.getInt(0) == 0x494b4152 && header.getInt(12) == 0x2020784e);
        int data = header.getInt(20), chunks = header.getInt(24);
        require(chunks > 0 && chunks <= 64 && data >= 32 + chunks * 12
                && data <= buf.length - 40 && data + 40 < length);
        int samples = 0;
        for (int i = 32; i < 32 + chunks * 12; i += 12) {
            if (header.getInt(i) == 0x6e496441) { // AdIn
                int at = header.getInt(i + 4);
                require(at >= 0 && at <= data - 4 && header.getInt(i + 8) == 4);
                samples = header.getInt(at);
            }
        }
        int channels = buf[data + 9], skip = header.getInt(data + 28);
        require(samples > 0 && skip >= 0 && skip <= 65535 && (channels == 1 || channels == 2)
                && header.getInt(data) == 0x80000001 && header.getInt(data + 12) == 48000
                && header.getInt(data + 16) == 32 && header.getInt(data + 32) == 0x80000004
                && header.getInt(data + 36) == length - data - 40);
        Page page = new Page(out);
        ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        head.put("OpusHead".getBytes(StandardCharsets.US_ASCII)).put((byte) 1).put((byte) channels)
                .putShort((short) skip).putInt(48000).putShort((short) 0).put((byte) 0);
        page.add(head.array(), 0, 19);
        page.flush(2, 0);
        byte[] tags = ByteBuffer.allocate(16).put("OpusTags".getBytes(StandardCharsets.US_ASCII)).array();
        page.add(tags, 0, tags.length);
        page.flush(0, 0);

        int pos = data + 40, available = (int) Math.min(length, buf.length);
        long consumed = pos, decoded = 0, end = (long) samples + skip;
        while (consumed < length) {
            if (available - pos < 1284 && available - pos < length - consumed) {
                available = (int) Math.min(length - consumed, buf.length);
                readFully(reader, consumed, buf, available);
                pos = 0;
            }
            require(available - pos >= 9);
            int size = Integer.reverseBytes(header.getInt(pos));
            require(size > 0 && size <= 1276 && size <= available - pos - 8
                    && (buf[pos + 8] & 0xfb) == 0xf8);
            page.add(buf, pos + 8, size);
            pos += size + 8;
            consumed += size + 8;
            decoded += 960;
            // Some encoders pad the stream or include pre-skip in the declared sample count.
            if (decoded >= end || consumed == length) {
                require(decoded + 960 >= end);
                page.flush(4, Math.min(decoded, end));
                return;
            }
            if (page.packets == 32) page.flush(0, decoded);
        }
    }

    private static final class Page {
        private static final int[] CRC = new int[256];
        static {
            for (int i = 0; i < CRC.length; i++) {
                int n = i << 24;
                for (int b = 0; b < 8; b++) n = (n << 1) ^ (n < 0 ? 0x04c11db7 : 0);
                CRC[i] = n;
            }
        }

        private final OutputStream out;
        private final byte[] bytes = new byte[27 + 255 + 32 * 1276];
        private final ByteBuffer header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        private int sequence, segments, payload, packets;

        Page(OutputStream out) { this.out = out; }

        void add(byte[] data, int offset, int size) {
            System.arraycopy(data, offset, bytes, 282 + payload, size);
            payload += size;
            packets++;
            while (size >= 255) {
                bytes[27 + segments++] = (byte) 255;
                size -= 255;
            }
            bytes[27 + segments++] = (byte) size;
        }

        void flush(int flags, long granule) throws IOException {
            header.position(0);
            header.putInt(0x5367674f).put((byte) 0).put((byte) flags).putLong(granule)
                    .putInt(1).putInt(sequence++).putInt(0).put((byte) segments);
            System.arraycopy(bytes, 282, bytes, 27 + segments, payload);
            int size = 27 + segments + payload, crc = 0;
            for (int i = 0; i < size; i++) crc = (crc << 8) ^ CRC[((crc >>> 24) ^ bytes[i]) & 255];
            header.putInt(22, crc);
            out.write(bytes, 0, size);
            packets = segments = payload = 0;
        }
    }
}
