package com.ggdd.dancetv;

import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;

public class HomeStageTest {
    @Test public void mondayToSundayUsesLocalMidnightAcrossYearBoundary() throws Exception {
        Calendar day = new GregorianCalendar(TimeZone.getTimeZone("Asia/Shanghai"));
        day.clear();
        day.set(2026, Calendar.DECEMBER, 28);
        long monday = day.getTimeInMillis();
        day.add(Calendar.DATE, 6);
        long sunday = day.getTimeInMillis();
        JSONArray history = new JSONArray();
        for (long ts : new long[]{monday-1,monday,monday+1,sunday,sunday+86400000L})
            history.put(new JSONObject().put("ts",ts).put("kcal",28));
        assertArrayEquals(new long[]{56,0,0,0,0,0,28}, HomeStage.week(history,day));
        day.add(Calendar.DATE,1);
        assertArrayEquals(new long[]{28,0,0,0,0,0,0}, HomeStage.week(history,day));
    }
}
