package com.ggdd.dancetv;

import java.io.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeNotNull;

public class PackIndexTest {
    static final class Cache implements PackIndex.Store {
        final Map<String, byte[]> bytes = new HashMap<>();
        final Map<String, Long> lengths = new HashMap<>();
        @Override public PackIndex get(LegacyLibrary.Pack pack) throws IOException {
            if (!bytes.containsKey(pack.name)) return null;
            pack.length = lengths.get(pack.name);
            return PackIndex.decode(bytes.get(pack.name), pack.length);
        }
        @Override public void put(LegacyLibrary.Pack pack, PackIndex data) throws IOException {
            bytes.put(pack.name, data.encode());
            lengths.put(pack.name, pack.length);
        }
    }

    @Test public void rejectsTruncationAndOutOfRangeOffsets() throws Exception {
        PackIndex data = new PackIndex();
        data.entries.add(new Ipk.Entry("song", 49, 50, 50, false));
        byte[] encoded = data.encode();
        assertThrows(IOException.class, () -> PackIndex.decode(encoded, 98));
        assertThrows(IOException.class, () -> PackIndex.decode(Arrays.copyOf(encoded, encoded.length - 2), 99));
    }

    @Test public void restoresOriginalPlaylistsAndMediaWithoutOpeningAnyArchive() throws Exception {
        String path = System.getenv("LEGACY_ROOT");
        assumeNotNull(path);
        Cache cache = new Cache();
        LegacyLibrary cold = LegacyLibrary.scan(LegacyLibraryTest.baseline(new File(path)), null, null, cache);
        assertTrue(cold.issues.toString(), cold.issues.isEmpty());
        assertEquals(1537, cold.charts.size());
        List<LegacyLibrary.Pack> offline = LegacyLibraryTest.baseline(new File(path, "offline"));
        LegacyLibrary warm = LegacyLibrary.scan(offline, null, null, cache);
        assertTrue(warm.issues.toString(), warm.issues.isEmpty());
        assertEquals(73, warm.reused);
        assertEquals(cold.charts.keySet(), warm.charts.keySet());
        assertEquals(45, warm.playlists.size());
        for (String key : cold.playlists.keySet()) {
            assertEquals(cold.playlists.get(key).maps, warm.playlists.get(key).maps);
        }
        assertEquals(63, warm.playlists.get("JustDance2025").maps.size());
        List<String> maps = warm.playlists.get("JustDance2026").maps;
        assertEquals(55, maps.size());
        assertTrue(maps.contains("loveagain"));
        assertFalse(maps.contains("intheend"));
        int cross = 0;
        for (LegacyLibrary.Chart chart : cold.charts.values()) {
            LegacyLibrary.Chart other = warm.charts.get(chart.id);
            assertEquals(chart.title, other.title);
            assertEquals(chart.original, other.original);
            assertEquals(chart.entries.size(), other.entries.size());
            compare(chart.video, other.video);
            compare(chart.audio, other.audio);
            compare(chart.template, other.template);
            if (other.audio.pack != other.pack) cross++;
        }
        assertEquals(49, cross);
        offline.removeIf(p -> p.name.equals("patch_nx.ipk"));
        LegacyLibrary base = LegacyLibrary.scan(offline, null, null, cache);
        assertEquals(15, base.playlists.size());
        assertFalse(base.playlists.containsKey("JustDance2026"));
    }

    private static void compare(LegacyLibrary.Asset a, LegacyLibrary.Asset b) {
        assertEquals(a.pack.name, b.pack.name);
        assertEquals(a.entry.path, b.entry.path);
        assertEquals(a.entry.offset, b.entry.offset);
        assertEquals(a.entry.size, b.entry.size);
        assertEquals(a.entry.stored, b.entry.stored);
        assertEquals(a.entry.compressed, b.entry.compressed);
    }
}
