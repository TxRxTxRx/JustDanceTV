package com.ggdd.dancetv;

final class JoyScoring {
    private JoyScoring() {}
    // 超出判定窗口的动作不占用舞谱上的判定点。
    static String judge(long delta, long window, double peak, boolean gold) {
        long distance = Math.abs(delta);
        if (distance > acceptMs(window)) return null;
        String grade = grade(distance, window);
        if (peak < 3 && points(grade) > 5) return "C";
        if (peak < 4.5 && points(grade) > 8) return "B";
        if (gold && peak >= 4.5 && distance <= 180 && points(grade) >= 8) return "Y";
        return grade;
    }
    static long acceptMs(long duration) { return Math.min(500L, duration * 3 / 2); }
    public static String grade(long deltaMs, long durationMs) {
        long ad = Math.abs(deltaMs);
        if (ad <= Math.min(150L, durationMs * 30 / 100)) return "A";
        if (ad <= Math.min(260L, durationMs * 60 / 100)) return "B";
        if (ad <= Math.min(380L, durationMs * 90 / 100)) return "C";
        return "D";
    }
    /** 权重×10：完美A=10(1.0)、很棒B=8(0.8)、不错C=5(0.5)、还行D=0(不加分)、失误E=-5(扣分)、黄金Y=20(双倍A)。 */
    public static int points(String g) {
        if ("Y".equals(g)) return 20; // 黄金动作 Y：双倍A（2.0 权重）
        if ("A".equals(g)) return 10;
        if ("B".equals(g)) return 8;
        if ("C".equals(g)) return 5;
        if ("D".equals(g)) return 0;
        if ("X".equals(g) || "E".equals(g)) return -5; // 漏挥/失误扣分：半个A
        return 0;
    }
}
