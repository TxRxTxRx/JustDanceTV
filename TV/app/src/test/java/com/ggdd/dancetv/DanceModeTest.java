package com.ggdd.dancetv;

import android.view.KeyEvent;
import com.ggdd.dancetv.JoyPairingView.Action;
import org.junit.Test;
import static org.junit.Assert.*;

public class DanceModeTest {
    @Test public void remoteConfirmContinuesEvenWhenBluetoothIsUnavailable() {
        for (boolean settings : new boolean[]{true, false}) {
            assertEquals(Action.CONTINUE, Action.forKey(KeyEvent.KEYCODE_DPAD_CENTER, settings));
            assertEquals(Action.CONTINUE, Action.forKey(KeyEvent.KEYCODE_ENTER, settings));
            assertEquals(Action.EXIT, Action.forKey(KeyEvent.KEYCODE_BACK, settings));
        }
    }

    @Test public void downOnlyOpensSettingsWhenPrompted() {
        assertEquals(Action.SETTINGS, Action.forKey(KeyEvent.KEYCODE_DPAD_DOWN, true));
        assertEquals(Action.IGNORE, Action.forKey(KeyEvent.KEYCODE_DPAD_DOWN, false));
    }

    @Test public void remoteCanStartWithoutClaimingADancer() {
        DanceMode mode = DanceMode.selection(false, false);
        assertTrue(mode.canStart());
        assertEquals(DanceMode.REMOTE, mode);
    }

    @Test public void connectedControllerMustChooseBeforeScoring() {
        assertFalse(DanceMode.selection(true, false).canStart());
        assertTrue(DanceMode.selection(true, true).canStart());
        assertEquals(DanceMode.SCORED, DanceMode.selection(true, true));
    }

    @Test public void disconnectedControllerCannotScoreWithAnOldSelection() {
        assertEquals(DanceMode.REMOTE, DanceMode.selection(false, true));
    }
}
