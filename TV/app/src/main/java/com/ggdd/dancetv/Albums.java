package com.ggdd.dancetv;

import java.util.*;

/** Presentation groups are rebuilt from cached song and playlist records. */
final class Albums<T> {
    static final String MAIN = "正传系列", REGION = "地区限定", KIDS = "儿童系列",
            DISNEY = "迪士尼系列", ARTISTS = "艺人专题", FAN = "玩家自制", SPECIAL = "特别收录",
            THEMES = "主题歌单", ORIGINAL = "原版系列歌单";
    static final String PLAY = "playlist/";
    static final String MARATHON = "JD22_Playlist_PL_JD22_SKU_Marathon";
    private static final String MJ = "Michael Jackson: The Experience", ABBA = "ABBA: You Can Dance";
    private static final String KID = "Just Dance Kids", PARTY = "Just Dance: Disney Party";
    private static final String WII = "Just Dance Wii";
    private static final List<String> ORDER = Arrays.asList(MAIN, REGION, KIDS, DISNEY, ARTISTS,
            FAN, SPECIAL, THEMES, ORIGINAL);
    private static final Map<String, String> EXACT = new HashMap<>();
    static {
        register(FAN, "originn misterr jdctuodiao abbagimmegimmec thelessiknowfan");
        register(WII, "mister");
        register(WII + " 2", "mickymouse");
        register(KID, "kidsabc kidsifyourehappy kidswheelsonthebus kidsworkingontherailroad");
        register(KID + " 2", "kidsaccidentallyinlove kidsfivelittlemonkeys kidsgummybear kidsjinglebells kidsthelionsleepstonight");
        register(KID + " 2014", "kidsdayo kidsfragglerock kidsgiveyourheart kidsheartsup kidshickorydickorydock "
                + "kidsiliketomoveit kidsmakeitshine kidsmaryhadalittlelamb kidspirateyoushallbe kidsreadyornot kidswegowelltogether");
        register(PARTY, "callmonster seems shakeitup");
        register(PARTY + " 2", "disneyenmimundo");
        register(SPECIAL, "milliontimesbetter texasholdem");
        register(MJ, "mjbloodon mjanotherpart mjbad mjbeatit mjbilliejean mjblackorwhite mjdirty mjleavemealone "
                + "mjsmoothcriminal mjstranger mjstreetwalker mjtheydontcare mjworkinday");
        register(ABBA, "abbaangeleyes abbaasgoodasnew abbadancingqueen abbafernando abbagimmegimme abbahoneyhoney "
                + "abbaknowingme abbalayallyourlove abbamammamia abbamoneymoney abbamarionnette abbasos abbasummernight "
                + "abbasupertrooper abbatakeachance abbathewinner abbavoulezvous abbawaterloo headoverheels ifitwasnt4thenights kissedtheteacher");
    }

    private static void register(String album, String ids) {
        for (String id : ids.split(" ")) EXACT.put(id, album);
    }

    static String resolve(String list, String id, Set<String> available) {
        if (available.contains(id)) return id;
        String alias = null;
        if (MARATHON.equals(list) && "jdcbarbapptrbar".equals(id)) alias = "jdcbarbarbar";
        if ("JustDance3".equals(list) && "cardiaccaressh".equals(id)) alias = "cardiaccaress";
        return alias != null && available.contains(alias) ? alias : null;
    }

    static String label(String key) {
        if (!key.startsWith(PLAY)) return key;
        String id = key.substring(PLAY.length()).replace("JD22_Playlist_PL_JD22_SKU_", "");
        switch (id) {
            case "chunjie": return "春节";
            case "wanshengjie": return "万圣节";
            case "shengdan": return "圣诞节";
            case "shengri": return "生日";
            case "JustDancecn": return "舞力全开·中国版";
            case "JustDancehlp": return "舞力全开·活力派";
            case "JustDanceWiiU": return "Just Dance Wii U";
            case "JustDancepanda": return "熊猫专题";
            case "JustDanceykwatch": return "妖怪手表";
            case "diyici": return "第一次";
            case "Fanmade": return FAN;
            case "MichaelJacksonTheExperience": return "Michael Jackson · 原始歌单";
            case "abba": return "ABBA · 原始歌单";
            default: return id.matches("JustDance[0-9]+") ? "Just Dance " + id.substring(9) : id.replace('_', ' ');
        }
    }

    final Map<String, ArrayList<T>> songs = new LinkedHashMap<>();
    final Map<String, ArrayList<String>> folders = new HashMap<>();
    final ArrayList<String> home = new ArrayList<>();
    private final Map<String, T> byId = new HashMap<>();

    void add(String id, int version, T song, boolean namedVersion) {
        if (id != null) byId.put(id, song);
        String key = EXACT.get(id);
        if (key == null) {
            if (version == 4884) key = ABBA;
            else if (version == 115 || version == 2009) key = MJ;
            else if (version == 9999) key = FAN;
            else if (namedVersion || (version >= 1 && version <= 4) || (version >= 2014 && version <= 2026))
                key = String.valueOf(version);
            else key = SPECIAL;
        }
        append(songs, key, song);
    }

    private static <V> void append(Map<String, ArrayList<V>> map, String key, V item) {
        ArrayList<V> list = map.get(key);
        if (list == null) map.put(key, list = new ArrayList<>());
        list.add(item);
    }

    ArrayList<T> backgroundCandidates(String key) {
        LinkedHashSet<T> pool = new LinkedHashSet<>();
        if (folders.containsKey(key)) {
            for (String child : folders.get(key)) pool.addAll(songs.get(child));
        } else if (songs.containsKey(key)) {
            pool.addAll(songs.get(key));
        }
        ArrayList<T> result = new ArrayList<>(pool);
        Collections.shuffle(result);
        return result;
    }

    void finish(Map<String, LegacyLibrary.Playlist> lists, List<String> versionOrder) {
        for (Map.Entry<String, LegacyLibrary.Playlist> entry : lists.entrySet()) {
            String list = entry.getKey();
            ArrayList<T> group = new ArrayList<>();
            for (String raw : entry.getValue().maps) {
                String id = resolve(list, raw, byId.keySet());
                if (id != null) group.add(byId.get(id));
            }
            if ("Fanmade".equals(list)) {
                ArrayList<T> extra = songs.get(FAN);
                if (extra != null) for (T item : extra) if (!group.contains(item)) group.add(item);
                if (!group.isEmpty()) songs.put(FAN, group);
            } else if (!group.isEmpty()) songs.put(PLAY + list, group);
        }
        for (String key : songs.keySet()) {
            if (key.equals(FAN) || key.equals(SPECIAL)) continue;
            String folder;
            if (key.startsWith(WII) || key.equals(PLAY + "JustDanceWiiU") || key.equals(PLAY + "JustDancecn")
                    || key.equals(PLAY + "JustDancehlp")) folder = REGION;
            else if (key.startsWith(KID)) folder = KIDS;
            else if (key.startsWith(PARTY)) folder = DISNEY;
            else if (key.equals(ABBA) || key.equals(MJ) || key.equals(PLAY + "abba")
                    || key.equals(PLAY + "MichaelJacksonTheExperience")) folder = ARTISTS;
            else if (key.matches("playlist/JustDance[0-9]+")) folder = ORIGINAL;
            else if (key.startsWith(PLAY)) folder = THEMES;
            else folder = MAIN;
            append(folders, folder, key);
        }
        for (String section : ORDER) if (folders.containsKey(section) || songs.containsKey(section)) home.add(section);
        for (String section : Arrays.asList(KIDS, DISNEY, REGION, ARTISTS))
            if (folders.containsKey(section)) Collections.sort(folders.get(section));
        if (folders.containsKey(MAIN)) Collections.sort(folders.get(MAIN), (a, b) -> {
            int i = versionOrder.indexOf(a), j = versionOrder.indexOf(b);
            if (i >= 0 || j >= 0) return Integer.compare(i < 0 ? Integer.MAX_VALUE : i, j < 0 ? Integer.MAX_VALUE : j);
            return Integer.compare(Integer.parseInt(b), Integer.parseInt(a));
        });
        if (folders.containsKey(ORIGINAL)) Collections.sort(folders.get(ORIGINAL), (a, b) ->
                Integer.compare(Integer.parseInt(b.substring(18)), Integer.parseInt(a.substring(18))));
    }
}
