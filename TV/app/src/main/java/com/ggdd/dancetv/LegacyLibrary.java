package com.ggdd.dancetv;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jcifs.smb.SmbFile;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One local or SMB scan. Chart IDs are shared across folders, resource paths are scoped to siblings. */
final class LegacyLibrary {
    private static final String NX = "cache/itf_cooked/nx/";
    private static final String MAPS = "world/maps/";
    private static final String DESC = "songdesc.tpl.ckd";
    private static final Pattern TEMPLATE = Pattern.compile("world/maps/[^\"\\s<>]+musictrack[.]tpl");
    private static final Pattern VIDEO = Pattern.compile("world/maps/([^/]+)/videoscoach/[^\"\\s<>]+[.]webm");

    static final class Pack {
        final File file;
        final SmbFile smb;
        final android.net.Uri uri;
        final android.content.Context context;
        final String name, parent;

        Pack(android.content.Context context, android.net.Uri uri, String parent, String name) {
            this.file = null;
            this.smb = null;
            this.context = context;
            this.uri = uri;
            this.name = name;
            this.parent = parent;
        }

        Ipk openFull() throws IOException {
            if (uri != null) return new Ipk(new UriSources.Reader(context, uri));
            return file != null ? new Ipk(file) : new Ipk(smb);
        }
        long length, modified = -1;

        void stamp() throws IOException {
            length = file != null ? file.length() : smb.length();
            modified = file != null ? file.lastModified() : smb.lastModified();
        }

        void verify() throws IOException {
            if (modified < 0) return;
            Pack now = file != null ? new Pack(file, null)
                    : new Pack(null, new SmbFile(smb.getPath(), smb.getContext()));
            now.stamp();
            if (now.length != length || now.modified != modified || (file != null && !file.isFile()))
                throw new IOException(name + " 已变更，请刷新曲库");
        }

        Pack(File file, SmbFile smb) {
            this.uri = null;
            this.context = null;
            this.file = file;
            this.smb = smb;
            name = file != null ? file.getName() : smb.getName();
            parent = file != null ? file.getAbsoluteFile().getParent() : smb.getParent();
        }

        Ipk open(Collection<Ipk.Entry> entries) throws IOException {
            if (uri != null) return new Ipk(new UriSources.Reader(context, uri), entries, length);
            return new Ipk(file, smb, entries, length);
        }
    }

    /** Relative names alone collide when multiple folders contain the same package. */
    static final class Snapshot {
        private final Map<String, String> stamps = new HashMap<>();

        void record(Pack pack) throws IOException {
            pack.stamp();
            remember(pack);
        }

        void remember(Pack pack) {
            stamps.put(pack.parent + "/" + pack.name, pack.length + "/" + pack.modified);
        }

        boolean differs(Snapshot other) {
            return !stamps.equals(other.stamps);
        }

        boolean changed(File local, SmbFile remote) throws IOException {
            Snapshot current = new Snapshot();
            if (local != null) {
                File[] children = local.listFiles();
                if (children == null) throw new IOException("无法读取曲库目录");
                for (File file : children)
                    if (tracked(file.getName()) && file.isFile()) current.record(new Pack(file, null));
            } else {
                for (SmbFile file : remote.listFiles())
                    if (tracked(file.getName()) && !file.isDirectory()) current.record(new Pack(null, file));
            }
            return differs(current);
        }
    }

    static boolean tracked(String name) {
        String path = lower(name);
        return !name.startsWith("._") && (isIpk(name) || path.endsWith(".webm")
                || path.endsWith(".mp4") || path.endsWith(".mkv"));
    }

    static boolean isIpk(String name) {
        return !name.startsWith("._") && lower(name).endsWith(".ipk");
    }

    static final class Asset {
        final Pack pack;
        final Ipk.Entry entry;

        Asset(Pack pack, Ipk.Entry entry) {
            this.pack = pack;
            this.entry = entry;
        }

        byte[] read(Pack current, Ipk ipk, int limit) throws IOException {
            if (pack == current) return ipk.read(entry, limit);
            try (Ipk other = pack.open(Collections.singleton(entry))) {
                return other.read(entry, limit);
            }
        }
    }

    static final class Music {
        final JSONObject structure;
        final Asset audio;

        Music(JSONObject structure, Asset audio) {
            this.structure = structure;
            this.audio = audio;
        }
    }

    // Shared only by charts in the same folder. Group by target map to avoid retaining
    // a lower-case copy of every image path on the TV.
    static final class Pictures {
        private final Map<String, List<Asset>> maps = new HashMap<>();
        private final Map<String, List<Pack>> owners;

        Pictures(Map<String, List<Pack>> owners) { this.owners = owners; }

        void add(String id, Asset image) { addTo(maps, id, image); }

        Asset find(Pack current, String path) throws IOException {
            String key = lower(path);
            if (key.startsWith(NX)) key = key.substring(NX.length());
            String id = mapId(key);
            List<Asset> candidates = maps.get(id);
            if (candidates == null) return null;
            List<Pack> packs = owners.get(id);
            Asset best = null;
            int rank = 0;
            boolean ambiguous = false;
            for (Asset image : candidates) {
                String name = image.entry.path;
                if (!name.equalsIgnoreCase(key) && !(name.length() == NX.length() + key.length()
                        && name.regionMatches(true, NX.length(), key, 0, key.length()))) continue;
                int score = image.pack == current ? 3 : packs != null && packs.contains(image.pack) ? 2 : 1;
                if (score > rank) {
                    best = image;
                    rank = score;
                    ambiguous = false;
                } else if (score == rank) ambiguous = true;
            }
            if (ambiguous) throw new IOException("Ambiguous picture " + key);
            return best;
        }
    }

    static final class Chart {
        final Pack pack;
        final String id, dir;
        final List<Ipk.Entry> entries = new ArrayList<>();
        final String title, artist, year, original, coaches, difficulty, sweat;
        Pictures pictures;
        Asset template, audio;
        Asset video;
        Pack sidecar;

        Chart(Pack pack, String dir, String id, JSONObject desc) {
            this.pack = pack;
            this.id = id;
            this.dir = dir;
            title = desc.optString("Title", id);
            artist = desc.optString("Artist", "");
            year = desc.optString("JDVersion", "");
            original = desc.optString("OriginalJDVersion", "");
            coaches = desc.optString("NumCoach", "");
            difficulty = desc.optString("Difficulty", "");
            sweat = desc.optString("SweatDifficulty", "");
        }

        void verifyMedia() throws IOException {
            Set<Pack> sources = new HashSet<>(Arrays.asList(pack, template.pack, audio.pack,
                    sidecar != null ? sidecar : video.pack));
            for (Pack source : sources) source.verify();
        }

        Ipk open() throws IOException { return pack.open(entries); }

        Ipk.Entry preview() throws IOException {
            for (Ipk.Entry e : entries) {
                String path = lower(e.path);
                if (path.contains("/autodance/") && path.endsWith(".ogg")) return e;
            }
            if (audio.pack == pack && lower(audio.entry.path).endsWith(".ogg")) return audio.entry;
            throw new IOException(id + " 没有试听音频");
        }

        Music music(Ipk ipk) throws Exception {
            JSONObject data = component(template.read(pack, ipk, 4_000_000)).getJSONObject("trackData");
            return new Music(structure(data), audio);
        }

        private int localAssets() {
            return (audio.pack == pack ? 1 : 0) + (template.pack == pack ? 1 : 0)
                    + (video != null && video.pack == pack ? 1 : 0);
        }
    }

    interface Sidecars {
        Pack find(Pack pack, String dir, boolean multi);
    }

    interface Progress {
        void reading(int current, int total);
    }

    final Map<String, Chart> charts = new LinkedHashMap<>();
    final List<String> issues = new ArrayList<>();
    int duplicates, reused;
    final Set<Pack> failures = new HashSet<>();
    final Map<String, Playlist> playlists = new LinkedHashMap<>();

    static final class Playlist {
        final Pack source;
        final List<String> maps = new ArrayList<>();
        final String cover;
        final int titleId;
        Playlist(Pack source, JSONObject object) throws JSONException {
            this.source = source;
            cover = object.optString("coverPath", "");
            titleId = object.optInt("titleId", 0);
            JSONArray items = object.getJSONArray("maps");
            for (int i = 0; i < items.length(); i++) maps.add(lower(items.getString(i)));
        }
    }

    private void playlists(Pack pack, String text) throws JSONException {
        JSONObject lists = new JSONObject(text).getJSONObject("playlists");
        for (Iterator<String> it = lists.keys(); it.hasNext();) {
            String key = it.next();
            // Duplicate definitions remain in the package cache for fallback after patch removal.
            if (!playlists.containsKey(key) || pack.name.equalsIgnoreCase("patch_nx.ipk"))
                playlists.put(key, new Playlist(pack, lists.getJSONObject(key)));
        }
    }

    static LegacyLibrary scan(List<Pack> packs, Sidecars sidecars, Progress progress) {
        return scan(packs, sidecars, progress, null);
    }

    static LegacyLibrary scan(List<Pack> packs, Sidecars sidecars, Progress progress, PackIndex.Store cache) {
        LegacyLibrary result = new LegacyLibrary();
        List<Pack> ordered = new ArrayList<>(packs);
        Collections.sort(ordered, (a, b) -> {
            int parent = a.parent.compareTo(b.parent);
            return parent != 0 ? parent : a.name.compareTo(b.name);
        });
        int i = 0;
        while (i < ordered.size()) {
            String parent = ordered.get(i).parent;
            Directory dir = result.new Directory();
            while (i < ordered.size() && parent.equals(ordered.get(i).parent)) {
                Pack pack = ordered.get(i++);
                if (progress != null) progress.reading(i, ordered.size());
                try {
                    PackIndex data = cache == null ? null : cache.get(pack);
                    if (data == null) {
                        data = parse(pack);
                        if (cache != null) cache.put(pack, data);
                    } else result.reused++;
                    dir.add(pack, sidecars, data);
                } catch (IOException ex) {
                    result.failures.add(pack);
                    result.issues.add(pack.name + " 无法读取曲包，" + reason(ex));
                }
            }
            dir.resolve();
        }
        return result;
    }

    private static String reason(Exception ex) {
        // Android JSON exceptions may contain the entire document, including lyrics and credits.
        if (ex instanceof JSONException) return "歌曲数据格式错误";
        String message = ex.getMessage();
        return message == null ? "读取失败" : message;
    }

    private static String lower(String value) { return value.toLowerCase(Locale.ROOT); }

    private static JSONObject component(byte[] bytes) throws Exception {
        return new JSONObject(new String(bytes, StandardCharsets.UTF_8))
                .getJSONArray("COMPONENTS").getJSONObject(0);
    }

    private static JSONObject structure(JSONObject data) throws Exception {
        JSONObject structure = data.getJSONObject(data.has("structure") ? "structure" : "Structure");
        JSONArray markers = structure.getJSONArray("markers");
        if (markers.length() < 2) throw new IOException("节拍标记不足");
        return structure;
    }

    private static String reference(Ipk ipk, Ipk.Entry entry, Pattern pattern, int group) throws IOException {
        String text = lower(new String(ipk.read(entry, 4_000_000), StandardCharsets.UTF_8));
        Matcher match = pattern.matcher(text);
        if (!match.find()) throw new IOException("缺少资源引用 " + entry.path);
        String path = match.group(group);
        if (match.find()) throw new IOException("多个资源引用 " + entry.path);
        return path;
    }

    private static String mapId(String path) {
        int start = path.startsWith(NX + MAPS) ? NX.length() + MAPS.length()
                : path.startsWith(MAPS) ? MAPS.length() : -1;
        if (start < 0) return null;
        int end = path.indexOf('/', start);
        return end > start ? path.substring(start, end) : null;
    }

    private static boolean previewPath(String path) {
        return path.contains("autodance/") || path.contains("preview/") || path.contains("_preview.")
                || path.startsWith("preview.") || path.contains("/preview.")
                || path.contains("/amb/") || path.endsWith("_intro.wav.ckd");
    }

    private static Ipk.Entry one(Chart chart, String suffix) throws IOException {
        Ipk.Entry result = null;
        for (Ipk.Entry e : chart.entries) {
            String path = lower(e.path);
            if (!path.endsWith(suffix) || previewPath(path)) continue;
            if (result != null) throw new IOException("有多个 " + suffix + " 文件");
            result = e;
        }
        return result;
    }

    private static Asset playable(Asset media, String kind) throws IOException {
        if (media == null || media.entry.size == 0) throw new IOException("缺少" + kind);
        if (media.entry.compressed) throw new IOException(kind + "使用了不支持的压缩格式");
        return media;
    }

    // Keep only routing information between passes. Reading the templates during the initial
    // scan avoids reopening an SMB file for each chart and retaining every beat array in RAM.
    private static final class Route {
        final Chart chart;
        String template, videoId;
        Route(Chart chart) { this.chart = chart; }
    }

    private static final String PLAYLISTS = "enginedata/gameconfig/playlists.json.ckd";

    private static PackIndex parse(Pack pack) throws IOException {
        PackIndex data = new PackIndex();
        try (Ipk ipk = pack.openFull()) {
            if (pack.modified >= 0 && pack.length != ipk.length()) throw new IOException("曲包大小已变化");
            pack.length = ipk.length();
            boolean flat = false;
            Set<String> embedded = new HashSet<>();
            for (Ipk.Entry e : ipk.entries) {
                String path = lower(e.path);
                if (path.endsWith(DESC) && mapId(path) == null) flat = true;
                if (path.endsWith(".webm") && !previewPath(path)) embedded.add(mapId(path));
            }
            for (Ipk.Entry e : ipk.entries) {
                String path = lower(e.path);
                boolean track = path.endsWith("musictrack.tpl.ckd") && !previewPath(path);
                if (!flat && !track && !path.endsWith(PLAYLISTS) && !path.endsWith(".ogg")
                        && !path.endsWith(".wav.ckd") && (mapId(path) == null
                        || !(path.endsWith(".ckd") || path.endsWith(".webm")))) continue;
                data.entries.add(e);
                try {
                    if (path.endsWith(PLAYLISTS)) {
                        data.values.put(e, new String(ipk.read(e, 4_000_000), StandardCharsets.UTF_8));
                    } else if (path.equals(DESC) || path.endsWith("/" + DESC)) {
                        JSONObject song = component(ipk.read(e, 1_000_000));
                        JSONObject fields = new JSONObject();
                        for (String field : new String[]{"MapName", "Title", "Artist", "JDVersion",
                                "OriginalJDVersion", "NumCoach", "Difficulty", "SweatDifficulty"})
                            if (song.has(field)) fields.put(field, song.get(field));
                        data.values.put(e, fields.toString());
                    } else if (track) {
                        JSONObject info = component(ipk.read(e, 4_000_000)).getJSONObject("trackData");
                        structure(info);
                        data.values.put(e, lower(info.optString("path", info.optString("Path", ""))));
                    } else if (path.endsWith("_audio.isc.ckd")) {
                        data.values.put(e, reference(ipk, e, TEMPLATE, 0));
                    } else if (path.endsWith("_video.isc.ckd") && (flat || !embedded.contains(mapId(path)))) {
                        data.values.put(e, reference(ipk, e, VIDEO, 1));
                    }
                } catch (Exception ex) {
                    if (ex instanceof jcifs.smb.SmbException || ex instanceof java.io.EOFException)
                        throw (IOException) ex;
                    data.errors.put(e, reason(ex));
                }
            }
        }
        return data;
    }

    private final class Directory {
        final Map<String, List<Asset>> assets = new HashMap<>();
        final Map<String, List<Asset>> videos = new HashMap<>();
        final Map<Ipk.Entry, String> trackPaths = new HashMap<>();
        final List<Route> routes = new ArrayList<>();
        final Map<String, List<Pack>> owners = new HashMap<>();
        final Pictures pictures = new Pictures(owners);

        void add(Pack pack, Sidecars sidecars, PackIndex data) {
            List<Ipk.Entry> descs = new ArrayList<>();
            Map<String, List<Ipk.Entry>> byMap = new HashMap<>();
            for (Ipk.Entry e : data.entries) {
                String path = lower(e.path);
                if (path.endsWith(PLAYLISTS)) {
                    try { playlists(pack, data.value(e)); }
                    catch (Exception ex) { issues.add(pack.name + " 歌单无效，" + reason(ex)); }
                }
                if (path.equals(DESC) || path.endsWith("/" + DESC)) descs.add(e);
                String id = mapId(path);
                if (id != null && !path.contains("/timeline-1/") && (path.endsWith(".tga.ckd")
                        || path.endsWith(".tpl.ckd") || path.endsWith(".isc.ckd") || path.endsWith(".dtape.ckd")
                        || path.endsWith(".ktape.ckd") || path.endsWith(".ogg") || path.endsWith(".wav.ckd")
                        || path.endsWith(".webm"))) {
                    addTo(byMap, id, e);
                }
                if (id != null && path.contains("/pictos/") && path.endsWith(".ckd"))
                    pictures.add(id, new Asset(pack, e));
                if (previewPath(path)) continue;
                if (path.endsWith("musictrack.tpl.ckd")) {
                    try {
                        trackPaths.put(e, data.value(e));
                    } catch (Exception ex) {
                        issues.add(pack.name + " 节拍模板无效 " + path + "，" + reason(ex));
                        continue;
                    }
                } else if (path.endsWith(".webm") && id != null) {
                    addTo(videos, id, new Asset(pack, e));
                    continue;
                } else if (!path.endsWith(".ogg") && !path.endsWith(".wav.ckd")) continue;
                addTo(assets, path, new Asset(pack, e));
            }
            for (Ipk.Entry desc : descs) {
                try {
                    prepare(pack, data, desc, descs.size() > 1, byMap, sidecars);
                } catch (Exception ex) {
                    issues.add(pack.name + " " + desc.path + "，" + reason(ex));
                }
            }
        }

        void prepare(Pack pack, PackIndex ipk, Ipk.Entry desc, boolean multi,
                     Map<String, List<Ipk.Entry>> byMap, Sidecars sidecars) throws Exception {
            String path = lower(desc.path);
            String dir = path.substring(0, path.length() - DESC.length());
            String id = mapId(path);
            JSONObject info = new JSONObject(ipk.value(desc));
            if (id == null) {
                String fallback = dir.isEmpty() ? pack.name.substring(0, pack.name.length() - 4)
                        : dir.substring(0, dir.length() - 1);
                id = lower(info.optString("MapName", fallback));
            }
            if (id.isEmpty()) throw new IOException("舞谱编号为空");
            Chart chart = new Chart(pack, dir, id, info);
            chart.pictures = pictures;
            if (mapId(path) != null) {
                List<Ipk.Entry> entries = byMap.get(id);
                if (entries == null) throw new IOException("未找到舞谱目录");
                chart.entries.addAll(entries);
            } else {
                for (Ipk.Entry e : ipk.entries) {
                    if (!multi || lower(e.path).startsWith(dir)) chart.entries.add(e);
                }
            }
            Ipk.Entry dance = one(chart, ".dtape.ckd");
            if (dance == null || dance.size == 0 || dance.size > 4_000_000) throw new IOException("缺少或无法读取舞谱");
            Route route = new Route(chart);
            Ipk.Entry scene = one(chart, "_audio.isc.ckd");
            if (scene != null) {
                route.template = NX + ipk.value(scene) + ".ckd";
            } else {
                Ipk.Entry track = one(chart, "musictrack.tpl.ckd");
                if (track == null || !trackPaths.containsKey(track)) throw new IOException("缺少有效的节拍模板");
                route.template = lower(track.path);
            }
            chart.sidecar = sidecars == null ? null : sidecars.find(pack, dir, multi);
            if (chart.sidecar == null) {
                route.videoId = id;
                if (!videos.containsKey(id) || local(videos.get(id), pack).isEmpty()) {
                    Ipk.Entry sceneVideo = one(chart, "_video.isc.ckd");
                    if (sceneVideo != null) route.videoId = ipk.value(sceneVideo);
                    else {
                        Ipk.Entry embedded = one(chart, ".webm");
                        if (embedded != null) chart.video = new Asset(pack, embedded);
                    }
                }
            }
            routes.add(route);
            addTo(owners, id, pack);
        }

        void resolve() {
            for (Route route : routes) {
                Chart chart = route.chart;
                try {
                    chart.template = lookup(route.template, chart.pack);
                    if (chart.template == null) throw new IOException("缺少节拍模板 " + route.template);
                    String path = trackPaths.get(chart.template.entry);
                    chart.audio = playable(audio(chart, path), "主音轨 " + path);
                    if (chart.sidecar == null) {
                        if (chart.video == null) chart.video = videoFor(route.videoId, chart.pack);
                        playable(chart.video, "舞蹈视频");
                    }
                    Chart previous = charts.get(chart.id);
                    if (previous != null) {
                        duplicates++;
                        if (previous.localAssets() >= chart.localAssets()) continue;
                    }
                    charts.put(chart.id, chart);
                } catch (IOException ex) {
                    issues.add(chart.pack.name + " · " + chart.id + "，" + reason(ex));
                }
            }
        }

        private Asset audio(Chart chart, String path) throws IOException {
            if (!path.isEmpty()) {
                if (previewPath(path) || !(path.endsWith(".ogg") || path.endsWith(".wav")))
                    throw new IOException("不支持的主音轨路径 " + path);
                String stem = path.substring(0, path.length() - 4);
                String ogg = stem + ".ogg", wav = stem + ".wav.ckd";
                String[] candidates = path.endsWith(".ogg") ? new String[]{ogg, NX + wav, wav}
                        : new String[]{NX + wav, wav, ogg};
                for (String candidate : candidates) {
                    Asset hit = lookup(candidate, chart.template.pack);
                    if (hit != null) return hit;
                }
            }
            if (one(chart, "_audio.isc.ckd") != null) return null;
            Ipk.Entry ogg = one(chart, ".ogg");
            return ogg == null ? null : new Asset(chart.pack, ogg);
        }

        private Asset lookup(String path, Pack preferred) throws IOException {
            List<Asset> choices = assets.get(path);
            if (choices == null) return null;
            if (choices.size() == 1) return choices.get(0);
            List<Asset> same = preferred(choices, preferred, mapId(path));
            if (same.size() == 1) return same.get(0);
            throw new IOException("资源路径重复 " + path);
        }

        // Several editions can supply a complete copy of the referenced chart. A loose patch
        // with no corresponding chart has no established priority over another loose patch.
        private List<Asset> preferred(List<Asset> choices, Pack preferred, String id) {
            List<Asset> same = local(choices, preferred);
            if (!same.isEmpty()) return same;
            List<Pack> packs = owners.get(id);
            if (packs != null) {
                for (Pack pack : packs) {
                    same = local(choices, pack);
                    if (!same.isEmpty()) return same;
                }
            }
            return choices;
        }

        private Asset videoFor(String id, Pack preferred) throws IOException {
            List<Asset> choices = videos.get(id);
            if (choices == null) return null;
            choices = preferred(choices, preferred, id);
            if (choices.size() == 1) return choices.get(0);
            Asset match = null;
            for (Asset candidate : choices) {
                if (lower(candidate.entry.path).endsWith(".vp9.720.webm")) {
                    if (match != null) throw new IOException("有多个 720p 视频");
                    match = candidate;
                }
            }
            if (match == null) throw new IOException("无法确定舞蹈视频");
            return match;
        }
    }

    private static List<Asset> local(List<Asset> choices, Pack pack) {
        List<Asset> same = new ArrayList<>();
        for (Asset choice : choices) if (choice.pack == pack) same.add(choice);
        return same;
    }

    private static <T> void addTo(Map<String, List<T>> map, String key, T value) {
        List<T> entries = map.get(key);
        if (entries == null) map.put(key, entries = new ArrayList<>());
        entries.add(value);
    }
}
