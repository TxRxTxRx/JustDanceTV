package com.ggdd.dancetv;

import java.io.File;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeNotNull;

public class AlbumsTest {
    @Test public void backgroundPoolStaysInsideCardAndPreservesPlaylistOrder() {
        Albums<String> albums = new Albums<>();
        albums.add("a", 1, "a", true);
        albums.add("b", 2, "b", true);
        albums.add("kidsabc", 0, "kids", false);
        albums.add("fan", 9999, "fan", false);
        albums.finish(Collections.emptyMap(), Collections.emptyList());
        albums.songs.get("1").addAll(Arrays.asList("c", "a"));
        ArrayList<String> pool = albums.backgroundCandidates(Albums.MAIN);
        Collections.sort(pool);
        assertEquals(Arrays.asList("a", "b", "c"), pool);
        assertEquals(Collections.singletonList("kids"), albums.backgroundCandidates(Albums.KIDS));
        assertEquals(Collections.singletonList("fan"), albums.backgroundCandidates(Albums.FAN));
        assertEquals(2, albums.backgroundCandidates("1").size());
        assertEquals(Arrays.asList("a", "c", "a"), albums.songs.get("1"));
        assertTrue(albums.backgroundCandidates("missing").isEmpty());
    }

    @Test public void aliasesAreScopedAndNeverReplacePresentRoutines() {
        Set<String> ids = new HashSet<>(Arrays.asList("cardiaccaress", "jdcbarbarbar", "diamonds",
                "diamondsalt", "darkhorse", "callmemaybe", "gonnamake"));
        assertEquals("cardiaccaress", Albums.resolve("JustDance3", "cardiaccaressh", ids));
        assertEquals("jdcbarbarbar", Albums.resolve(Albums.MARATHON, "jdcbarbapptrbar", ids));
        assertNull(Albums.resolve("Other", "jdcbarbapptrbar", ids));
        for (String raw : Arrays.asList("cardiaccaressh", "jdcbarbapptrbar", "diamondsmu",
                "callmemaybear", "darkhorsemu", "gonnamakear", "dancinginmyroom")) {
            if (!raw.equals("cardiaccaressh") && !raw.equals("jdcbarbapptrbar"))
                assertNull(Albums.resolve("JD22_Playlist_PL_JD22_SKU_Colors_Splashing", raw, ids));
            ids.add(raw);
            assertEquals(raw, Albums.resolve("JustDance3", raw, ids));
            assertEquals(raw, Albums.resolve(Albums.MARATHON, raw, ids));
        }
    }

    @Test public void legacyAlbumsPreserveOriginalOrderAndSeparateSpecialEditions() {
        String path = System.getenv("LEGACY_ROOT");
        assumeNotNull(path);
        LegacyLibrary lib = LegacyLibrary.scan(LegacyLibraryTest.baseline(new File(path)), null, null);
        Albums<String> albums = new Albums<>();
        for (LegacyLibrary.Chart c : lib.charts.values())
            albums.add(c.id, c.original.isEmpty() ? 0 : Integer.parseInt(c.original), c.id, false);
        Albums<String> primary = new Albums<>();
        for (LegacyLibrary.Chart c : lib.charts.values())
            primary.add(c.id, c.original.isEmpty() ? 0 : Integer.parseInt(c.original), c.id, false);
        primary.finish(Collections.emptyMap(), Collections.emptyList());
        List<String> charts = new ArrayList<>();
        for (String key : SongSections.primaryKeys(primary, false)) charts.addAll(primary.songs.get(key));
        assertEquals(lib.charts.size(), charts.size());
        assertEquals(lib.charts.keySet(), new HashSet<>(charts));
        albums.finish(lib.playlists, Collections.emptyList());
        assertEquals(9, albums.home.size());
        assertEquals(17, albums.folders.get(Albums.MAIN).size());
        assertEquals("2026", albums.folders.get(Albums.MAIN).get(0));
        assertEquals(5, albums.folders.get(Albums.REGION).size());
        assertEquals(4, albums.songs.get("Just Dance Kids").size());
        assertEquals(5, albums.songs.get("Just Dance Kids 2").size());
        assertEquals(11, albums.songs.get("Just Dance Kids 2014").size());
        assertEquals(3, albums.songs.get("Just Dance: Disney Party").size());
        assertEquals(1, albums.songs.get("Just Dance: Disney Party 2").size());
        assertEquals(21, albums.songs.get("ABBA: You Can Dance").size());
        assertEquals(13, albums.songs.get("Michael Jackson: The Experience").size());
        assertEquals(48, albums.songs.get(Albums.FAN).size());
        assertEquals(2, albums.songs.get(Albums.SPECIAL).size());
        assertTrue(albums.songs.get(Albums.SPECIAL).containsAll(Arrays.asList("milliontimesbetter", "texasholdem")));
        for (String key : Arrays.asList("JustDance2025", "JustDance2026", "chunjie"))
            assertEquals(lib.playlists.get(key).maps, albums.songs.get(Albums.PLAY + key));
        assertEquals(61, albums.songs.get("playlist/JustDance3").size());
        assertEquals(92, albums.songs.get(Albums.PLAY + Albums.MARATHON).size());
        assertEquals(36, albums.songs.get("playlist/JD22_Playlist_PL_JD22_SKU_Colors_Splashing").size());
        Set<String> covered = new HashSet<>();
        for (List<String> list : albums.songs.values()) covered.addAll(list);
        assertEquals(lib.charts.keySet(), covered);
    }
}
