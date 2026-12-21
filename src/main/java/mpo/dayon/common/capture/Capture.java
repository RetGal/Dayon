package mpo.dayon.common.capture;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import mpo.dayon.common.log.Log;

import static java.util.Arrays.stream;

public class Capture {
	private final int id;

	private boolean reset;

	/**
	 * @see #mergeDirtyTiles(Capture[])
	 */
	private final AtomicInteger skipped;

	/**
	 * @see #mergeDirtyTiles(Capture[])
	 */
	private final AtomicInteger merged;

	private final int width;

	private final int height;

	private final int tWidth;

	private final int tHeight;

	private final CaptureTile[] dirty;

	@SuppressWarnings("squid:S107")
	public Capture(int captureId, boolean reset, int skipped, int merged, int width, int height, int tWidth, int tHeight, CaptureTile[] dirty) {
		this.id = captureId;
		this.reset = reset;
		this.skipped = new AtomicInteger(skipped);
		this.merged = new AtomicInteger(merged);
		this.width = width;
		this.height = height;
		this.tWidth = tWidth;
		this.tHeight = tHeight;
		this.dirty = dirty.clone();
	}

	public int getId() {
		return id;
	}

	public boolean isReset() {
		return reset;
	}

	public int getSkipped() {
		return skipped.get();
	}

	public int getMerged() {
		return merged.get();
	}

	private CaptureTile[] getDirty() {
		return dirty;
	}

	/**
	 * @see #computeInitialByteCount()
	 */
	public double computeCompressionRatio(int compressed) {
		return computeInitialByteCount() / (double) compressed;
	}

	/**
	 * Based on the gray level data (not the RGB capture).
	 * <p/>
	 * That's the actual payload size of a capture to paint it on the screen -
	 * that's the only amount of data I would need to send to the assistant over
	 * the network. But I've to send some extra-info for the location, size,
	 * etc... as well as some un-marshalling extra-stuff (e.g., len). Then, I'm
	 * going to encode and compress all that data and I want to compute on the
	 * assistant side the actual compression ratio compared to that initial
	 * amount of byte.
	 * <p/>
	 * Note that the actual number of gray levels does not change that original
	 * amount as I want to see the impact on the compression of using a smaller
	 * number of gray levels.
	 */
	private int computeInitialByteCount() {
		return stream(dirty).filter(Objects::nonNull).mapToInt(tile -> tile.getCapture().size()).sum();
	}

	public int getWidth() {
		return width;
	}

	public int getHeight() {
		return height;
	}

	public int getTWidth() {
		return tWidth;
	}

	public int getTHeight() {
		return tHeight;
	}

	public int getDirtyTileCount() {
		return (int) stream(dirty).filter(Objects::nonNull).count();
	}

	public CaptureTile[] getDirtyTiles() {
		return dirty.clone();
	}

	public void mergeDirtyTiles(Capture[] olders) {
		int xskipped = 0;
		int xmerged = 0;
		for (Capture older : olders) {
			reset |= older.isReset();
			doMergeDirtyTiles(older);
			xskipped += older.getSkipped();
			xmerged += older.getMerged();
		}
		skipped.addAndGet(xskipped);
		merged.set(1 + xmerged);
		Log.warn(String.format("Merged [id:%d][count:%d][skipped:%d][merged:%d]", id, olders.length, skipped.get(), merged.get()));
	}

	/**
	 * Keeps the dirty tiles within the byte budget, counted from the given tile on and wrapping around,
	 * and moves the others into a new capture. Single-level tiles are free as they encode into two bytes.
	 *
	 * @return the moved tiles, or null if all tiles fit
	 */
	public Capture splitDirtyTiles(int fromTile, int maxBytes) {
		final int count = dirty.length;
		final CaptureTile[] moved = new CaptureTile[count];
		int bytes = 0;
		boolean split = false;
		for (int i = 0; i < count; i++) {
			final int idx = (fromTile + i) % count;
			final CaptureTile tile = dirty[idx];
			if (tile == null) {
				continue;
			}
			if (bytes < maxBytes) {
				bytes += tile.getSingleLevel() == -1 ? tile.getCapture().size() : 0;
			} else {
				moved[idx] = tile;
				dirty[idx] = null;
				split = true;
			}
		}
		return split ? new Capture(id, false, 0, 0, width, height, tWidth, tHeight, moved) : null;
	}

	/**
	 * <pre>
	 * [ this ] [+] [ older ]
	 *    x            -       :  this.tile  =  this.tile
	 *    x            x       :  this.tile  =  this.tile
	 *    -            x       :  this.tile  =  older.tile
	 * </pre>
	 */
	private void doMergeDirtyTiles(Capture older) {
		// The only way the tile 'length' may change is when the capture engine
		// has been re-configured.
		// In that case (for the sake of simplicity) a FULL capture will be
		// sent.
		final int dirtyLength = dirty.length;
		if (dirtyLength != older.getDirty().length) {
			return; // we're keeping the newest (FULL capture anyway)
		}

		CaptureTile[] olderDirty = older.getDirty();
		for (int idx = 0; idx < dirtyLength; idx++) {
			if (olderDirty[idx] != null && dirty[idx] == null) {
				dirty[idx] = olderDirty[idx];
			}
		}
	}

	/**
	 * True if the tiles carry 1 byte (gray level) per pixel, false for 4 bytes (unused, R, G, B) per pixel.
	 */
	public boolean isGray() {
		return stream(dirty).anyMatch(tile -> tile != null && tile.getCapture().size() == tile.getWidth() * tile.getHeight());
	}

	/**
	 * Tile-rectangle buffer to screen-rectangle buffer either monochromatic, 1 byte per pixel or color, 4 bytes per pixel.
	 * The previous buffer is reused (updated in place) if its geometry matches.
	 */
	public byte[] createScreenBuffer(byte[] prevBuffer, int prevWidth, int prevHeight, int pixelStride) {
		final int scanlineStride = width * pixelStride;
		final int bufferSize = scanlineStride * height;
		final byte[] buffer = (prevBuffer != null && width == prevWidth && height == prevHeight && prevBuffer.length == bufferSize) ? prevBuffer : new byte[bufferSize];
		stream(dirty)
			.parallel()
			.filter(Objects::nonNull)
			.forEach(tile -> {
				final int tileRowSize = tile.getWidth() * pixelStride;
				final int srcSize = tileRowSize * tile.getHeight();
				int destPos = tile.getY() * scanlineStride + tile.getX() * pixelStride;
				for (int srcPos = 0; srcPos + tileRowSize <= srcSize; srcPos += tileRowSize) {
					tile.getCapture().copyTo(buffer, destPos, srcPos, tileRowSize);
					destPos += scanlineStride;
				}
			});
		return buffer;
	}
}
