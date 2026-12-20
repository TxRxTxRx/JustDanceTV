package com.ggdd.dancetv;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Proxy;
import jcifs.SmbRandomAccess;
import org.junit.Test;
import static org.junit.Assert.*;

public class IpkTest {
    static void string(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    static File archive(String first, String second, long offset) throws IOException {
        File file = File.createTempFile("archive", ".ipk");
        file.deleteOnExit();
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(file))) {
            out.writeInt(0x50ec12ba);
            out.writeInt(5);
            out.writeInt(0);
            out.writeInt(92 + first.length() + second.length());
            out.writeInt(1);
            out.write(new byte[32]);
            out.writeInt(1);
            out.writeInt(0);
            out.writeLong(0);
            out.writeLong(offset);
            string(out, first);
            string(out, second);
            out.writeLong(0);
            out.writeByte(42);
        }
        return file;
    }

    @Test public void readsBothPathOrdersAndRootFiles() throws Exception {
        for (String dir : new String[]{"world/maps/song/", ""}) {
            String name = "songdesc.tpl.ckd";
            for (boolean reversed : new boolean[]{false, true}) {
                try (Ipk ipk = new Ipk(archive(reversed ? dir : name, reversed ? name : dir, 0))) {
                    assertEquals(dir + name, ipk.entries.get(0).path);
                    assertArrayEquals(new byte[]{42}, ipk.read(ipk.find(name), 1));
                }
            }
        }
    }

    @Test public void smbShortReadsPreserveEntryBoundariesAndCloseTheHandle() throws Exception {
        File file = archive("world/maps/song/", "songdesc.tpl.ckd", 0);
        RandomAccessFile input = new RandomAccessFile(file, "r");
        SmbRandomAccess remote = (SmbRandomAccess) Proxy.newProxyInstance(
                SmbRandomAccess.class.getClassLoader(), new Class<?>[]{SmbRandomAccess.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "length": return input.length();
                        case "seek": input.seek((Long) args[0]); return null;
                        case "read": return input.read((byte[]) args[0], (int) args[1], Math.min(3, (int) args[2]));
                        case "close": input.close(); return null;
                        default: throw new AssertionError(method);
                    }
                });
        try (Ipk ipk = new Ipk(remote)) {
            assertArrayEquals(new byte[]{42}, ipk.read(ipk.find("songdesc.tpl.ckd"), 1));
        }
        assertFalse(input.getChannel().isOpen());
    }

    @Test public void rejectsInvalidPathsAndOffsets() throws Exception {
        for (File file : new File[]{archive("../", "file", 0), archive("a/", "b/", 0),
                archive("a/", "file", Long.MAX_VALUE), archive("file", "", -1)}) {
            assertThrows(IOException.class, () -> new Ipk(file));
        }
    }
}
