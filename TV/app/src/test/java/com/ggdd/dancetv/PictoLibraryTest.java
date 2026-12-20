package com.ggdd.dancetv;

import java.io.*;
import java.util.*;
import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeNotNull;

public class PictoLibraryTest {
    @Test public void everyLegacyPlus32Picture() throws Exception {
        String root = System.getenv("LEGACY_ROOT");
        assumeNotNull(root);
        LegacyLibrary lib = LegacyLibrary.scan(LegacyLibraryTest.baseline(new File(root)), null, null);
        assertEquals(1537, lib.charts.size());
        int atlas = 0, ddsCount = 0, xtx = 0;
        List<String> missing = new ArrayList<>(), empty = new ArrayList<>(), blank = new ArrayList<>();
        int crossed = 0, affected = 0, sheets = 0, ddsMaps = 0, omitted = 0, cues = 0;
        for (LegacyLibrary.Chart chart : lib.charts.values()) {
            try (Ipk ipk = chart.open()) {
                JSONArray clips = new JSONObject(new String(ipk.read(ipk.find(chart.dir, ".dtape.ckd"),
                        4_000_000), "UTF-8")).getJSONArray("Clips");
                PictoLoader loader = new PictoLoader(ipk, chart, clips);
                Set<String> seen = new HashSet<>();
                int prior = missing.size(), tiles = atlas, dds = ddsCount;
                int dimmestGold = Integer.MAX_VALUE, brightestNormal = 0;
                boolean outsideView = false;
                for (int i = 0; i < clips.length(); i++) {
                    JSONObject clip = clips.getJSONObject(i);
                    if (!"PictogramClip".equals(clip.optString("__class")) || clip.optInt("IsActive", 1) == 0) continue;
                    cues++;
                    String path = clip.getString("PictoPath");
                    if (!seen.add(path)) continue;
                    LegacyLibrary.Asset asset = chart.pictures.find(chart.pack, path + ".ckd");
                    if (asset != null && asset.pack != chart.pack) crossed++;
                    if (asset != null && !chart.entries.contains(asset.entry)) outsideView = true;
                    try {
                        PictoLoader.Image image = loader.load(path);
                        if (image.montage) atlas++;
                        else if (image.dds) ddsCount++;
                        else xtx++;
                        Xtx.Pixels pixels = image.pixels;
                        assertNotNull(path, pixels);
                        if (image.montage) {
                            int gold = 0;
                            for (int color : pixels.argb) {
                                if ((color >>> 24) > 12 && (color >> 16 & 255) > 190
                                        && (color >> 8 & 255) > 100 && (color & 255) < 100) gold++;
                            }
                            if (path.toLowerCase(Locale.ROOT).contains("gold"))
                                dimmestGold = Math.min(dimmestGold, gold);
                            else brightestNormal = Math.max(brightestNormal, gold);
                        }
                        boolean visible = false;
                        for (int color : pixels.argb) {
                            if ((color >>> 24) > 12) { visible = true; break; }
                        }
                        if (!visible) blank.add(chart.id + "/" + path);
                    } catch (PictoLoader.Missing ex) {
                        missing.add(chart.id + "/" + path);
                    }
                }
                if (seen.isEmpty()) empty.add(chart.id);
                if (missing.size() > prior) affected++;
                if (atlas > tiles) {
                    sheets++;
                    assertTrue(chart.id + " gold " + dimmestGold + " other " + brightestNormal,
                            dimmestGold < Integer.MAX_VALUE && dimmestGold > brightestNormal);
                }
                if (ddsCount > dds) ddsMaps++;
                if (outsideView) omitted++;
            } catch (Exception ex) {
                throw new AssertionError(chart.id, ex);
            }
        }
        System.out.printf("cues=%d xtx=%d dds=%d (%d charts) montage=%d (%d charts) cross=%d outsideView=%d%n",
                cues, xtx, ddsCount, ddsMaps, atlas, sheets, crossed, omitted);
        System.out.println("Missing " + missing + " Empty " + empty + " Transparent " + blank);
        assertEquals(16, sheets);
        assertEquals(21, ddsMaps);
        assertEquals(31, crossed);
        assertEquals(6, empty.size());
        assertTrue(missing.toString(), missing.isEmpty());
        assertEquals(0, affected);
        assertEquals(198409, cues);
        assertEquals(809, atlas);
        assertEquals(1009, ddsCount);
        assertTrue(blank.toString(), blank.isEmpty());
    }
}
