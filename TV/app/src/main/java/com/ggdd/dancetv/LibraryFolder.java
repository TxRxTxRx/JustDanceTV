package com.ggdd.dancetv;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import jcifs.smb.SmbFile;

/** 文件夹预览只读取目录项。歌曲和舞谱数量由加载时的曲库扫描确定。 */
final class LibraryFolder {
    static final int MAX_DEPTH = 8;
    final File local;
    final SmbFile remote;
    final LibraryFolder parent;
    final String name;
    final String label;

    private LibraryFolder(File local, SmbFile remote, LibraryFolder parent, String name) {
        this.local = local;
        this.remote = remote;
        this.parent = parent;
        this.name = name;
        label = parent == null ? name : parent.label + " / " + name;
    }

    static LibraryFolder local(File root, String label) {
        return new LibraryFolder(root, null, null, label);
    }

    static LibraryFolder remote(SmbFile root) {
        return new LibraryFolder(null, root, null, sharedLabel(root.getPath()));
    }

    static String sharedLabel(String path) {
        String location = path.substring("smb://".length());
        int slash = location.indexOf('/');
        int at = location.lastIndexOf('@', slash < 0 ? location.length() : slash);
        if (at >= 0 && (slash < 0 || at < slash)) location = location.substring(at + 1);
        return "局域网共享 / " + location.replaceAll("/+$", "").replace("/", " / ");
    }

    String uri() {
        return local != null ? "file://" + local.getAbsolutePath() : remote.getPath();
    }

    static File localRoot(File folder) {
        if (!folder.getName().equalsIgnoreCase("songs") || new File(folder, "secure_fat.gf").isFile()) return folder;
        File parent = folder.getParentFile();
        return parent != null && new File(parent, "list").isDirectory() ? parent : folder;
    }

    // 标准曲库的索引和曲包分别位于 list/ 和 songs/，两个目录使用同一个基准路径。
    private String libraryUri() throws IOException {
        if (local != null) return "file://" + localRoot(local).getAbsolutePath();
        if (!remote.getName().replace("/", "").equalsIgnoreCase("songs")) return uri();
        try (SmbFile base = new SmbFile(remote.getParent(), remote.getContext())) {
            if (base.getShare() == null) return uri();
            try (SmbFile index = new SmbFile(base, "list/")) {
                if (index.isDirectory()) return base.getPath();
            }
        }
        return uri();
    }

    static boolean isPackage(String name) {
        if (name == null || name.startsWith("._")) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".ipk") || lower.endsWith(".jdtv");
    }

    static final class Preview {
        final ArrayList<LibraryFolder> folders = new ArrayList<>();
        String target;
        int packages;
        boolean incomplete;

        boolean canLoad() { return packages > 0; }
    }

    Preview inspect(boolean recursive) throws IOException {
        Preview result = list();
        Collections.sort(result.folders, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name));
        for (LibraryFolder child : result.folders) {
            if (recursive || child.name.equalsIgnoreCase("songs")) {
                child.countInto(result, 1, recursive);
            }
        }
        if (result.canLoad()) {
            try {
                result.target = libraryUri();
            } catch (IOException | SecurityException denied) {
                result.target = uri();
            }
        }
        return result;
    }

    private void countInto(Preview result, int depth, boolean recursive) {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        try {
            Preview entries = list();
            result.packages += entries.packages;
            if (recursive && depth < MAX_DEPTH) {
                for (LibraryFolder child : entries.folders) child.countInto(result, depth + 1, true);
            }
        } catch (IOException | SecurityException denied) {
            result.incomplete = true;
        }
    }

    private Preview list() throws IOException {
        Preview result = new Preview();
        if (local != null) {
            File[] children = local.listFiles();
            if (children == null) throw new IOException("无法读取文件夹");
            for (File child : children) {
                String n = child.getName();
                if (child.isDirectory()) {
                    if (!n.startsWith(".")) result.folders.add(new LibraryFolder(child, null, this, n));
                } else if (isPackage(n) && child.isFile()) result.packages++;
            }
        } else {
            SmbFile[] children = remote.listFiles();
            if (children == null) throw new IOException("无法读取共享文件夹");
            for (SmbFile child : children) {
                String n = child.getName();
                if (child.isDirectory()) {
                    if (n.endsWith("/")) n = n.substring(0, n.length() - 1);
                    if (!n.isEmpty() && !n.startsWith(".")) result.folders.add(new LibraryFolder(null, child, this, n));
                } else if (isPackage(n)) result.packages++;
            }
        }
        return result;
    }
}
