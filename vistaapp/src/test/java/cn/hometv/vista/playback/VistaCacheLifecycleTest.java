package cn.hometv.vista.playback;

import android.net.Uri;

import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import org.junit.Test;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class VistaCacheLifecycleTest {
    private static final class Source implements DataSource {
        int closes;
        boolean fail;

        @Override public long open(DataSpec spec) throws IOException {
            if (fail) throw new IOException("open failed");
            return 10;
        }
        @Override public void addTransferListener(TransferListener listener) {}
        @Override public int read(byte[] bytes, int offset, int length) { return -1; }
        @Override public Uri getUri() { return null; }
        @Override public void close() { closes++; }
    }

    @Test public void playbackOutlivesManagerAndClosesOnce() throws IOException {
        SharedVistaCache shared = SharedVistaCache.acquire(null, new File("playback"), 100);
        VistaCacheManager manager = new VistaCacheManager(shared);
        Source delegate = new Source();
        DataSource source = new VistaCacheManager.LazyCacheDataSource(shared, () -> delegate);
        assertEquals(10, source.open(null));
        manager.release();
        assertTrue(shared.tryRetain());
        source.close();
        source.close();
        assertEquals(1, delegate.closes);
        assertTrue(shared.tryRetain());
        shared.release();
        shared.release();
        assertEquals("Vista cache closed", assertThrows(IOException.class,
                () -> source.open(null)).getMessage());
    }

    @Test public void failedOpenClosesDelegateAndReturnsRetain() throws IOException {
        SharedVistaCache shared = SharedVistaCache.acquire(null, new File("failed"), 100);
        Source delegate = new Source();
        delegate.fail = true;
        DataSource source = new VistaCacheManager.LazyCacheDataSource(shared, () -> delegate);
        assertThrows(IOException.class, () -> source.open(null));
        source.close();
        assertEquals(1, delegate.closes);
        shared.release();
        assertFalse(shared.tryRetain());
    }

    @Test public void factoryFailureAlsoReturnsRetain() {
        SharedVistaCache shared = SharedVistaCache.acquire(null, new File("factory"), 100);
        DataSource source = new VistaCacheManager.LazyCacheDataSource(shared, () -> {
            throw new IllegalStateException("factory failed");
        });
        assertThrows(IllegalStateException.class, () -> source.open(null));
        shared.release();
        assertFalse(shared.tryRetain());
    }

    @Test public void oversizedClipStopsAtFirstLengthOrProgressBeyondCap() {
        SharedVistaCache.checkCapacity(100, 100, 100);
        SharedVistaCache.checkCapacity(-1, 50, 100);
        assertEquals("cache_cap_too_small", assertThrows(VistaCacheManager.CapacityExceededException.class,
                () -> SharedVistaCache.checkCapacity(101, 0, 100)).getMessage());
        assertThrows(VistaCacheManager.CapacityExceededException.class,
                () -> SharedVistaCache.checkCapacity(-1, 101, 100));
    }
}
