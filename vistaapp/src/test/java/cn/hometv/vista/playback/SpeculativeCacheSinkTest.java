package cn.hometv.vista.playback;

import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheSpan;
import androidx.media3.datasource.cache.ContentMetadata;
import androidx.media3.datasource.cache.ContentMetadataMutations;
import androidx.media3.datasource.cache.DefaultContentMetadata;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public final class SpeculativeCacheSinkTest {
    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void commitsUnderCacheMonitorWhenHeadroomHolds() throws IOException {
        FakeCache cache = new FakeCache(tempFolder.getRoot(), 100L);
        SpeculativeCacheSink sink = new SpeculativeCacheSink(cache, 1024L, 1000L, 200L);
        byte[] payload = new byte[64];

        sink.openRange("clip-a", 0L, payload.length, false);
        sink.write(payload, 0, payload.length);
        sink.close();

        assertEquals(1, cache.startCalls);
        assertEquals(1, cache.commitCalls);
        assertTrue(cache.spaceHeldLock);
        assertTrue(cache.startHeldLock);
        assertTrue(cache.commitHeldLock);
        assertTrue(cache.lastStartedFile.exists());
        assertEquals(payload.length, cache.lastCommittedLength);
    }

    @Test
    public void rejectBeforeCloseDeletesPendingFileWithoutCommitting() throws IOException {
        FakeCache cache = new FakeCache(tempFolder.getRoot(), 100L);
        SpeculativeCacheSink sink = new SpeculativeCacheSink(cache, 1024L, 1000L, 200L);
        byte[] payload = new byte[64];

        sink.openRange("clip-b", 0L, payload.length, false);
        sink.write(payload, 0, payload.length);
        sink.reject();
        sink.close();

        assertEquals(1, cache.startCalls);
        assertEquals(0, cache.commitCalls);
        assertFalse(cache.lastStartedFile.exists());
    }

    @Test
    public void concurrentSpaceGrowthBeforeCloseRejectsCommitAndDeletesTempFile() throws IOException {
        FakeCache cache = new FakeCache(tempFolder.getRoot(), 100L);
        SpeculativeCacheSink sink = new SpeculativeCacheSink(cache, 1024L, 1000L, 200L);
        byte[] payload = new byte[64];

        sink.openRange("clip-c", 0L, payload.length, false);
        sink.write(payload, 0, payload.length);
        // Simulate concurrent foreground playback consuming the reserve before close().
        cache.usedBytes = 750L;
        sink.close();

        assertEquals(1, cache.startCalls);
        assertEquals(0, cache.commitCalls);
        assertFalse(cache.lastStartedFile.exists());
    }

    @Test
    public void commitFailureBeforeSpanRegistrationDeletesOrphanFile() throws IOException {
        FakeCache cache = new FakeCache(tempFolder.getRoot(), 100L);
        cache.commitFailure = new Cache.CacheException("fileIndex.set failed");
        cache.registerSpanBeforeThrow = false;
        SpeculativeCacheSink sink = new SpeculativeCacheSink(cache, 1024L, 1000L, 200L);
        byte[] payload = new byte[64];

        sink.openRange("clip-d", 0L, payload.length, false);
        sink.write(payload, 0, payload.length);
        try {
            sink.close();
            fail("Expected CacheException");
        } catch (Cache.CacheException expected) {
            // Expected failure before addSpan.
        }

        assertEquals(1, cache.commitCalls);
        assertFalse(cache.lastStartedFile.exists());
    }

    @Test
    public void commitFailureAfterSpanRegistrationPreservesIndexedFile() throws IOException {
        FakeCache cache = new FakeCache(tempFolder.getRoot(), 100L);
        cache.commitFailure = new Cache.CacheException("contentIndex.store failed");
        cache.registerSpanBeforeThrow = true;
        SpeculativeCacheSink sink = new SpeculativeCacheSink(cache, 1024L, 1000L, 200L);
        byte[] payload = new byte[64];

        sink.openRange("clip-e", 0L, payload.length, false);
        sink.write(payload, 0, payload.length);
        try {
            sink.close();
            fail("Expected CacheException");
        } catch (Cache.CacheException expected) {
            // Expected failure after addSpan.
        }

        assertEquals(1, cache.commitCalls);
        assertTrue(cache.lastStartedFile.exists());
    }

    private static final class FakeCache implements Cache {
        private final File root;
        private final TreeSet<CacheSpan> spans = new TreeSet<>();
        long usedBytes;
        int startCalls;
        int commitCalls;
        boolean spaceHeldLock = true;
        boolean startHeldLock;
        boolean commitHeldLock;
        long lastCommittedLength;
        File lastStartedFile;
        String lastKey;
        long lastPosition;
        CacheException commitFailure;
        boolean registerSpanBeforeThrow;

        FakeCache(File root, long usedBytes) {
            this.root = root;
            this.usedBytes = usedBytes;
        }

        @Override public long getUid() { return 1L; }
        @Override public void release() {}
        @Override public NavigableSet<CacheSpan> addListener(String key, Listener listener) { return spans; }
        @Override public void removeListener(String key, Listener listener) {}
        @Override public NavigableSet<CacheSpan> getCachedSpans(String key) {
            TreeSet<CacheSpan> matching = new TreeSet<>();
            for (CacheSpan span : spans) {
                if (key.equals(span.key)) matching.add(span);
            }
            return matching;
        }
        @Override public Set<String> getKeys() { return Collections.emptySet(); }
        @Override public long getCacheSpace() {
            spaceHeldLock &= Thread.holdsLock(this);
            return usedBytes;
        }
        @Override public CacheSpan startReadWrite(String key, long position, long length) { return null; }
        @Override public CacheSpan startReadWriteNonBlocking(String key, long position, long length) { return null; }

        @Override public File startFile(String key, long position, long length) throws CacheException {
            startCalls++;
            startHeldLock = Thread.holdsLock(this);
            lastKey = key;
            lastPosition = position;
            try {
                lastStartedFile = File.createTempFile("vista-span-", ".exo", root);
                return lastStartedFile;
            } catch (IOException ex) {
                throw new CacheException(ex);
            }
        }

        @Override public void commitFile(File file, long length) throws CacheException {
            commitCalls++;
            commitHeldLock = Thread.holdsLock(this);
            lastCommittedLength = length;
            if (commitFailure != null) {
                if (registerSpanBeforeThrow) {
                    spans.add(new CacheSpan(lastKey, lastPosition, length, 1L, file));
                }
                throw commitFailure;
            }
            spans.add(new CacheSpan(lastKey, lastPosition, length, 1L, file));
            usedBytes += length;
        }

        @Override public void releaseHoleSpan(CacheSpan holeSpan) {}
        @Override public void removeResource(String key) {}
        @Override public void removeSpan(CacheSpan span) {}
        @Override public boolean isCached(String key, long position, long length) { return false; }
        @Override public long getCachedLength(String key, long position, long length) { return 0L; }
        @Override public long getCachedBytes(String key, long position, long length) { return 0L; }
        @Override public void applyContentMetadataMutations(String key, ContentMetadataMutations mutations) {}
        @Override public ContentMetadata getContentMetadata(String key) { return DefaultContentMetadata.EMPTY; }
    }
}
