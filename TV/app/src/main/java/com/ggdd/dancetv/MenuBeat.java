package com.ggdd.dancetv;

import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONException;

final class MenuBeat {
    private final double[] times;

    MenuBeat(JSONArray samples) throws JSONException {
        if (samples.length() < 2) throw new JSONException("缺少节拍标记");
        times = new double[samples.length()];
        for (int i = 0; i < times.length; i++) {
            times[i] = samples.getDouble(i) / 48.0;
            if (i > 0 && times[i] <= times[i - 1]) throw new JSONException("节拍标记未递增");
        }
    }

    double at(long positionMs) {
        int index = Arrays.binarySearch(times, positionMs);
        if (index >= 0) return index;
        int i = Math.max(0, Math.min(times.length - 2, -index - 2));
        return i + (positionMs - times[i]) / (times[i + 1] - times[i]);
    }
}
