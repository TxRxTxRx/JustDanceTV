package com.ggdd.dancetv;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.util.*;
import jcifs.smb.SmbFile;

/** One snapshot transaction per scan. No credentials or open SMB handles are serialized. */
final class LibraryDatabase implements PackIndex.Store, Closeable {
    private static final int VERSION = 1;
    private static final int CHUNK = 256 * 1024;
    private final SQLiteDatabase db;
    private final String source, root;
    private final boolean rebuild, restoring;
    private final Map<String, long[]> previous = new LinkedHashMap<>();
    private final Set<String> retained = new HashSet<>();
    boolean standalone;

    LibraryDatabase(Context context, File local, SmbFile remote, String account,
                    boolean rebuild, boolean restoring) throws IOException {
        String path = local != null ? local.getAbsolutePath() : remote.getPath();
        root = path.endsWith("/") ? path : path + "/";
        source = UUID.nameUUIDFromBytes((root + "\n" + account).getBytes("UTF-8")).toString();
        this.rebuild = rebuild;
        this.restoring = restoring;
        db = context.openOrCreateDatabase("library.db", Context.MODE_PRIVATE, null);
        try {
            db.beginTransaction();
            if (db.getVersion() != VERSION) {
                db.execSQL("DROP TABLE IF EXISTS packages");
                db.execSQL("DROP TABLE IF EXISTS blocks");
                db.execSQL("DROP TABLE IF EXISTS libraries");
                db.execSQL("CREATE TABLE libraries(source TEXT PRIMARY KEY, standalone INTEGER)");
                db.execSQL("CREATE TABLE packages(source TEXT,path TEXT,size INTEGER,mtime INTEGER,PRIMARY KEY(source,path))");
                db.execSQL("CREATE TABLE blocks(source TEXT,path TEXT,part INTEGER,data BLOB,PRIMARY KEY(source,path,part))");
                db.setVersion(VERSION);
            }
            try (Cursor c = db.rawQuery("SELECT standalone FROM libraries WHERE source=?", new String[]{source})) {
                standalone = c.moveToFirst() && c.getInt(0) == 1;
            }
            try (Cursor c = db.rawQuery("SELECT path,size,mtime FROM packages WHERE source=?", new String[]{source})) {
                while (c.moveToNext()) previous.put(c.getString(0), new long[]{c.getLong(1), c.getLong(2)});
            }
        } catch (RuntimeException ex) {
            close();
            throw ex;
        }
    }

    private String relative(LegacyLibrary.Pack pack) throws IOException {
        String path = pack.file != null ? pack.file.getAbsolutePath() : pack.smb.getPath();
        if (!path.startsWith(root)) throw new IOException("文件不在当前曲库");
        return path.substring(root.length());
    }

    List<LegacyLibrary.Pack> restoreFiles(File local, SmbFile remote) throws IOException {
        List<LegacyLibrary.Pack> files = new ArrayList<>();
        for (Map.Entry<String, long[]> row : previous.entrySet()) {
            String path = row.getKey();
            if (path.startsWith("/") || path.contains(":") || path.contains("\\")
                    || ("/" + path + "/").contains("/../")) throw new IOException("曲库路径无效");
            LegacyLibrary.Pack pack = local != null ? new LegacyLibrary.Pack(new File(local, path), null)
                    : new LegacyLibrary.Pack(null, new SmbFile(remote, path));
            if (!relative(pack).equals(path)) throw new IOException("曲库路径不匹配");
            pack.length = row.getValue()[0];
            pack.modified = row.getValue()[1];
            files.add(pack);
        }
        return files;
    }

    @Override public PackIndex get(LegacyLibrary.Pack pack) throws IOException {
        String path = relative(pack);
        long[] stamp = previous.get(path);
        if (rebuild || stamp == null || stamp[0] != pack.length || stamp[1] != pack.modified) return null;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (Cursor c = db.rawQuery("SELECT data FROM blocks WHERE source=? AND path=? ORDER BY part",
                new String[]{source, path})) {
            while (c.moveToNext()) buffer.write(c.getBlob(0));
        }
        try {
            PackIndex index = PackIndex.decode(buffer.toByteArray(), pack.length);
            retained.add(path);
            return index;
        } catch (IOException ex) {
            if (restoring) throw ex;
            return null;
        }
    }

    private void remove(String path) {
        String[] key = {source, path};
        db.delete("blocks", "source=? AND path=?", key);
        db.delete("packages", "source=? AND path=?", key);
    }

    private void record(String path, LegacyLibrary.Pack pack) {
        db.execSQL("INSERT OR REPLACE INTO packages VALUES(?,?,?,?)",
                new Object[]{source, path, pack.length, pack.modified});
        retained.add(path);
    }

    @Override public void put(LegacyLibrary.Pack pack, PackIndex data) throws IOException {
        if (restoring) throw new IOException("缺少缓存条目");
        String path = relative(pack);
        byte[] bytes = data.encode();
        remove(path);
        for (int i = 0; i < bytes.length; i += CHUNK) {
            db.execSQL("INSERT INTO blocks VALUES(?,?,?,?)", new Object[]{source, path, i / CHUNK,
                    Arrays.copyOfRange(bytes, i, Math.min(bytes.length, i + CHUNK))});
        }
        record(path, pack);
    }

    void commit(LegacyLibrary library, Collection<LegacyLibrary.Pack> videos, boolean pure) throws IOException {
        for (LegacyLibrary.Pack failed : library.failures)
            if (previous.containsKey(relative(failed))) throw new IOException(failed.name + " 更新失败，保留原索引");
        if (!rebuild && retained.isEmpty() && !previous.isEmpty())
            throw new IOException("曲库为空，已保留上次索引。确认清空请重建索引");
        for (LegacyLibrary.Pack video : videos) record(relative(video), video);
        for (String path : previous.keySet()) if (!retained.contains(path)) remove(path);
        db.execSQL("INSERT OR REPLACE INTO libraries VALUES(?,?)", new Object[]{source, pure ? 1 : 0});
        db.setTransactionSuccessful();
    }

    @Override public void close() {
        try { if (db.inTransaction()) db.endTransaction(); }
        finally { db.close(); }
    }
}
