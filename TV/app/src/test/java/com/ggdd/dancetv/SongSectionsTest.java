package com.ggdd.dancetv;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class SongSectionsTest {
    @Test public void primaryAlbumsKeepEachChartOnceAndReverseByGroup() {
        Albums<String> a = new Albums<>();
        a.add("song", 2025, "one", false);
        a.add("songalt", 2026, "two", false);
        a.add("kidsabc", 2026, "three", false);
        a.add("other", 0, "four", false);
        a.finish(Collections.emptyMap(), Collections.emptyList());
        List<String> forward = SongSections.primaryKeys(a, false);
        assertEquals(Arrays.asList("2026", "2025", "Just Dance Kids", Albums.SPECIAL), forward);
        List<String> reverse = SongSections.primaryKeys(a, true);
        Collections.reverse(reverse);
        assertEquals(forward, reverse);
    }

    @Test public void skipsPaddingOnShortRows() {
        SongSections.Cell cell = i -> i < 5 || i >= 8;
        assertEquals(4, SongSections.rowTarget(3, 12, 1, cell));
        assertEquals(4, SongSections.rowTarget(10, 12, -1, cell));
        assertEquals(8, SongSections.rowTarget(4, 12, 1, cell));
        assertEquals(9, SongSections.rowTarget(7, 10, 1, cell));
    }

    @Test public void usesFiveLevelsWithoutGuessingMissingValues() {
        String[] labels = {"未知", "容易", "简单", "中等", "难", "极难", "未知"};
        for (int i = 0; i < labels.length; i++) assertEquals(labels[i], SongSections.level(i - 1));
    }
}
