package mpo.dayon.common.network.transport.ice;

import mpo.dayon.common.security.CustomTrustManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@Timeout(15)
class ReliableDatagramMultiplexerTest {

    private final InMemoryEndpoint first = new InMemoryEndpoint();
    private final InMemoryEndpoint second = new InMemoryEndpoint();

    private ReliableDatagramMultiplexer firstMux;
    private ReliableDatagramMultiplexer secondMux;

    @AfterEach
    void tearDown() {
        if (firstMux != null) {
            firstMux.close();
        }
        if (secondMux != null) {
            secondMux.close();
        }
        first.close();
        second.close();
    }

    @Test
    void transfersAByteStreamOverSeveralDatagrams() throws Exception {
        connect();

        final byte[] payload = randomBytes(8_000);
        final OutputStream out = firstMux.getOutputStream(0);
        out.write(payload);
        out.flush();

        assertArrayEquals(payload, readFully(secondMux.getInputStream(0), payload.length));
    }

    @Test
    void keepsLogicalStreamsIndependent() throws Exception {
        connect();

        final byte[] control = randomBytes(3_000);
        final byte[] file = randomBytes(5_000);
        firstMux.getOutputStream(0).write(control);
        firstMux.getOutputStream(1).write(file);

        assertArrayEquals(control, readFully(secondMux.getInputStream(0), control.length));
        assertArrayEquals(file, readFully(secondMux.getInputStream(1), file.length));
    }

    @Test
    void recoversFromLostDatagrams() throws Exception {
        connect();

        final byte[] payload = randomBytes(4_000);
        first.dropNextPackets(3);
        firstMux.getOutputStream(0).write(payload);

        assertArrayEquals(payload, readFully(secondMux.getInputStream(0), payload.length));
    }

    @Test
    void resendsOnlyTheLostSegment() throws Exception {
        connect();

        final int segments = 20;
        final byte[] payload = randomBytes(segments * 1140);
        first.dropDataFrame(5);
        firstMux.getOutputStream(0).write(payload);

        assertArrayEquals(payload, readFully(secondMux.getInputStream(0), payload.length));
        assertEquals(segments + 1, first.dataFramesSent(), "only the lost segment should have been resent");
    }

    @Test
    void transfersALargePayloadDespitePeriodicLoss() throws Exception {
        connect();

        // larger than the receive buffer, so that flow control is exercised as well
        final byte[] payload = randomBytes(3 * 1024 * 1024);
        first.dropEveryDataFrame(25);
        assertTransferred(0, payload, 10);
    }

    // an RTT above the minimum RTO (e.g. a distant TURN relay) must not cause spurious retransmissions
    @Test
    void doesNotRetransmitOnASlowPath() throws Exception {
        first.delay(200);
        second.delay(200);
        connect();

        // several flights, so that later ones run on the measured RTT
        final int segments = 150;
        assertTransferred(0, randomBytes(segments * 1140), 12);
        assertEquals(segments, first.dataFramesSent(), "no segment should have been resent");
    }

    @Test
    void recoversFromLossOnASlowPath() throws Exception {
        first.delay(150);
        second.delay(150);
        connect();

        first.dropEveryDataFrame(30);
        assertTransferred(0, randomBytes(100 * 1140), 12);
    }

    // without ACKs, two streams together send no more than the initial window of 32 segments
    @Test
    void sharesOneCongestionWindowAcrossStreams() {
        connect();
        second.blackhole(); // no ACKs: nothing leaves the window

        final Thread firstWriter = startWriter(0, randomBytes(100 * 1140));
        final Thread secondWriter = startWriter(1, randomBytes(100 * 1140));
        waitUntil(() -> isWaitingForSendSpace(firstWriter) && isWaitingForSendSpace(secondWriter));

        assertEquals(32, first.dataFramesSent(0) + first.dataFramesSent(1));
    }

    // while the session is active, a bulk stream gets half of the window, so the session finds room
    @Test
    void limitsABulkStreamWhileThePriorityStreamIsActive() throws Exception {
        connect();
        second.blackhole();

        firstMux.getOutputStream(0).write(randomBytes(100)); // stays unacknowledged: session active
        final Thread bulkWriter = startWriter(1, randomBytes(100 * 1140));
        waitUntil(() -> isWaitingForSendSpace(bulkWriter));
        assertEquals(16, first.dataFramesSent(1), "bulk stream should be capped at half the window");

        // the session still has room in the window right away
        firstMux.getOutputStream(0).write(randomBytes(5 * 1140));
        assertEquals(6, first.dataFramesSent(0));
    }

    // a bulk transfer must not hold back the session
    @Test
    void keepsThePriorityStreamResponsiveDuringABulkTransfer() throws Exception {
        first.delay(30);
        second.delay(30);
        connect();

        final byte[] bulk = randomBytes(4 * 1024 * 1024);
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            final Future<byte[]> bulkReceived = executor.submit(() -> readFully(secondMux.getInputStream(1), bulk.length));
            final Future<?> bulkSent = executor.submit(() -> {
                firstMux.getOutputStream(1).write(bulk);
                return null;
            });
            waitUntil(() -> first.dataFramesSent(1) >= 32); // the bulk transfer fills the initial window

            final byte[] message = randomBytes(100);
            final long start = System.nanoTime();
            firstMux.getOutputStream(0).write(message);
            assertArrayEquals(message, readFully(secondMux.getInputStream(0), message.length));
            final long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(elapsedMs < 500, "the session message took " + elapsedMs + "ms behind the bulk transfer");

            bulkSent.get(10, TimeUnit.SECONDS);
            assertArrayEquals(bulk, bulkReceived.get(10, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void doesNotStarveABulkStreamBehindASaturatingPriorityStream() throws Exception {
        first.delay(20);
        second.delay(20);
        connect();

        final AtomicBoolean stop = new AtomicBoolean(false);
        final byte[] chunk = randomBytes(64 * 1024);
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            executor.submit(() -> {
                final OutputStream out = firstMux.getOutputStream(0);
                while (!stop.get()) {
                    out.write(chunk);
                }
                return null;
            });
            executor.submit(() -> {
                final InputStream in = secondMux.getInputStream(0);
                final byte[] sink = new byte[64 * 1024];
                while (!stop.get() && in.read(sink) >= 0) {
                    // drain the priority stream
                }
                return null;
            });
            assertTransferred(1, randomBytes(300 * 1024), 10);
        } finally {
            stop.set(true);
            executor.shutdownNow();
        }
    }

    // close(), the receiver (endpoint gone) and the linger timer may all tear down at once
    @Test
    void closesCleanlyWhenTornDownConcurrently() throws Exception {
        final Queue<Throwable> uncaught = new ConcurrentLinkedQueue<>();
        final Thread.UncaughtExceptionHandler previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> uncaught.add(error));
        try {
            for (int i = 0; i < 25; i++) {
                // close() is idempotent, so the resources may close again after the concurrent teardown
                try (InMemoryEndpoint a = new InMemoryEndpoint();
                     InMemoryEndpoint b = new InMemoryEndpoint();
                     ReliableDatagramMultiplexer muxA = new ReliableDatagramMultiplexer(a);
                     ReliableDatagramMultiplexer muxB = new ReliableDatagramMultiplexer(b)) {
                    a.connect(b);
                    b.connect(a);
                    muxA.start();
                    muxB.start();
                    final InputStream in = muxA.getInputStream(0);
                    final OutputStream out = muxA.getOutputStream(0);
                    out.write(randomBytes(5_000));

                    final ExecutorService executor = Executors.newFixedThreadPool(3);
                    try {
                        for (Future<?> closer : List.of(executor.submit(muxA::close), executor.submit(a::close), executor.submit(muxB::close))) {
                            closer.get(5, TimeUnit.SECONDS);
                        }
                    } finally {
                        executor.shutdownNow();
                        b.close();
                    }

                    waitUntil(() -> muxA.isClosed() && muxB.isClosed());
                    assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertThrows(IOException.class, in::read),
                            "a pending read must fail, not block");
                    assertThrows(IOException.class, () -> out.write(1), "a write after the teardown must fail");
                }
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler);
        }
        assertTrue(uncaught.isEmpty(), "uncaught exceptions: " + uncaught);
    }

    // close() is sending its FIN when the receiver hard-closes; close() must not schedule on the dead timer
    @Test
    void closeSurvivesAConcurrentHardClose() throws Exception {
        connect();
        firstMux.getOutputStream(0); // close() sends a FIN per open stream
        final CountDownLatch finSending = first.holdNextFin();

        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            final Future<?> closing = executor.submit(firstMux::close);
            assertTrue(finSending.await(5, TimeUnit.SECONDS), "close() should send a FIN");

            first.close(); // the receiver fails and hard-closes, stopping the timer
            waitUntil(firstMux::isClosed);
            first.releaseFin();

            closing.get(5, TimeUnit.SECONDS); // throws if close() failed
        } finally {
            executor.shutdownNow();
        }
    }

    // ICE start-up race: the peer drops our datagrams until its own checks succeed, seconds later
    @Test
    void resendsAsSoonAsALatePeerBecomesReachable() throws Exception {
        first.connect(second);
        second.connect(first);
        firstMux = new ReliableDatagramMultiplexer(first);
        firstMux.start();
        first.blackhole(); // the peer drops our datagrams for now

        final byte[] hello = randomBytes(300);
        firstMux.getOutputStream(0).write(hello);
        // sent, resent at 1 s and 3 s: the next timeout is only at 7 s
        waitUntil(() -> first.dataFramesSent() >= 3);

        first.blackhole(false);
        secondMux = new ReliableDatagramMultiplexer(second);
        secondMux.start();

        assertArrayEquals(hello, readWithin(secondMux.getInputStream(0), hello.length, 1_500));
    }

    @Test
    void reassemblesOutOfOrderDatagrams() throws Exception {
        connect();

        final byte[] payload = randomBytes(2_500);
        first.holdNextPacket();
        firstMux.getOutputStream(0).write(payload);

        assertTrue(first.hasHeldPacket(), "the first datagram should have been held back");
        first.releaseHeldPackets();

        assertArrayEquals(payload, readFully(secondMux.getInputStream(0), payload.length));
    }

    @Test
    void signalsTheEndOfAStream() throws Exception {
        connect();

        final InputStream in = secondMux.getInputStream(0);
        firstMux.closeStream(0);

        assertEquals(-1, in.read());
    }

    @Test
    void ignoresAnAckForDataThatWasNeverSent() throws Exception {
        connect();

        final byte[] payload = randomBytes(2_500);
        first.blackhole();
        firstMux.getOutputStream(0).write(payload);
        // would discard the three unreceived segments
        first.inject(frame(2, 0, 1_000, new byte[0]));
        first.awaitDrained();
        first.blackhole(false);

        assertArrayEquals(payload, readWithin(secondMux.getInputStream(0), payload.length, 5_000));
    }

    @Test
    void ignoresSelectiveAcksForDataThatWasNeverSent() throws Exception {
        connect();

        final byte[] payload = randomBytes(2_500);
        first.blackhole();
        firstMux.getOutputStream(0).write(payload);
        assertEquals(3, first.dataFramesSent());
        // bit i = segment 1 + i: claims all segments from 3, none of them sent
        final byte[] sack = new byte[8_000];
        Arrays.fill(sack, (byte) 0xFF);
        sack[0] = (byte) 0xFC;
        first.inject(frame(2, 0, 0, sack));
        first.awaitDrained();

        // no fast retransmit (and still before the RTO)
        assertEquals(3, first.dataFramesSent());
        first.blackhole(false);
        assertArrayEquals(payload, readWithin(secondMux.getInputStream(0), payload.length, 5_000));
    }

    @Test
    void ignoresUnsupportedStreams() throws Exception {
        connect();

        for (int id = 2; id < 1_000; id++) {
            second.inject(frame(1, id, 0, new byte[]{42}));
        }
        second.inject(frame(1, -1, 0, new byte[]{42}));
        second.awaitDrained();

        assertEquals(0, secondMux.streamCount());
        assertTransferred(0, randomBytes(5_000), 5);
        assertTransferred(1, randomBytes(5_000), 5);
    }

    @Test
    void ignoresSelectiveAcksBelowTheCumulativeAck() throws Exception {
        connect();

        final byte[] payload = randomBytes(2_500);
        first.blackhole();
        firstMux.getOutputStream(0).write(payload);
        assertEquals(3, first.dataFramesSent());
        // claims segments 0 to 2
        first.inject(frame(2, 0, -1, new byte[]{(byte) 0xFF}));
        first.awaitDrained();
        first.blackhole(false);

        assertArrayEquals(payload, readWithin(secondMux.getInputStream(0), payload.length, 5_000));
    }

    /**
     * The whole point of the multiplexer: the JDK TLS implementation can run unchanged on top
     * of the reliable datagram stream. This is what carries the existing object-stream session.
     */
    @Test
    void runsTlsOverTheReliableStream() throws Exception {
        connect();

        final InetAddress loopback = InetAddress.getLoopbackAddress();
        final ReliableDatagramSocket rawClient = new ReliableDatagramSocket(
                firstMux, 0, loopback, 1234, () -> firstMux.closeStream(0));
        final ReliableDatagramSocket rawServer = new ReliableDatagramSocket(
                secondMux, 0, loopback, 4321, () -> secondMux.closeStream(0));

        final SSLContext context = CustomTrustManager.initSslContext(true);
        final SSLSocket client = (SSLSocket) context.getSocketFactory()
                .createSocket(rawClient, loopback.getHostAddress(), 1234, true);
        client.setUseClientMode(true);
        final SSLSocket server = (SSLSocket) context.getSocketFactory()
                .createSocket(rawServer, loopback.getHostAddress(), 4321, true);
        server.setUseClientMode(false);
        server.setNeedClientAuth(true);

        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            final Future<?> serverHandshake = executor.submit(() -> {
                server.startHandshake();
                return null;
            });
            client.startHandshake();
            serverHandshake.get(10, TimeUnit.SECONDS);

            client.getOutputStream().write("ping".getBytes(StandardCharsets.UTF_8));
            client.getOutputStream().flush();
            assertEquals("ping", new String(readFully(server.getInputStream(), 4), StandardCharsets.UTF_8));

            server.getOutputStream().write("pong".getBytes(StandardCharsets.UTF_8));
            server.getOutputStream().flush();
            assertEquals("pong", new String(readFully(client.getInputStream(), 4), StandardCharsets.UTF_8));
        } finally {
            executor.shutdownNow();
            client.close();
            server.close();
        }
    }

    private void connect() {
        first.connect(second);
        second.connect(first);
        firstMux = new ReliableDatagramMultiplexer(first);
        secondMux = new ReliableDatagramMultiplexer(second);
        firstMux.start();
        secondMux.start();
    }

    // writes on the first multiplexer until done or closed
    private Thread startWriter(int streamId, byte[] payload) {
        final Thread writer = new Thread(() -> {
            try {
                firstMux.getOutputStream(streamId).write(payload);
            } catch (IOException closed) {
                // torn down
            }
        }, "TestWriter-" + streamId);
        writer.setDaemon(true);
        writer.start();
        return writer;
    }

    // blocked in awaitSendSpace(), the only timed wait on the write path
    private static boolean isWaitingForSendSpace(Thread writer) {
        return writer.getState() == Thread.State.TIMED_WAITING;
    }

    private static void waitUntil(BooleanSupplier condition) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("condition not met within 5 s");
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
    }

    // writes on the first multiplexer, reading concurrently on the second one
    private void assertTransferred(int streamId, byte[] payload, long timeoutSeconds) throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            final Future<byte[]> received = executor.submit(() -> readFully(secondMux.getInputStream(streamId), payload.length));
            firstMux.getOutputStream(streamId).write(payload);
            assertArrayEquals(payload, received.get(timeoutSeconds, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    private static byte[] readWithin(InputStream in, int length, long timeoutMs) throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            return executor.submit(() -> readFully(in, length)).get(timeoutMs, TimeUnit.MILLISECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        final byte[] data = new byte[length];
        int read = 0;
        while (read < length) {
            final int count = in.read(data, read, length - read);
            if (count < 0) {
                fail("unexpected end of stream after " + read + " of " + length + " bytes");
            }
            read += count;
        }
        return data;
    }

    // raw frame with seq 0, as a peer would send it
    private static byte[] frame(int type, int streamId, int ack, byte[] payload) {
        return ByteBuffer.allocate(20 + payload.length)
                .putShort((short) 0xD1CE)
                .put((byte) type)
                .put((byte) 0)
                .putInt(streamId)
                .putInt(0)
                .putInt(ack)
                .putShort((short) 64)
                .putShort((short) payload.length)
                .put(payload)
                .array();
    }

    private static byte[] randomBytes(int length) {
        final byte[] data = new byte[length];
        new Random(42).nextBytes(data);
        return data;
    }

    /**
     * An in-memory {@link DatagramEndpoint} pair with hooks to drop, hold back and delay
     * datagrams so that the reliability behaviour can be tested deterministically.
     */
    private static final class InMemoryEndpoint implements DatagramEndpoint {

        private final BlockingQueue<byte[]> incoming = new LinkedBlockingQueue<>();
        private final List<byte[]> held = new ArrayList<>();
        // a single thread keeps equally delayed datagrams in order
        private final ScheduledExecutorService delayer = Executors.newSingleThreadScheduledExecutor(r -> {
            final Thread thread = new Thread(r, "InMemoryEndpointDelay");
            thread.setDaemon(true);
            return thread;
        });
        private volatile long delayMs;
        private volatile CountDownLatch finSending;
        private volatile CountDownLatch finRelease;
        private volatile InMemoryEndpoint peer;
        private volatile boolean closed;
        private int dropCount;
        private boolean holdNext;
        private int dataFrames;
        private int dropDataFrame;
        private int dropEveryDataFrame;
        private final Map<Integer, Integer> dataFramesPerStream = new HashMap<>();
        private volatile boolean blackhole;

        void connect(InMemoryEndpoint other) {
            peer = other;
        }

        // one-way delay of every datagram sent by this endpoint
        void delay(long millis) {
            delayMs = millis;
        }

        synchronized void dropNextPackets(int count) {
            dropCount = count;
        }

        synchronized void dropDataFrame(int number) {
            dropDataFrame = number;
        }

        synchronized void dropEveryDataFrame(int interval) {
            dropEveryDataFrame = interval;
        }

        synchronized int dataFramesSent() {
            return dataFrames;
        }

        synchronized int dataFramesSent(int streamId) {
            return dataFramesPerStream.getOrDefault(streamId, 0);
        }

        // blocks the next FIN in send() until releaseFin(); the returned latch opens once it is blocked
        CountDownLatch holdNextFin() {
            finRelease = new CountDownLatch(1);
            finSending = new CountDownLatch(1);
            return finSending;
        }

        void releaseFin() {
            finRelease.countDown();
        }

        // silently discards everything sent from now on
        void blackhole() {
            blackhole(true);
        }

        void blackhole(boolean enabled) {
            blackhole = enabled;
        }

        private boolean dropDataFrame(byte[] data) {
            if (data[2] != 1) {
                return false;
            }
            dataFrames++;
            dataFramesPerStream.merge(ByteBuffer.wrap(data).getInt(4), 1, Integer::sum);
            return dataFrames == dropDataFrame
                    || (dropEveryDataFrame > 0 && dataFrames % dropEveryDataFrame == 0);
        }

        // as if sent by the peer
        void inject(byte[] datagram) {
            incoming.offer(datagram);
        }

        // until the queued datagrams are (very likely) handled
        void awaitDrained() {
            waitUntil(incoming::isEmpty);
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
        }

        synchronized void holdNextPacket() {
            holdNext = true;
        }

        synchronized void releaseHeldPackets() {
            for (byte[] datagram : held) {
                peer.incoming.offer(datagram);
            }
            held.clear();
        }

        synchronized boolean hasHeldPacket() {
            return !held.isEmpty();
        }

        @Override
        public void send(byte[] data) throws IOException {
            final InMemoryEndpoint target = peer;
            if (target == null || closed) {
                throw new IOException("endpoint closed");
            }
            if (data[2] == 3 && finSending != null && finSending.getCount() > 0) {
                finSending.countDown();
                try {
                    finRelease.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            synchronized (this) {
                if (dropDataFrame(data) || blackhole) {
                    return;
                }
                if (dropCount > 0) {
                    dropCount--;
                    return;
                }
                if (holdNext) {
                    holdNext = false;
                    held.add(data.clone());
                    return;
                }
            }
            final byte[] copy = data.clone();
            if (delayMs > 0) {
                delayer.schedule(() -> target.incoming.offer(copy), delayMs, TimeUnit.MILLISECONDS);
            } else {
                target.incoming.offer(copy);
            }
        }

        @Override
        public byte[] receive() throws IOException {
            while (!closed) {
                try {
                    final byte[] datagram = incoming.poll(100, TimeUnit.MILLISECONDS);
                    if (datagram != null) {
                        return datagram;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted", e);
                }
            }
            throw new IOException("endpoint closed");
        }

        @Override
        public void close() {
            closed = true;
            delayer.shutdownNow();
        }
    }
}
