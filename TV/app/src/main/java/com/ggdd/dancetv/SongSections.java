package com.ggdd.dancetv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SongSections {
    static final int COLUMNS = 4;
    private static final String[] LEVELS = {"容易", "简单", "中等", "难", "极难"};

    static String level(int value) {
        return value < 0 || value >= LEVELS.length ? "未知" : LEVELS[value];
    }

    static List<String> primaryKeys(Albums<?> albums, boolean reverse) {
        List<String> keys = new ArrayList<>();
        for (String section : albums.home) {
            if (albums.folders.containsKey(section)) keys.addAll(albums.folders.get(section));
            else keys.add(section);
        }
        if (reverse) Collections.reverse(keys);
        return keys;
    }

    interface Cell { boolean selectable(int position); }

    static int rowTarget(int position, int count, int rowStep, Cell items) {
        int start = (position / COLUMNS + rowStep) * COLUMNS;
        if (start < 0 || start >= count) return position;
        int target = Math.min(start + position % COLUMNS, count - 1);
        while (target > start && !items.selectable(target)) target--;
        return target;
    }
}
