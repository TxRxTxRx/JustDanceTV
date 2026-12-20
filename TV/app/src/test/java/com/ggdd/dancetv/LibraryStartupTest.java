package com.ggdd.dancetv;

import org.junit.Test;
import static org.junit.Assert.*;

public class LibraryStartupTest {
    @Test public void noSavedSourceOpensThePicker() {
        assertNull(LibraryStartup.savedSource(null, null));
        assertNull(LibraryStartup.savedSource("", new String[]{"", "", ""}));
        assertNull(LibraryStartup.savedSource(null, new String[]{"smb://", "", ""}));
        assertNull(LibraryStartup.savedSource(null, new String[0]));
    }

    @Test public void localAndRemovableFoldersTakePriorityOverStoredSmbCredentials() {
        String[] share = {"smb://nas/music/", "guest", ""};
        for (String path : new String[]{"file:///storage/emulated/0/Music", "file:///storage/USB/Music"}) {
            assertArrayEquals(new String[]{path, "", ""}, LibraryStartup.savedSource(path, share));
        }
    }

    @Test public void savedShareKeepsItsDirectoryAndLogin() {
        String[] share = {"smb://nas/music/songs/", "player", "test"};
        assertArrayEquals(share, LibraryStartup.savedSource(null, share));
    }
}
