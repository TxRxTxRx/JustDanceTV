package com.ggdd.dancetv;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Cache the inputs to resource resolution. A missing reference may become valid in a later scan. */
final class PackIndex {
    interface Store {
        PackIndex get(LegacyLibrary.Pack pack) throws IOException;
        void put(LegacyLibrary.Pack pack, PackIndex data) throws IOException;
    }

    final List<Ipk.Entry> entries = new ArrayList<>();
    final Map<Ipk.Entry, String> values = new IdentityHashMap<>();
    final Map<Ipk.Entry, String> errors = new IdentityHashMap<>();

    String value(Ipk.Entry entry) throws IOException {
        if (errors.containsKey(entry)) throw new IOException(errors.get(entry));
        String result = values.get(entry);
        if (result == null) throw new IOException("缺少资源记录 " + entry.path);
        return result;
    }

    // Each SQLite row stays well below the Android CursorWindow limit.
    byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(bytes)))) {
            out.writeInt(entries.size());
            for (Ipk.Entry e : entries) {
                out.writeUTF(e.path);
                out.writeLong(e.offset);
                out.writeLong(e.stored);
                out.writeLong(e.size);
                out.writeBoolean(e.compressed);
                String text = errors.containsKey(e) ? errors.get(e) : values.get(e);
                out.writeByte(text == null ? 0 : errors.containsKey(e) ? 2 : 1);
                if (text != null) {
                    byte[] value = text.getBytes(StandardCharsets.UTF_8);
                    out.writeInt(value.length);
                    out.write(value);
                }
            }
        }
        return bytes.toByteArray();
    }

    static PackIndex decode(byte[] bytes, long length) throws IOException {
        PackIndex result = new PackIndex();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(new ByteArrayInputStream(bytes))))) {
            int count = in.readInt();
            if (count < 0 || count > 100000) throw new IOException("索引条目数无效");
            for (int i = 0; i < count; i++) {
                Ipk.Entry e = new Ipk.Entry(in.readUTF(), in.readLong(), in.readLong(), in.readLong(), in.readBoolean());
                if (e.offset < 0 || e.stored < 0 || e.size < 0 || e.offset > length - e.stored
                        || (!e.compressed && e.size != e.stored)) throw new IOException("索引位置越界");
                result.entries.add(e);
                int type = in.readUnsignedByte();
                if (type == 0) continue;
                int size = in.readInt();
                if (type > 2 || size < 0 || size > 8000000) throw new IOException("索引字段无效");
                byte[] data = new byte[size];
                in.readFully(data);
                (type == 2 ? result.errors : result.values).put(e, new String(data, StandardCharsets.UTF_8));
            }
            if (in.read() != -1) throw new IOException("索引长度不匹配");
        }
        return result;
    }
}
