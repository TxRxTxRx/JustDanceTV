package com.ggdd.dancetv;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class LegacyRoutingTest {
    private static final String NX = "cache/itf_cooked/nx/world/maps/";
    private static final String AUDIO = "world/maps/base/audio/track.ogg";
    @Rule public TemporaryFolder root = new TemporaryFolder();

    private LegacyLibrary.Pack pack(String name, String... pairs) throws IOException {
        File file = root.newFile(name);
        ByteArrayOutputStream index = new ByteArrayOutputStream();
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        DataOutputStream item = new DataOutputStream(index);
        for (int i = 0; i < pairs.length; i += 2) {
            String path = pairs[i];
            int slash = path.lastIndexOf('/') + 1;
            byte[] bytes = pairs[i + 1].getBytes(StandardCharsets.UTF_8);
            item.writeInt(0);
            item.writeInt(bytes.length);
            item.writeInt(0);
            item.writeLong(0);
            item.writeLong(payload.size());
            IpkTest.string(item, path.substring(0, slash));
            IpkTest.string(item, path.substring(slash));
            item.writeLong(0);
            payload.write(bytes);
        }
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(file))) {
            out.writeInt(0x50ec12ba);
            out.writeInt(5);
            out.writeInt(0);
            out.writeInt(48 + index.size());
            out.writeInt(pairs.length / 2);
            out.write(new byte[28]);
            index.writeTo(out);
            payload.writeTo(out);
        }
        return new LegacyLibrary.Pack(file, null);
    }

    private static LegacyLibrary scan(LegacyLibrary.Pack... packs) {
        return LegacyLibrary.scan(Arrays.asList(packs), null, null);
    }

    private LegacyLibrary.Pack alternate(String name) throws Exception {
        return pack(name,
                NX + "alt/songdesc.tpl.ckd", "{COMPONENTS:[{Title:'Alternate'}]}",
                NX + "alt/audio/alt_audio.isc.ckd", "world/maps/base/audio/base_musictrack.tpl",
                NX + "alt/timeline/alt.dtape.ckd", "{Clips:[]}",
                "world/maps/alt/videoscoach/alt.webm", "video",
                "world/maps/alt/autodance/track.ogg", "preview");
    }

    private static final String TEMPLATE = NX + "base/audio/base_musictrack.tpl.ckd";
    private static final String TRACK = "{COMPONENTS:[{trackData:{Path:'World/Maps/Base/Audio/Track.ogg',"
            + "Structure:{markers:[0,480]}}}]}";

    @Test public void resolvesArbitraryNamesAndDropsTheChartIfItsMainTrackDisappears() throws Exception {
        LegacyLibrary.Pack chart = alternate("新舞谱 01.IPK");
        LegacyLibrary.Pack template = pack("另一首歌.ipk", TEMPLATE, TRACK);
        LegacyLibrary.Pack music = pack("补充音轨.ipk", AUDIO, "OggS");
        LegacyLibrary library = scan(music, chart, template);
        LegacyLibrary.Chart alt = library.charts.get("alt");
        try (Ipk ipk = alt.open()) {
            assertSame(music, alt.music(ipk).audio.pack);
            assertTrue(alt.preview().path.contains("/autodance/"));
        }
        LegacyLibrary missing = scan(chart, template);
        assertTrue(missing.charts.isEmpty());
        assertTrue(missing.issues.toString().contains(AUDIO));
        LegacyLibrary ambiguous = scan(chart, template, music, pack("patch_nx.ipk", AUDIO, "duplicate"));
        assertTrue(ambiguous.charts.isEmpty());
        assertTrue(ambiguous.issues.toString().contains("资源路径重复"));
    }

    private LegacyLibrary.Pack standard(String name, String id) throws Exception {
        String dir = "world/maps/" + id + "/";
        return pack(name, dir + "songdesc.tpl.ckd", "{COMPONENTS:[{Title:'Pulse',Artist:'Test'}]}",
                dir + "musictrack.tpl.ckd", "{COMPONENTS:[{trackData:{structure:{markers:[0,480]}}}]}",
                dir + "pulse.dtape.ckd", "{Clips:[]}", dir + "pulse.ogg", "OggS",
                dir + "pulse.webm", "video");
    }

    @Test public void detectsRootPackageChangesAndIgnoresMacMetadata() throws Exception {
        LegacyLibrary.Pack song = standard("自定义.IPK", "pulse");
        LegacyLibrary.Snapshot snapshot = new LegacyLibrary.Snapshot();
        snapshot.record(song);
        root.newFile("._自定义.IPK");
        root.newFile("secure_fat.gf");
        root.newFolder("other.ipk");
        assertFalse(snapshot.changed(root.getRoot(), null));
        File extra = root.newFile("more.ipk");
        assertTrue(snapshot.changed(root.getRoot(), null));
        assertTrue(extra.delete());
        assertFalse(snapshot.changed(root.getRoot(), null));
        try (FileOutputStream out = new FileOutputStream(song.file, true)) {
            out.write(0);
        }
        assertTrue(snapshot.changed(root.getRoot(), null));
        snapshot.record(song);
        assertFalse(snapshot.changed(root.getRoot(), null));
        assertTrue(song.file.delete());
        assertTrue(snapshot.changed(root.getRoot(), null));
    }

    @Test public void doesNotBorrowAssetsFromOtherFoldersOrUsePreviewAsFullTrack() throws Exception {
        LegacyLibrary.Pack chart = alternate("alt.ipk");
        LegacyLibrary.Pack track = pack("track.ipk", TEMPLATE, TRACK, AUDIO, "OggS");
        File moved = new File(root.newFolder("other"), track.name);
        assertTrue(track.file.renameTo(moved));
        assertTrue(scan(chart, new LegacyLibrary.Pack(moved, null)).charts.isEmpty());
        LegacyLibrary.Pack preview = pack("preview.ipk", "songdesc.tpl.ckd", "{COMPONENTS:[{}]}",
                "dance.dtape.ckd", "{Clips:[]}", "musictrack.tpl.ckd", TRACK,
                "preview.ogg", "OggS", "dance.webm", "video");
        assertTrue(scan(preview).issues.toString().contains("主音轨"));
    }

    @Test public void mergesCopiesByIdButKeepsSameTitleVariantsOutsideTheSku() throws Exception {
        LegacyLibrary.Pack a = standard("a.ipk", "Pulse");
        LegacyLibrary.Pack copy = standard("copy.ipk", "pulse");
        LegacyLibrary.Pack alt = standard("bundle_05_nx.ipk", "pulseAlt");
        LegacyLibrary.Pack sku = pack("sku_nx.ipk",
                "cache/itf_cooked/nx/world/skuscenes/skuscene_maps_pc_all.isc.ckd", "world/maps/pulse/");
        LegacyLibrary lib = scan(copy, sku, alt, a);
        assertTrue(lib.issues.toString(), lib.issues.isEmpty());
        assertEquals(2, lib.charts.size());
        assertEquals(1, lib.duplicates);
        assertSame(a, lib.charts.get("pulse").pack);
        assertSame(alt, lib.charts.get("pulsealt").pack);
        assertSame(copy, scan(copy, alt).charts.get("pulse").pack);
        try (Ipk ipk = lib.charts.get("pulse").open()) {
            assertSame(a, lib.charts.get("pulse").music(ipk).audio.pack);
        }
    }

    @Test public void ignoresBrokenAndIncompletePacksWithoutBlockingOtherCharts() throws Exception {
        LegacyLibrary.Pack broken = new LegacyLibrary.Pack(root.newFile("broken.ipk"), null);
        LegacyLibrary.Pack incomplete = pack("empty.ipk", NX + "pulse/songdesc.tpl.ckd", "{COMPONENTS:[{}]}");
        LegacyLibrary.Pack good = standard("valid.ipk", "pulse");
        LegacyLibrary lib = scan(broken, incomplete, good);
        assertEquals(1, lib.charts.size());
        assertSame(good, lib.charts.get("pulse").pack);
        assertEquals(2, lib.issues.size());
        assertTrue(lib.issues.toString().contains("broken.ipk"));
        assertTrue(lib.issues.toString().contains("empty.ipk"));
    }

    @Test public void duplicateFullPackagesDoNotBreakCrossPackageReferences() throws Exception {
        LegacyLibrary.Pack alt = alternate("other.ipk");
        String[] data = {TEMPLATE, TRACK, AUDIO, "OggS",
                NX + "base/songdesc.tpl.ckd", "{COMPONENTS:[{Title:'Base'}]}",
                NX + "base/timeline/base.dtape.ckd", "{Clips:[]}",
                "world/maps/base/videoscoach/base.webm", "video"};
        LegacyLibrary.Pack first = pack("A.ipk", data);
        LegacyLibrary lib = scan(pack("B.ipk", data), alt, first);
        assertEquals(2, lib.charts.size());
        assertEquals(1, lib.duplicates);
        try (Ipk ipk = lib.charts.get("alt").open()) {
            assertSame(first, lib.charts.get("alt").music(ipk).audio.pack);
        }
    }

    @Test public void acceptsSidecarVideoAndReportsItsAbsenceOnRescan() throws Exception {
        LegacyLibrary.Pack data = pack("flat.ipk", "songdesc.tpl.ckd", "{COMPONENTS:[{MapName:'Flat'}]}",
                "dance.dtape.ckd", "{Clips:[]}", "musictrack.tpl.ckd", TRACK, "sound.ogg", "OggS");
        LegacyLibrary.Pack side = new LegacyLibrary.Pack(root.newFile("flat.mp4"), null);
        LegacyLibrary lib = LegacyLibrary.scan(Arrays.asList(data), (p, dir, multi) -> side, null);
        assertSame(side, lib.charts.get("flat").sidecar);
        assertTrue(scan(data).issues.toString().contains("视频"));
    }

    @Test public void pictureLookupRespectsScopeAndRejectsAmbiguousPatches() throws Exception {
        LegacyLibrary.Pack song = standard("song.ipk", "pulse");
        String path = "world/maps/base/timeline/pictos/arm.png.ckd";
        LegacyLibrary.Pack patch = pack("images.ipk", "cache/itf_cooked/nx/" + path, "picture");
        LegacyLibrary.Pack second = pack("second.ipk", path, "other");
        LegacyLibrary.Chart chart = scan(song, patch, second).charts.get("pulse");
        assertThrows(IOException.class, () -> chart.pictures.find(song, path));
        assertSame(second, chart.pictures.find(second, path).pack);
        File moved = new File(root.newFolder("unrelated"), second.name);
        assertTrue(second.file.renameTo(moved));
        LegacyLibrary.Chart isolated = scan(song, patch, new LegacyLibrary.Pack(moved, null)).charts.get("pulse");
        try (Ipk ipk = isolated.open()) {
            LegacyLibrary.Asset picture = isolated.pictures.find(song, path.toUpperCase(java.util.Locale.ROOT));
            assertSame(patch, picture.pack);
            assertArrayEquals("picture".getBytes(StandardCharsets.UTF_8), picture.read(song, ipk, 100));
        }
    }

    @Test public void cachedUnresolvedChartRecoversWhenAudioArrivesAndDropsWhenRemoved() throws Exception {
        PackIndexTest.Cache cache = new PackIndexTest.Cache();
        LegacyLibrary.Pack chart = alternate("alt.ipk");
        LegacyLibrary.Pack template = pack("beat.ipk", TEMPLATE, TRACK);
        LegacyLibrary missing = LegacyLibrary.scan(Arrays.asList(chart, template), null, null, cache);
        assertTrue(missing.charts.isEmpty());
        LegacyLibrary.Pack audio = pack("audio.ipk", AUDIO, "OggS");
        audio.stamp();
        LegacyLibrary ready = LegacyLibrary.scan(Arrays.asList(chart, template, audio), null, null, cache);
        assertEquals(2, ready.reused);
        assertSame(audio, ready.charts.get("alt").audio.pack);
        ready.charts.get("alt").verifyMedia();
        assertTrue(audio.file.delete());
        assertThrows(IOException.class, () -> ready.charts.get("alt").verifyMedia());
        LegacyLibrary removed = LegacyLibrary.scan(Arrays.asList(chart, template), null, null, cache);
        assertEquals(2, removed.reused);
        assertEquals(missing.issues, removed.issues);
    }

    @Test public void originalPlaylistOverridesByNameAndPreservesOrderAndDuplicates() throws Exception {
        String path = "cache/itf_cooked/nx/enginedata/gameconfig/playlists.json.ckd";
        LegacyLibrary.Pack base = pack("bundle_nx.ipk", path, "{playlists:{hits:{maps:['ONE']}}}");
        LegacyLibrary.Pack patch = pack("patch_nx.ipk", path, "{playlists:{hits:{maps:['B','a','B']}}}");
        LegacyLibrary.Playlist list = scan(patch, base).playlists.get("hits");
        assertSame(patch, list.source);
        assertEquals(Arrays.asList("b", "a", "b"), list.maps);
        assertEquals(Arrays.asList("one"), scan(base).playlists.get("hits").maps);
    }
}
