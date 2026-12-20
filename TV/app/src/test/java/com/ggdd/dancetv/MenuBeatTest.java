package com.ggdd.dancetv;

import org.json.JSONArray;
import org.json.JSONException;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class MenuBeatTest {
    @Test public void followsOffsetTempoChangesAndSeeks() throws Exception {
        MenuBeat beat = new MenuBeat(new JSONArray("[4800,28800,48000,67200]"));
        assertEquals(-.2, beat.at(0), .0001);
        assertEquals(0, beat.at(100), .0001);
        assertEquals(.5, beat.at(350), .0001);
        assertEquals(1.5, beat.at(800), .0001);
        assertEquals(3.5, beat.at(1600), .0001);
        assertEquals(1, beat.at(600), .0001);
    }

    @Test(expected = JSONException.class) public void rejectsZeroDuration() throws Exception {
        new MenuBeat(new JSONArray("[0,24000,24000]"));
    }
}
