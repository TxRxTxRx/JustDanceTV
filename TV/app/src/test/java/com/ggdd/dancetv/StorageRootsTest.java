package com.ggdd.dancetv;

import java.io.File;
import org.junit.Test;
import static org.junit.Assert.*;

public class StorageRootsTest {
    private StorageRoots.Device device(String path, boolean readable) {
        return new StorageRoots.Device(new File(path), "USB", "mounted", readable);
    }

    @Test public void keepsUnreadableVolumesAndPrefersReadableAliases() {
        StorageRoots roots = new StorageRoots();
        StorageRoots.Device blocked = device("/mnt/media_rw/1234-ABCD", false);
        roots.include(blocked);
        assertTrue(roots.devices.containsValue(blocked));
        StorageRoots.Device open = device("/storage/1234-ABCD", true);
        roots.include(open);
        roots.include(blocked);
        assertEquals(1, roots.devices.size());
        assertTrue(roots.devices.containsValue(open));
    }

    @Test public void distinctVolumesMayShareTheirDisplayName() {
        StorageRoots roots = new StorageRoots();
        roots.include(device("/storage/A", true));
        roots.include(device("/storage/B", false));
        assertEquals(2, roots.devices.size());
    }

    @Test public void onlySkipsInternalStorageAndEmulatedProfiles() {
        String primary = "/storage/emulated/0";
        assertTrue(StorageRoots.internal(primary, primary));
        assertTrue(StorageRoots.internal("/storage/emulated/10", primary));
        assertFalse(StorageRoots.internal("/storage/0123-4567", primary));
        assertFalse(StorageRoots.internal("/mnt/usb_storage", primary));
    }

    @Test public void recognizesVendorMountsWithoutListingSystemDirectories() {
        for (String name : new String[]{"sda1","usb0","UDISK2","0123-ABCD","96D84100D840E05B"})
            assertTrue(name, StorageRoots.partition(name));
        for (String name : new String[]{"vendor","runtime","user","Android","songs"})
            assertFalse(name, StorageRoots.partition(name));
    }

    @Test public void restoresOnlyDocumentTrees() {
        String tree = "content://com.android.externalstorage.documents/tree/1234%3AMusic";
        assertEquals(tree, LibraryStartup.savedSource(tree, null)[0]);
        assertNull(LibraryStartup.savedSource("content://provider/document/foo", null));
        assertNull(LibraryStartup.savedSource("content://provider/tree/", null));
    }
}
