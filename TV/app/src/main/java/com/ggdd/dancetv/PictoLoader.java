package com.ggdd.dancetv;

import java.io.IOException;
import java.util.*;
import org.json.JSONArray;

/** All reads for a song run serially on the picture worker. The player owns the open archive. */
final class PictoLoader {
    private final Ipk ipk;
    private final LegacyLibrary.Chart chart;
    final PictoAtlas atlas;
    private final Map<String, LegacyLibrary.Asset> resolved = new HashMap<>();
    private volatile boolean trimRequested;

    PictoLoader(Ipk ipk, LegacyLibrary.Chart chart, JSONArray clips) {
        this.ipk = ipk;
        this.chart = chart;
        atlas = new PictoAtlas(clips);
    }

    private LegacyLibrary.Asset find(String key) throws IOException {
        if (resolved.containsKey(key)) return resolved.get(key);
        LegacyLibrary.Asset image = chart == null ? null : chart.pictures.find(chart.pack, key);
        if (image == null) {
            try {
                image = new LegacyLibrary.Asset(chart == null ? null : chart.pack, ipk.find(key));
            } catch (IOException missing) {
                if (chart == null && atlas.path() == null) throw missing;
            }
        }
        resolved.put(key, image);
        return image;
    }

    void requestTrim() { trimRequested = true; }

    static final class Image {
        final byte[] png;
        final Xtx.Pixels pixels;
        final boolean montage, dds;

        Image(Xtx.Pixels tile) {
            pixels = tile;
            png = null;
            montage = true;
            dds = false;
        }

        Image(byte[] data) throws IOException {
            montage = false;
            if (data.length >= 8 && data[0] == (byte) 0x89 && data[1] == 'P'
                    && data[2] == 'N' && data[3] == 'G') {
                png = data;
                pixels = null;
                dds = false;
            } else {
                png = null;
                Xtx.Surface surface = Xtx.header(data, data.length, false);
                dds = surface.blockHeight == 0;
                pixels = Xtx.decodeBlocks(surface, data, true);
            }
        }

        boolean visible() {
            if (png != null) return true;
            for (int pixel : pixels.argb) if ((pixel >>> 24) > 12) return true;
            return false;
        }
    }

    // Some variants keep the base map in PictoPath after moving all images into their own folder.
    private LegacyLibrary.Asset localVariant(String path) throws IOException {
        if (chart == null) return null;
        String key = path.toLowerCase(Locale.ROOT);
        int start = key.indexOf("/timeline/pictos/");
        if (start < 0 || !key.startsWith("world/maps/")) return null;
        String sibling = chart.dir + key.substring(start + 1) + ".ckd";
        LegacyLibrary.Asset local = chart.pictures.find(chart.pack, sibling);
        return local != null && local.pack == chart.pack ? local : null;
    }

    Image load(String path) throws IOException {
        if (trimRequested) {
            trimRequested = false;
            atlas.trim();
        }
        String key = path + ".ckd";
        LegacyLibrary.Asset image = find(key);
        if (image == null) image = localVariant(path);
        LegacyLibrary.Pack current = chart == null ? null : chart.pack;
        if (image != null) {
            Image decoded = new Image(image.read(current, ipk, 4_000_000));
            if (!decoded.visible() && path.toLowerCase(Locale.ROOT).endsWith(".tga")) {
                LegacyLibrary.Asset alternate = find(path.substring(0, path.length() - 4) + ".png.ckd");
                if (alternate != null && alternate.pack == image.pack) {
                    decoded = new Image(alternate.read(current, ipk, 4_000_000));
                    if (decoded.visible()) resolved.put(key, alternate);
                }
            }
            if (!decoded.visible()) throw new Missing(path);
            return decoded;
        }
        LegacyLibrary.Asset sheet = atlas.path() == null ? null : find(atlas.path());
        if (sheet == null) throw new Missing(path);
        if (sheet.pack == current) return new Image(atlas.read(ipk, sheet.entry, path));
        try (Ipk other = sheet.pack.open(Collections.singleton(sheet.entry))) {
            return new Image(atlas.read(other, sheet.entry, path));
        }
    }

    static final class Missing extends IOException {
        Missing(String path) { super(path); }
    }

    static int ahead(boolean buffering, long bufferedMs, boolean lowMemory) {
        if (buffering) return 0;
        if (lowMemory || bufferedMs < 5000) return 6000;
        return (int) Math.max(10000, Math.min(15000, bufferedMs));
    }

    static final class Retries {
        private final Map<String, Integer> attempts = new HashMap<>();
        private final Map<String, Long> retryAt = new HashMap<>();

        boolean ready(String path, long now) {
            Long next = retryAt.get(path);
            return next == null || now >= next;
        }

        void failed(String path, long now, boolean permanent) {
            Integer count = attempts.get(path);
            int n = count == null ? 1 : count + 1;
            attempts.put(path, n);
            retryAt.put(path, permanent || n >= 3 ? Long.MAX_VALUE : now + 250L * n);
        }

        void success(String path) {
            attempts.remove(path);
            retryAt.remove(path);
        }
    }
}
