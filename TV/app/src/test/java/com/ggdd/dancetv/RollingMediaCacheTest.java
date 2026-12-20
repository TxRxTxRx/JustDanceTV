package com.ggdd.dancetv;

import org.junit.Test;

import java.io.EOFException;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static com.ggdd.dancetv.RollingMediaCache.BLOCK;
import static org.junit.Assert.*;

public class RollingMediaCacheTest {
    private static class Source implements RollingMediaCache.Reader {
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch closed = new CountDownLatch(1);

        @Override public int read(long pos, byte[] data, int offset, int length) throws IOException {
            Arrays.fill(data, offset, offset + length, (byte) (pos / BLOCK));
            calls.incrementAndGet();
            return length;
        }

        @Override public void close() { closed.countDown(); }
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for cache worker");
            Thread.sleep(5);
        }
    }

    @Test(timeout = 5000) public void combinesShortReadsAndBoundsTheLastBlock() throws Exception {
        try (RollingMediaCache cache = new RollingMediaCache()) {
            Source source = new Source() {
                @Override public int read(long pos, byte[] out, int offset, int n) throws IOException {
                    assertTrue(pos + n <= BLOCK + 17);
                    return super.read(pos, out, offset, Math.min(8191, n));
                }
            };
            RollingMediaCache.Track track = cache.add(source, BLOCK + 17, 1000);
            cache.start();
            byte[] b = new byte[64];
            assertEquals(3, track.readAt(BLOCK - 3, b, 0, b.length));
            assertEquals(17, track.readAt(BLOCK, b, 3, b.length - 3));
            assertEquals(0, b[2]);
            assertEquals(1, b[3]);
            assertEquals(1, b[19]);
            assertEquals(0, b[20]);
            assertEquals(-1, track.readAt(BLOCK + 17, b, 0, 1));
            assertEquals(0, track.readAt(0, b, 0, 0));
            assertThrows(IOException.class, () -> track.readAt(-1, b, 0, 1));
        }
    }

    @Test(timeout = 5000) public void countsPlayerBufferAndWaitsForLowWaterBeforeRefilling() throws Exception {
        try (RollingMediaCache cache = new RollingMediaCache()) {
            Source source = new Source();
            RollingMediaCache.Track track = cache.add(source, 100L * BLOCK, 100000);
            track.update(100000, 6000);
            cache.start();
            await(() -> source.calls.get() == 9);
            byte[] data = new byte[BLOCK];
            for (int i = 0; i < 5; i++) assertEquals(BLOCK, track.readAt(i * BLOCK, data, 0, BLOCK));
            track.update(100000, 1000);
            Thread.sleep(80);
            assertEquals(9, source.calls.get());
            track.update(100000, 999);
            await(() -> source.calls.get() == 20);
            assertEquals(1, track.readAt(3 * BLOCK, data, 0, 1));
            assertEquals(3, data[0]);
            assertEquals(20, source.calls.get());
        }
    }

    @Test(timeout = 10000) public void sharesTheCapAndRecyclesBlocksAcrossIndependentCursors() throws Exception {
        try (RollingMediaCache cache = new RollingMediaCache()) {
            Source video = new Source(), music = new Source();
            RollingMediaCache.Track v = cache.add(video, 700L * BLOCK, 70000);
            RollingMediaCache.Track a = cache.add(music, 350L * BLOCK, 70000);
            cache.start();
            await(() -> video.calls.get() + music.calls.get() == 128);
            assertTrue(video.calls.get() > music.calls.get());
            assertTrue(music.calls.get() > 0);
            byte[] buf = new byte[BLOCK];
            for (int i = 0; i < 700; i++) {
                assertEquals(BLOCK, v.readAt((long) i * BLOCK, buf, 0, BLOCK));
                assertEquals((byte) i, buf[0]);
                if (i % 2 == 0) {
                    assertEquals(BLOCK, a.readAt((long) (i / 2) * BLOCK, buf, 0, BLOCK));
                    assertEquals((byte) (i / 2), buf[0]);
                }
            }
            assertEquals(16 * 1024 * 1024, cache.peakBytes());
            assertEquals(1, v.readAt(BLOCK + 1, buf, 0, 1));
            assertEquals(1, buf[0]);
            assertEquals(1, a.readAt(349L * BLOCK, buf, 0, 1));
            assertEquals((byte) 349, buf[0]);
        }
    }

    @Test(timeout = 5000) public void seekAcrossAGapThenReadBackDoesNotSkipTheMissingBlock() throws Exception {
        try (RollingMediaCache cache = new RollingMediaCache()) {
            Source source = new Source();
            RollingMediaCache.Track track = cache.add(source, 32L * BLOCK, 32000);
            cache.start();
            await(() -> source.calls.get() == 15);
            byte[] b = new byte[BLOCK];
            for (int index : new int[]{16, 14, 15, 16}) {
                assertEquals(BLOCK, track.readAt((long) index * BLOCK, b, 0, BLOCK));
                assertEquals(index, b[0]);
            }
        }
    }

    @Test(timeout = 5000) public void seekToFirstUncachedBlockFreesSpaceAtCapacity() throws Exception {
        try (RollingMediaCache cache = new RollingMediaCache()) {
            Source source = new Source();
            RollingMediaCache.Track track = cache.add(source, 256L * BLOCK, 20000);
            cache.start();
            await(() -> source.calls.get() == 128);
            byte[] b = new byte[1];
            assertEquals(1, track.readAt(128L * BLOCK, b, 0, 1));
            assertEquals((byte) 128, b[0]);
        }
    }

    @Test(timeout = 5000) public void discardsAnInFlightReadAfterASeek() throws Exception {
        CountDownLatch started = new CountDownLatch(1), finish = new CountDownLatch(1);
        try (RollingMediaCache cache = new RollingMediaCache()) {
            Source source = new Source() {
                @Override public int read(long pos, byte[] out, int off, int length) throws IOException {
                    if (pos == 0) {
                        started.countDown();
                        try { finish.await(); } catch (InterruptedException e) { throw new IOException(e); }
                    }
                    return super.read(pos, out, off, length);
                }
            };
            RollingMediaCache.Track track = cache.add(source, 100L * BLOCK, 100000);
            cache.start();
            assertTrue(started.await(2, TimeUnit.SECONDS));
            byte[] b = new byte[1];
            FutureTask<Integer> read = new FutureTask<>(() -> track.readAt(99L * BLOCK, b, 0, 1));
            Thread player = new Thread(read);
            player.start();
            await(() -> player.getState() == Thread.State.WAITING);
            assertEquals(0, cache.pictureBudgetMs());
            finish.countDown();
            assertEquals(1, (int) read.get(2, TimeUnit.SECONDS));
            assertEquals(99, b[0]);
            assertEquals(2, source.calls.get());
        } finally {
            finish.countDown();
        }
    }

    @Test(timeout = 5000) public void cachedBytesRemainReadableDuringFailureAndRetryUsesMissingOffset() throws Exception {
        try (RollingMediaCache cache = new RollingMediaCache()) {
            CountDownLatch failed = new CountDownLatch(1);
            Source source = new Source() {
                @Override public int read(long pos, byte[] out, int offset, int length) throws IOException {
                    if (pos == BLOCK && failed.getCount() > 0) {
                        failed.countDown();
                        throw new IOException("Offline");
                    }
                    return super.read(pos, out, offset, length);
                }
            };
            RollingMediaCache.Track t = cache.add(source, 2L * BLOCK, 2000);
            cache.start();
            assertTrue(failed.await(2, TimeUnit.SECONDS));
            byte[] data = new byte[BLOCK];
            assertEquals(BLOCK, t.readAt(0, data, 0, BLOCK));
            assertEquals(BLOCK, t.readAt(BLOCK, data, 0, BLOCK));
            assertEquals(1, data[0]);
            assertEquals(2, source.calls.get());
        }
    }

    @Test(timeout = 5000) public void truncatedMediaFailsWithoutPublishingPartialData() throws Exception {
        try (RollingMediaCache cache = new RollingMediaCache()) {
            RollingMediaCache.Track t = cache.add(new Source() {
                @Override public int read(long pos, byte[] b, int off, int n) { return pos == 0 ? 1 : -1; }
            }, 64, 100);
            cache.start();
            assertThrows(EOFException.class, () -> t.readAt(0, new byte[64], 0, 64));
        }
    }

    @Test(timeout = 5000) public void closeUnblocksPlayerBeforeRemoteReadFinishes() throws Exception {
        CountDownLatch started = new CountDownLatch(1), finish = new CountDownLatch(1);
        Source source = new Source() {
            @Override public int read(long pos, byte[] out, int off, int length) throws IOException {
                started.countDown();
                try { finish.await(); } catch (InterruptedException e) { throw new IOException(e); }
                return super.read(pos, out, off, length);
            }
        };
        RollingMediaCache cache = new RollingMediaCache();
        try {
            RollingMediaCache.Track t = cache.add(source, 100L * BLOCK, 10000);
            cache.start();
            assertTrue(started.await(2, TimeUnit.SECONDS));
            FutureTask<Integer> read = new FutureTask<>(() -> t.readAt(0, new byte[1], 0, 1));
            Thread player = new Thread(read);
            player.start();
            await(() -> player.getState() == Thread.State.WAITING);
            assertEquals(0, cache.pictureBudgetMs());
            cache.close();
            assertTrue(assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> read.get(1, TimeUnit.SECONDS)).getCause() instanceof IOException);
        } finally {
            cache.close();
            finish.countDown();
        }
        assertTrue(source.closed.await(1, TimeUnit.SECONDS));
        assertEquals(1, source.calls.get());
    }
}
