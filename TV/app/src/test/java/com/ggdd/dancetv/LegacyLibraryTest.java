package com.ggdd.dancetv;

import java.io.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeNotNull;

public class LegacyLibraryTest {
    private static File root(String key) {
        String value = System.getenv(key);
        assumeNotNull(value);
        return new File(value);
    }

    @Test public void standaloneBundleResolvesTheFullDuet() throws Exception {
        File file = new File(root("LEGACY_ROOT"), "bundle_00_nx.ipk");
        LegacyLibrary lib = LegacyLibrary.scan(Collections.singletonList(
                new LegacyLibrary.Pack(file, null)), null, null);
        assertEquals(20, lib.charts.size());
        LegacyLibrary.Chart chart = lib.charts.get("24k");
        try (Ipk ipk = chart.open()) {
            assertEquals("2", chart.coaches);
            assertTrue(chart.music(ipk).audio.entry.path.toLowerCase(Locale.ROOT)
                    .endsWith("/24k/audio/24k.wav.ckd"));
        }
    }

    static List<LegacyLibrary.Pack> baseline(File folder) {
        // The live Library can also contain unrelated downloads. Keep the 3.2 baseline stable.
        List<LegacyLibrary.Pack> packs = new ArrayList<>();
        for (int i = 0; i <= 64; i++) {
            String name = String.format(Locale.ROOT, "bundle_%02d_nx.ipk", i);
            packs.add(new LegacyLibrary.Pack(new File(folder, name), null));
        }
        for (String name : Arrays.asList("bundle_30a", "bundle_31a", "bundle_41a", "bundle_42a",
                "bundle_59a", "bundle", "patch", "sku")) {
            packs.add(new LegacyLibrary.Pack(new File(folder, name + "_nx.ipk"), null));
        }
        return packs;
    }

    @Test public void resolvesEveryLegacyPlus32Chart() throws Exception {
        List<LegacyLibrary.Pack> packs = baseline(root("LEGACY_ROOT"));
        LegacyLibrary lib = LegacyLibrary.scan(packs, null, null);
        assertTrue(lib.issues.toString(), lib.issues.isEmpty());
        assertEquals(1537, lib.charts.size());
        int cross = 0, ogg = 0, nx = 0;
        for (LegacyLibrary.Chart chart : lib.charts.values()) {
            try (Ipk ipk = chart.open()) {
                assertNotNull(chart.video);
                assertNotNull(ipk.find(chart.dir, ".dtape.ckd"));
                LegacyLibrary.Music music = chart.music(ipk);
                assertTrue(chart.id, music.structure.getJSONArray("markers").length() > 1);
                LegacyLibrary.Asset audio = music.audio;
                if (audio.pack != chart.pack) cross++;
                if (chart.id.equals("sidetoalt")) assertTrue(audio.entry.path.contains("/sideto/"));
                assertFalse(audio.entry.compressed);
                try (RandomAccessFile input = new RandomAccessFile(audio.pack.file, "r")) {
                    NxOpus.Reader reader = (pos, bytes, offset, count) -> {
                        input.seek(audio.entry.offset + pos);
                        return input.read(bytes, offset, (int) Math.min(count, audio.entry.size - pos));
                    };
                    if (NxOpus.isNx(reader)) {
                        NxOpus.remux(reader, audio.entry.size, new OutputStream() {
                            @Override public void write(int value) {}
                            @Override public void write(byte[] bytes, int offset, int count) {}
                        });
                        nx++;
                    } else ogg++;
                }
            } catch (Exception ex) {
                throw new AssertionError(chart.id, ex);
            }
        }
        assertTrue(lib.charts.containsKey("thatpoweralt2"));
        assertEquals(0, lib.duplicates);
        assertEquals(49, cross);
        assertEquals(1181, ogg);
        assertEquals(356, nx);
    }
}
