package com.ggdd.dancetv;

import java.io.File;
import java.io.IOException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class LibraryFolderTest {
    @Rule public TemporaryFolder storage = new TemporaryFolder();

    private LibraryFolder root() {
        return LibraryFolder.local(storage.getRoot(), "移动存储");
    }

    @Test public void packageOnlyFolderCanLoadWithoutSubfolders() throws IOException {
        storage.newFile("one.IPK");
        storage.newFile("two.JdTv");
        storage.newFile("._one.IPK");
        storage.newFile("cover.jpg");
        LibraryFolder.Preview result = root().inspect(false);
        assertTrue(result.folders.isEmpty());
        assertTrue(result.canLoad());
        assertEquals(2, result.packages);
    }

    @Test public void emptyOrUnrelatedFoldersCannotLoad() throws IOException {
        assertFalse(root().inspect(false).canLoad());
        storage.newFile("secure_fat.gf");
        storage.newFolder("folder.ipk");
        storage.newFolder("list");
        storage.newFile("list/song_index.json");
        assertFalse(root().inspect(true).canLoad());
    }

    @Test public void songsFolderCountsOnceAndDeeperSearchIsOptional() throws IOException {
        storage.newFolder("songs", "extra");
        storage.newFile("songs/one.ipk");
        storage.newFile("songs/extra/two.jdtv");
        storage.newFile("three.ipk");
        assertEquals(2, root().inspect(false).packages);
        assertEquals(3, root().inspect(true).packages);
    }

    @Test public void explicitSearchFindsNestedLibrariesAndPreservesParent() throws IOException {
        storage.newFolder("Dance","2026");
        storage.newFile("Dance/2026/map.ipk");
        LibraryFolder base = root();
        LibraryFolder.Preview result = base.inspect(false);
        assertFalse(result.canLoad());
        LibraryFolder dance = result.folders.get(0);
        assertSame(base, dance.parent);
        assertEquals("移动存储 / Dance", dance.label);
        assertEquals(1, base.inspect(true).packages);
    }

    @Test public void onlyStandardSongsFoldersUseTheParentIndex() throws IOException {
        File songs = storage.newFolder("songs");
        storage.newFile("songs/song.ipk");
        LibraryFolder folder = LibraryFolder.local(songs, "songs");
        assertEquals(folder.uri(), folder.inspect(false).target);
        storage.newFolder("list");
        assertEquals(root().uri(), folder.inspect(false).target);
        storage.newFile("songs/secure_fat.gf");
        assertEquals(folder.uri(), folder.inspect(false).target);
    }

    @Test(expected = IOException.class) public void disconnectedStorageIsNotAnEmptyFolder() throws IOException {
        LibraryFolder.local(new File(storage.getRoot(), "removed"), "USB").inspect(false);
    }

    @Test public void shareLabelOmitsCredentialsAndKeepsTheFolderName() {
        assertEquals("局域网共享 / nas / Dance / Pop@Home",
                LibraryFolder.sharedLabel("smb://user:pass@nas/Dance/Pop@Home/"));
    }
}
