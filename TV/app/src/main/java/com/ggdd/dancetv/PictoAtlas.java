package com.ggdd.dancetv;

import java.io.IOException;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** One montage per dance tape. The last row can be short, but all rows fill the texture height. */
final class PictoAtlas {
    private static final int TILE = 256 * 1024;
    private static final int COLUMNS = 8;
    private final Map<String, Integer> indices = new HashMap<>();
    private final LinkedHashMap<Integer, byte[]> tiles = new LinkedHashMap<>(16, 0.75f, true);
    private int rows;
    private String montage;
    private Xtx.Surface surface;

    PictoAtlas(JSONArray clips) {
        SortedSet<String> paths = new TreeSet<>();
        for (int i = 0; i < clips.length(); i++) {
            JSONObject c = clips.optJSONObject(i);
            if (c == null || !"PictogramClip".equals(c.optString("__class"))) continue;
            String path = c.optString("PictoPath").toLowerCase(Locale.ROOT);
            if (path.isEmpty()) continue;
            paths.add(path);
            String explicit = c.optString("MontagePath");
            if (!explicit.isEmpty()) {
                if (montage != null && !explicit.equalsIgnoreCase(montage)) return;
                montage = explicit;
            }
            int index = c.optInt("AtlIndex", -1);
            if (index >= 0) {
                Integer prior = indices.put(path, index);
                if (prior != null && prior != index) return;
            }
        }
        if (paths.isEmpty() || paths.size() > 64) return;
        if (indices.isEmpty()) {
            for (String path : paths) indices.put(path, indices.size());
        }
        if (indices.size() != paths.size() || new HashSet<>(indices.values()).size() != paths.size()
                || Collections.max(indices.values()) >= paths.size()) return;
        rows = (paths.size() + COLUMNS - 1) / COLUMNS;
        if (montage == null) {
            String first = paths.first();
            montage = first.substring(0, first.lastIndexOf('/') + 1) + "montage.png";
        }
    }

    String path() { return rows == 0 ? null : montage + ".ckd"; }

    int index(String path) throws IOException {
        Integer slot = indices.get(path.toLowerCase(Locale.ROOT));
        if (rows == 0 || slot == null) throw new IOException("Unknown montage slot");
        return slot;
    }

    void trim() { tiles.clear(); }

    // With 16 GOB block height each 512x512 region occupies one contiguous 256 KiB range.
    // Resample BC3 rows into a square before decoding. A logical row may span several regions.
    Xtx.Pixels read(Ipk ipk, Ipk.Entry entry, String path) throws IOException {
        int slot = index(path);
        if (surface == null) {
            Xtx.Surface s = Xtx.header(ipk.range(entry, 0, 244), entry.size, true);
            if (s.width != 4096 || s.height != 4096 || s.blockHeight != 16
                    || s.blockBytes != 16 || s.size < TILE * 64)
                throw new IOException("Unsupported montage layout");
            surface = s;
        }
        byte[] linear = new byte[TILE];
        int row = slot / COLUMNS, column = slot % COLUMNS;
        int previous = -1;
        byte[] tile = null;
        for (int y = 0; y < 128; y++) {
            int sy = ((row * 128 + y) * 8 + 4) / rows;
            int part = (sy / 128) * COLUMNS + column;
            if (part != previous) {
                tile = tiles.get(part);
                if (tile == null) {
                    if (tiles.size() >= 16) tiles.remove(tiles.keySet().iterator().next());
                    tile = ipk.range(entry, surface.begin + part * TILE, TILE);
                    tiles.put(part, tile);
                }
                previous = part;
            }
            for (int x = 0; x < 128; x++) {
                int offset = surface.offset(column * 128 + x, sy) - part * TILE;
                System.arraycopy(tile, offset, linear, (y * 128 + x) * 16, 16);
            }
        }
        return Xtx.decodeBlocks(new Xtx.Surface(512, 512, 16, 0, 0, TILE, false),
                linear, true);
    }
}
