package com.ggdd.dancetv;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * One playback owns both tracks. Only the worker touches the remote handles.
 * Closing wakes blocked players immediately, even during a network timeout.
 */
final class RollingMediaCache implements Closeable {
    static final int BLOCK = 128 * 1024;
    static final int MAX_BLOCKS = 16 * 1024 * 1024 / BLOCK;
    static final int START_MS = 3000;
    static final int LOW_MS = 5000;
    static final int HIGH_MS = 15000;
    private static final int HISTORY = 2;
    private static final int RETRY_MS = 500;
    private static final int RETRY_LIMIT_MS = 60000;

    interface Reader extends Closeable {
        int read(long position, byte[] data, int offset, int length) throws IOException;
    }

    private final ArrayList<Track> tracks = new ArrayList<>(2);
    private final ArrayDeque<byte[]> spare = new ArrayDeque<>();
    private int allocated;
    private Thread worker;
    private boolean closed;

    final class Track {
        private final Reader reader;
        private final long size;
        // Published blocks always cover [next - blocks.size(), next) without gaps.
        private final Map<Long, byte[]> blocks = new HashMap<>();
        private long position, next, durationMs, bufferedMs;
        private long retryAt, failedSince;
        private IOException failure;
        private boolean filling = true;
        private boolean waiting;

        private Track(Reader reader, long size, long durationMs) {
            this.reader = reader;
            this.size = size;
            this.durationMs = durationMs;
        }

        void update(long duration, long buffered) {
            synchronized (RollingMediaCache.this) {
                if (duration > 0) durationMs = duration;
                bufferedMs = Math.max(0, buffered);
                RollingMediaCache.this.notifyAll();
            }
        }

        // A track has one logical cursor. Serialize callers without blocking the worker.
        synchronized int readAt(long pos, byte[] out, int offset, int length) throws IOException {
            if (pos < 0) throw new IOException("Invalid media offset " + pos);
            if (length == 0) return 0;
            if (pos >= size) return -1;
            synchronized (RollingMediaCache.this) {
                long index = pos / BLOCK;
                boolean seek = pos != position;
                if (seek) {
                    bufferedMs = 0;
                    if (!blocks.containsKey(index) && index != next) {
                        spare.addAll(blocks.values());
                        blocks.clear();
                        next = index;
                        filling = true;
                        retryAt = failedSince = 0;
                        failure = null;
                    }
                    position = pos;
                    recycleHistory(index);
                }
                while (!closed) {
                    byte[] block = blocks.get(index);
                    if (block != null) {
                        int start = (int) (pos % BLOCK);
                        int n = (int) Math.min(Math.min(length, BLOCK - start), size - pos);
                        System.arraycopy(block, start, out, offset, n);
                        position += n;
                        long current = position / BLOCK;
                        if (current != index) recycleHistory(current);
                        if (seek || current != index || (!filling && aheadMs() < LOW_MS)) {
                            RollingMediaCache.this.notifyAll();
                        }
                        return n;
                    }
                    if (failure != null) throw failure;
                    waiting = true;
                    RollingMediaCache.this.notifyAll();
                    try {
                        RollingMediaCache.this.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new InterruptedIOException("Media read interrupted at " + pos);
                    } finally {
                        waiting = false;
                    }
                }
                throw new IOException("Playback closed");
            }
        }

        private void recycleHistory(long current) {
            while (next - blocks.size() < current - HISTORY) {
                spare.add(blocks.remove(next - blocks.size()));
            }
        }

        private long aheadMs() {
            long bytes = Math.min(size, next * BLOCK) - position;
            return bufferedMs + (durationMs > 0
                    ? (long) (bytes * (double) durationMs / size)
                    : bytes * 1000 / (512 * 1024));
        }
    }

    synchronized Track add(Reader reader, long size, long durationMs) throws IOException {
        if (closed || worker != null) throw new IOException("Playback cache unavailable");
        Track track = new Track(reader, size, durationMs);
        tracks.add(track);
        return track;
    }

    synchronized void start() throws IOException {
        if (closed) throw new IOException("Playback closed");
        if (tracks.isEmpty() || worker != null) return;
        worker = new Thread(this::run, "JustDanceTV-SMB");
        worker.start();
    }

    // A blocked player takes precedence over all new picture reads.
    synchronized long pictureBudgetMs() {
        long minimum = HIGH_MS;
        for (Track track : tracks) {
            if (track.waiting && !track.blocks.containsKey(track.position / BLOCK)) return 0;
            if (track.next * BLOCK < track.size) minimum = Math.min(minimum, track.aheadMs());
        }
        return Math.max(1, minimum);
    }

    private Track select(long now) {
        Track selected = null;
        long best = Long.MAX_VALUE;
        for (Track t : tracks) {
            if (t.next * BLOCK >= t.size || t.failure != null || now < t.retryAt) continue;
            long ahead = t.aheadMs();
            if (ahead < LOW_MS) t.filling = true;
            if (ahead >= HIGH_MS) t.filling = false;
            if (t.waiting && !t.blocks.containsKey(t.position / BLOCK)) {
                t.filling = true;
                return t;
            }
            if (t.filling && ahead < best) {
                best = ahead;
                selected = t;
            }
        }
        return selected;
    }

    private byte[] acquire(Track target) {
        if (!spare.isEmpty()) return spare.removeFirst();
        if (allocated < MAX_BLOCKS) {
            allocated++;
            return new byte[BLOCK];
        }
        // A seek or a high-bitrate track must not strand the other player at the cap.
        for (Track t : tracks) {
            if (t != target && t.next > t.position / BLOCK + 1
                    && target.next == target.position / BLOCK) {
                return t.blocks.remove(--t.next);
            }
        }
        return null;
    }

    private void run() {
        try {
            while (true) {
                Track t;
                byte[] block;
                long index;
                synchronized (this) {
                    if (closed) return;
                    long now = nowMs();
                    t = select(now);
                    if (t == null || (block = acquire(t)) == null) {
                        long retry = Long.MAX_VALUE;
                        for (Track track : tracks) {
                            if (track.retryAt > now) retry = Math.min(retry, track.retryAt);
                        }
                        wait(retry == Long.MAX_VALUE ? 0 : retry - now);
                        continue;
                    }
                    index = t.next;
                }

                IOException error = null;
                int off = 0;
                long start = index * BLOCK;
                int length = (int) Math.min(BLOCK, t.size - start);
                try {
                    while (off < length) {
                        int n = t.reader.read(start + off, block, off, length - off);
                        if (n <= 0) throw new EOFException("Media ended at " + (start + off) + " of " + t.size);
                        off += n;
                        synchronized (this) {
                            if (closed || t.next != index) break;
                        }
                    }
                } catch (IOException e) {
                    error = e;
                } catch (RuntimeException e) {
                    error = new IOException("Remote read failed at " + start, e);
                }

                synchronized (this) {
                    if (closed) return;
                    if (t.next != index || (error == null && off != length)) {
                        spare.add(block);
                    } else if (error == null) {
                        t.blocks.put(index, block);
                        t.next++;
                        if (t.aheadMs() >= HIGH_MS) t.filling = false;
                        t.retryAt = t.failedSince = 0;
                    } else {
                        spare.add(block);
                        long now = nowMs();
                        if (t.failedSince == 0) t.failedSince = now;
                        if (error instanceof EOFException || now - t.failedSince >= RETRY_LIMIT_MS) {
                            t.failure = error;
                        } else {
                            t.retryAt = now + RETRY_MS;
                        }
                    }
                    notifyAll();
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            close();
            closeReaders();
        }
    }

    private static long nowMs() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    synchronized int peakBytes() {
        return allocated * BLOCK;
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        for (Track t : tracks) t.blocks.clear();
        spare.clear();
        notifyAll();
        if (worker == null && !tracks.isEmpty()) new Thread(this::closeReaders, "JustDanceTV-close").start();
    }

    private void closeReaders() {
        for (Track t : tracks) {
            try { t.reader.close(); } catch (IOException ignored) {}
        }
    }
}
