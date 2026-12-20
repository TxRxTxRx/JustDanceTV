package com.ggdd.dancetv;

import android.media.MediaDataSource;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import jcifs.SmbRandomAccess;
import jcifs.smb.SmbFile;

/** A seekable view of a whole SMB file or one uncompressed entry. */
final class SmbMediaSource extends MediaDataSource {
    private static final String TAG = "DanceSMB";
    private final RemoteFile remote;
    private final long size;
    private RollingMediaCache.Track track;

    SmbMediaSource(SmbFile path, Ipk.Entry entry) throws IOException {
        if (entry.compressed) throw new IOException("Compressed media is not streamable");
        remote = new RemoteFile(path, entry.offset);
        size = entry.stored;
    }

    SmbMediaSource(SmbFile path) throws IOException {
        remote = new RemoteFile(path, 0);
        try {
            size = remote.file.length();
        } catch (IOException e) {
            remote.close();
            throw e;
        }
    }

    /** Transfer ownership before prepare. MediaPlayer can close its view during decoder fallback. */
    void attach(RollingMediaCache cache, long durationMs) throws IOException {
        track = cache.add(remote, size, durationMs);
    }

    void updateBuffer(long durationMs, long bufferedMs) {
        if (track != null) track.update(durationMs, bufferedMs);
    }

    @Override public int readAt(long position, byte[] buffer, int offset, int requested) throws IOException {
        if (track != null) return track.readAt(position, buffer, offset, requested);
        if (position < 0) throw new IOException("Invalid media offset " + position);
        if (requested == 0) return 0;
        if (position >= size) return -1;
        return remote.read(position, buffer, offset, (int) Math.min(requested, size - position));
    }

    @Override public long getSize() { return size; }

    @Override public void close() throws IOException {
        if (track == null) remote.close();
    }

    private static final class RemoteFile implements RollingMediaCache.Reader {
        private final SmbFile path;
        private final long base;
        private SmbRandomAccess file;
        private boolean closed;

        RemoteFile(SmbFile path, long base) throws IOException {
            this.path = path;
            this.base = base;
            file = path.openRandomAccess("r");
        }

        @Override public synchronized int read(long position, byte[] data, int offset, int length)
                throws IOException {
            if (closed) throw new IOException("SMB media closed");
            long start = SystemClock.elapsedRealtime();
            try {
                if (file == null) file = path.openRandomAccess("r");
                file.seek(base + position);
                int n = file.read(data, offset, length);
                if (Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(TAG, "base=" + base + " offset=" + position + " bytes=" + n
                            + " elapsedMs=" + (SystemClock.elapsedRealtime() - start));
                }
                return n;
            } catch (IOException e) {
                Log.w(TAG, "Read failed at " + (base + position) + " after "
                        + (SystemClock.elapsedRealtime() - start) + "ms", e);
                if (file != null) {
                    try { file.close(); } catch (IOException ignored) {}
                    file = null;
                }
                throw e;
            }
        }

        @Override public synchronized void close() throws IOException {
            if (closed) return;
            closed = true;
            if (file != null) file.close();
        }
    }
}
