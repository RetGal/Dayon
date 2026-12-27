package mpo.dayon.common.network;

import mpo.dayon.common.capture.Gray8Bits;
import mpo.dayon.common.compressor.CompressorEngineConfiguration;
import mpo.dayon.common.buffer.MemByteBuffer;
import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.capture.CaptureTile;
import mpo.dayon.common.network.message.NetworkKeyControlMessage;
import mpo.dayon.common.network.message.NetworkMessageType;
import mpo.dayon.common.network.message.NetworkMouseControlMessage;
import mpo.dayon.common.squeeze.CompressionMethod;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIf;
import org.mockito.ArgumentCaptor;

import java.awt.*;
import java.awt.im.InputContext;
import java.io.File;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.lang.Long.sum;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class NetworkSenderTest {

    private static final byte MAGIC_NUMBER = (byte) 170;
    private static final int PRESSED = 1;
    private static final int RELEASED = 1 << 1;

    private ObjectOutputStream outMock;
    private ArgumentCaptor<Integer> valueCaptor;
    private NetworkSender sender;

    @BeforeEach
    void init() {
        outMock = mock(ObjectOutputStream.class);
        valueCaptor = ArgumentCaptor.forClass(int.class);
        sender = new NetworkSender(outMock);
        sender.start(1);
    }

    @AfterEach
    void tearDown() {
        sender.cancel();
        try {
            outMock.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
        valueCaptor = null;
        outMock = null;
        sender = null;
    }

    static boolean isLocaleNull() {
        return InputContext.getInstance().getLocale() == null;
    }

    @Test
    @DisabledIf("isLocaleNull")
    void sendHello() throws IOException {
        // given
        final char osId = 'l';
        final String inputLocale = InputContext.getInstance().getLocale().toString();
        // when
        sender.sendHello(osId);
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.HELLO.ordinal());
        verify(outMock, times(2)).writeInt(anyInt());
        verify(outMock).writeChar(osId);
        verify(outMock).writeUTF(inputLocale);
    }


    @Test
    void sendCapture() throws IOException {
        // given
        CaptureTile[] dirty = new CaptureTile[0];
        int noNewCompressionConfig = 0;
        int captureId = 1;
        // when
        sender.sendCapture(captureId, CompressionMethod.XZ, null, new MemByteBuffer());
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.CAPTURE.ordinal());
        verify(outMock, atLeastOnce()).writeInt(valueCaptor.capture()); // two would be perfect though
        verify(outMock).writeByte(noNewCompressionConfig);
        final List<Integer> capturedValues = valueCaptor.getAllValues();
        int first = capturedValues.get(0);
        int last = capturedValues.get(capturedValues.size() - 1);
        assertEquals(captureId, first);
        assertEquals(dirty.length, last);
    }

    @Test
    void sendMouseLocation() throws IOException {
        // given
        Point location = new Point(7, 21);
        // when
        sender.sendMouseLocation(location);
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.MOUSE_LOCATION.ordinal());
        verify(outMock, times(2)).writeShort(valueCaptor.capture());
        final List<Integer> capturedValues = valueCaptor.getAllValues();
        int first = capturedValues.get(0);
        int last = capturedValues.get(capturedValues.size() - 1);
        assertEquals(location.x, first);
        assertEquals(location.y, last);
    }

    @Test
    void sendCaptureConfigurationToLegacyPeerShouldNotIncludeCaptureColorValue() throws IOException {
        // given
        CaptureEngineConfiguration configuration = new CaptureEngineConfiguration();
        boolean monochromePeer = true;
        // when
        sender.sendCaptureConfiguration(configuration, monochromePeer);
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.CAPTURE_CONFIGURATION.ordinal());
        verify(outMock).writeByte(configuration.getCaptureQuantization().ordinal());
        verify(outMock).writeInt(configuration.getCaptureTick());
    }

    @Test
    void sendCaptureConfigurationIncludeTheRightCaptureColorValue() throws IOException {
        // given
        CaptureEngineConfiguration configuration = new CaptureEngineConfiguration(333, Gray8Bits.X_16, true);
        boolean monochromePeer = false;
        // when
        sender.sendCaptureConfiguration(configuration, monochromePeer);
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.CAPTURE_CONFIGURATION.ordinal());
        verify(outMock).writeByte(configuration.getCaptureQuantization().ordinal());
        verify(outMock).writeInt(configuration.getCaptureTick());
        verify(outMock).writeShort(1);
    }

    @Test
    void sendCompressorConfiguration() throws IOException {
        // given
        CompressorEngineConfiguration configuration = new CompressorEngineConfiguration(CompressionMethod.XZ, true, 1024, 512);
        // when
        sender.sendCompressorConfiguration(configuration);
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.COMPRESSOR_CONFIGURATION.ordinal());
        verify(outMock).writeByte(configuration.getMethod().ordinal());
        verify(outMock).writeInt(configuration.getCacheMaxSize());
        verify(outMock).writeInt(configuration.getCachePurgeSize());
    }

    @Test
    void sendMouseControl() throws IOException {
        // given
        final int x = 1;
        final int y = 3;
        NetworkMouseControlMessage message = new NetworkMouseControlMessage(x, y, NetworkMouseControlMessage.ButtonState.RELEASED, NetworkMouseControlMessage.BUTTON1);
        // when
        sender.sendMouseControl(message);
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.MOUSE_CONTROL.ordinal());
        verify(outMock, times(2)).writeShort(valueCaptor.capture());
        verify(outMock, times(1)).writeInt(valueCaptor.capture());
        final List<Integer> capturedValues = valueCaptor.getAllValues();
        int first = capturedValues.get(0);
        int second = capturedValues.get(1);
        int last = capturedValues.get(capturedValues.size() - 1);
        assertEquals(x, first);
        assertEquals(y, second);
        assertEquals(sum(RELEASED, NetworkMouseControlMessage.BUTTON1), last);
    }

    @Test
    void sendKeyControl() throws IOException {
        // given
        final int keyCode = 61;
        final char keyChar = 'a';
        NetworkKeyControlMessage message = new NetworkKeyControlMessage(NetworkKeyControlMessage.KeyState.PRESSED, keyCode, keyChar);
        // when
        sender.sendKeyControl(message);
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.KEY_CONTROL.ordinal());
        verify(outMock, atLeastOnce()).writeInt(valueCaptor.capture()); // two would be perfect though
        verify(outMock, times(1)).writeChar(valueCaptor.capture());
        final List<Integer> capturedValues = valueCaptor.getAllValues();
        int first = capturedValues.get(0);
        int second = capturedValues.get(1);
        int last = capturedValues.get(capturedValues.size() - 1);
        assertEquals(PRESSED, first);
        assertEquals(keyCode, second);
        assertEquals(keyChar, last);
    }

    @Test
    void sendRemoteClipboardRequest() throws IOException {
        // when
        sender.sendRemoteClipboardRequest();
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock).writeByte(NetworkMessageType.CLIPBOARD_REQUEST.ordinal());
    }

    @Test
    void sendClipboardContentText() throws IOException {
        // given
        final String payload = "hakuma matata";
        // when
        sender.sendClipboardContentText(payload, payload.getBytes().length);
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.CLIPBOARD_TEXT.ordinal());
        verify(outMock).writeUTF(payload);
    }

    @Test
    void sendClipboardContentFilesWithoutReadableFilesSendsNothing() {
        // given
        final File missing = new File("does-not-exist.txt");

        // when
        final boolean sent = sender.sendClipboardContentFiles(Collections.singletonList(missing), 0, "");

        // then
        assertFalse(sent);
        verifyNoInteractions(outMock);
    }

    @Test
    void sendResizeScreen() throws IOException {
        // given
        final int width = 256;
        final int height = 32;
        // when
        sender.sendResizeScreen(width, height);
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.RESIZE.ordinal());
        verify(outMock, atLeastOnce()).writeInt(valueCaptor.capture()); // two would be perfect though
        final List<Integer> capturedValues = valueCaptor.getAllValues();
        int first = capturedValues.get(0);
        int last = capturedValues.get(capturedValues.size() - 1);
        assertEquals(width, first);
        assertEquals(height, last);
    }

    @Test
    void sendHeartbeat() throws IOException {
        // when
        sender.heartbeat();
        // then
        verify(outMock, timeout(250)).writeByte(MAGIC_NUMBER);
        verify(outMock, timeout(250)).writeByte(NetworkMessageType.HEARTBEAT.ordinal());
    }

    @Test
    void startHeartbeatSendsHeartbeatsPeriodically() throws IOException {
        // when
        sender.startHeartbeat(10);
        // then
        verify(outMock, timeout(1000).atLeast(3)).writeByte(NetworkMessageType.HEARTBEAT.ordinal());
    }

    @Test
    void cancelStopsTheHeartbeat() throws Exception {
        // given
        sender.startHeartbeat(10);
        verify(outMock, timeout(1000).atLeastOnce()).writeByte(NetworkMessageType.HEARTBEAT.ordinal());

        // when
        sender.cancel();
        clearInvocations(outMock);

        // then
        verify(outMock, after(100).never()).writeByte(NetworkMessageType.HEARTBEAT.ordinal());
    }

    @Test
    void messagesWithoutPermitDoNotWidenTheSendQueue() throws Exception {
        // given - messages bypassing the queue limit were sent before
        sender.heartbeat();
        sender.ping();
        sender.sendGoodbye();
        verify(outMock, timeout(1000).times(3)).flush();

        // the sender thread gets stuck writing to a dead socket
        final CountDownLatch writeStarted = new CountDownLatch(1);
        final CountDownLatch releaseWrite = new CountDownLatch(1);
        doAnswer(invocation -> {
            writeStarted.countDown();
            releaseWrite.await(10, TimeUnit.SECONDS);
            return null;
        }).when(outMock).writeByte(anyInt());
        sender.sendResizeScreen(1, 1);
        assertTrue(writeStarted.await(5, TimeUnit.SECONDS));

        // when - the message being written holds the only permit
        final CountDownLatch producerReturned = new CountDownLatch(1);
        final Thread producer = new Thread(() -> {
            sender.sendResizeScreen(2, 2);
            producerReturned.countDown();
        });
        producer.start();

        // then - leaked permits would let the second producer through
        try {
            assertFalse(producerReturned.await(200, TimeUnit.MILLISECONDS),
                    "the queue limit must not grow with messages that took no permit");
        } finally {
            releaseWrite.countDown();
            producer.join(5_000);
        }
    }

    @Test
    void messagesWithoutPermitAfterCancelAreDropped() {
        // given
        sender.cancel();

        // when, then
        assertDoesNotThrow(() -> {
            sender.heartbeat();
            sender.ping();
            sender.sendGoodbye();
        });
    }

    @Test
    void cancelWakesUpProducersBlockedOnTheSendQueue() throws Exception {
        // given - the sender thread is stuck writing to a dead socket
        final CountDownLatch firstWriteStarted = new CountDownLatch(1);
        final CountDownLatch releaseFirstWrite = new CountDownLatch(1);
        final AtomicBoolean firstWrite = new AtomicBoolean();
        doAnswer(invocation -> {
            if (firstWrite.compareAndSet(false, true)) {
                firstWriteStarted.countDown();
                releaseFirstWrite.await(10, TimeUnit.SECONDS);
            }
            return null;
        }).when(outMock).writeByte(anyInt());

        // the first message keeps the sender thread busy and holds the only
        // permit until written, so the second producer blocks on acquire()
        sender.sendResizeScreen(1, 1);
        assertTrue(firstWriteStarted.await(5, TimeUnit.SECONDS));

        final CountDownLatch producerReturned = new CountDownLatch(1);
        final Thread producer = new Thread(() -> {
            sender.sendResizeScreen(2, 2);
            producerReturned.countDown();
        });
        producer.start();
        assertFalse(producerReturned.await(200, TimeUnit.MILLISECONDS),
                "the producer should block while the sender is stuck");

        // when
        sender.cancel();

        // then
        try {
            assertTrue(producerReturned.await(5, TimeUnit.SECONDS), "cancel must wake up blocked producers");
        } finally {
            releaseFirstWrite.countDown();
            producer.join(5_000);
        }
    }

    @Test
    void permitIsHeldUntilTheMessageIsWritten() throws Exception {
        // given - the sender thread is busy writing a large capture over a slow link
        final CountDownLatch writeStarted = new CountDownLatch(1);
        final CountDownLatch finishWrite = new CountDownLatch(1);
        final AtomicBoolean firstWrite = new AtomicBoolean();
        doAnswer(invocation -> {
            if (firstWrite.compareAndSet(false, true)) {
                writeStarted.countDown();
                finishWrite.await(10, TimeUnit.SECONDS);
            }
            return null;
        }).when(outMock).writeByte(anyInt());
        sender.sendResizeScreen(1, 1);
        assertTrue(writeStarted.await(5, TimeUnit.SECONDS));

        // when - the next producer must not queue a stale message behind the running write
        final CountDownLatch producerReturned = new CountDownLatch(1);
        final Thread producer = new Thread(() -> {
            sender.sendResizeScreen(2, 2);
            producerReturned.countDown();
        });
        producer.start();
        try {
            assertFalse(producerReturned.await(200, TimeUnit.MILLISECONDS), "the permit must be held while writing");

            // then - the permit is free again once the write is done
            finishWrite.countDown();
            assertTrue(producerReturned.await(5, TimeUnit.SECONDS), "the permit must be released after writing");
        } finally {
            finishWrite.countDown();
            producer.join(5_000);
        }
    }

    @Test
    void mouseLocationIsNotStarvedByCaptures() throws Exception {
        // given - a capture is being written and the next one already waits for the permit
        final CountDownLatch writeStarted = new CountDownLatch(1);
        final CountDownLatch finishWrite = new CountDownLatch(1);
        final AtomicBoolean firstWrite = new AtomicBoolean();
        doAnswer(invocation -> {
            if (firstWrite.compareAndSet(false, true)) {
                writeStarted.countDown();
                finishWrite.await(10, TimeUnit.SECONDS);
            }
            return null;
        }).when(outMock).writeByte(anyInt());
        final CountDownLatch nextMessageStarted = new CountDownLatch(1);
        doAnswer(invocation -> {
            if (Integer.valueOf(2).equals(invocation.getArgument(0))) {
                nextMessageStarted.countDown();
            }
            return null;
        }).when(outMock).writeInt(anyInt());
        sender.sendResizeScreen(1, 1);
        assertTrue(writeStarted.await(5, TimeUnit.SECONDS));
        final CountDownLatch producerReturned = new CountDownLatch(1);
        final Thread producer = new Thread(() -> {
            sender.sendResizeScreen(2, 2);
            producerReturned.countDown();
        });
        producer.start();
        try {
            assertFalse(producerReturned.await(200, TimeUnit.MILLISECONDS));

            // when, then - the mouse location has its own permit, but only one may be pending
            assertTrue(sender.sendMouseLocation(new Point(1, 1)), "the mouse location must not wait for the capture permit");
            assertFalse(sender.sendMouseLocation(new Point(2, 2)), "stale mouse locations must not pile up");

            // and the mouse permit is free again once its location is written
            finishWrite.countDown();
            assertTrue(nextMessageStarted.await(5, TimeUnit.SECONDS), "the queued capture should be written after the mouse location");
            assertTrue(sender.sendMouseLocation(new Point(3, 3)), "the mouse permit must be released after writing");
        } finally {
            finishWrite.countDown();
            producer.join(5_000);
        }
    }
}
