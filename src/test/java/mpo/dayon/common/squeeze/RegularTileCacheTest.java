package mpo.dayon.common.squeeze;

import mpo.dayon.common.capture.CaptureTile;
import mpo.dayon.common.gui.common.Position;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegularTileCacheTest {

    private RegularTileCache cache;

    @BeforeEach
    void setUp() {
        cache = new RegularTileCache(2, 1);
    }

    private CaptureTile tile(byte payload) {
        return new CaptureTile(1, payload, new Position(0, 0), 2, 2, new byte[]{payload});
    }

    private CaptureTile tile(int checksum) {
        return new CaptureTile(checksum, checksum, new Position(0, 0), 2, 2, new byte[]{(byte) checksum});
    }

    @Test
    void addAndGet() {
        // given
        CaptureTile tile = tile((byte) 7);
        cache.add(tile);

        // when
        CaptureTile cached = cache.get(cache.getCacheId(tile));

        // then
        assertSame(tile, cached);
        assertEquals(1, cache.size());
        assertEquals(1, cache.getHits());
    }

    @Test
    void getUnknownTileReturnsMissing() {
        // given, when
        CaptureTile cached = cache.get(123456);

        // then
        assertSame(CaptureTile.MISSING, cached);
        assertEquals(0, cache.getHits());
    }

    @Test
    void getReferencedTileIsKeptOnPurge() {
        // given
        CaptureTile kept = tile((byte) 1);
        CaptureTile unreferenced = tile((byte) 2);
        cache.add(kept);
        cache.add(unreferenced);
        cache.get(cache.getCacheId(kept)); // increments the reference count

        // when
        cache.onCaptureProcessed();

        // then
        assertSame(kept, cache.get(cache.getCacheId(kept)));
        assertSame(CaptureTile.MISSING, cache.get(cache.getCacheId(unreferenced)), "unreferenced tiles are purged");
    }

    @Test
    void purgeIsSkippedWhenCacheIsNotFull() {
        // given
        CaptureTile tile = tile((byte) 3);
        cache.add(tile);

        // when
        cache.onCaptureProcessed();

        // then
        assertEquals(1, cache.size());
        assertSame(tile, cache.get(cache.getCacheId(tile)));
    }

    @Test
    void clearResetsSizeAndKeepsHitsCounting() {
        // given
        CaptureTile tile = tile((byte) 4);
        cache.add(tile);

        // when
        cache.clear();
        cache.clearHits();

        // then
        assertEquals(0, cache.size());
        assertEquals(0, cache.getHits());
        assertSame(CaptureTile.MISSING, cache.get(cache.getCacheId(tile)));
    }

    @Test
    void purgeRemovesLeastRecentlyUsedUnreferencedTiles() {
        // given
        cache = new RegularTileCache(4, 2);
        CaptureTile first = tile(1);
        CaptureTile second = tile(2);
        CaptureTile third = tile(3);
        CaptureTile fourth = tile(4);
        cache.add(first);
        cache.add(second);
        cache.add(third);
        cache.add(fourth);
        assertSame(first, cache.get(cache.getCacheId(first)));
        assertSame(second, cache.get(cache.getCacheId(second)));

        // when
        cache.onCaptureProcessed();

        // then
        assertEquals(2, cache.size());
        assertSame(CaptureTile.MISSING, cache.get(cache.getCacheId(third)));
        assertSame(CaptureTile.MISSING, cache.get(cache.getCacheId(fourth)));
        assertSame(first, cache.get(cache.getCacheId(first)));
        assertSame(second, cache.get(cache.getCacheId(second)));
    }
}
