package mpo.dayon.common.network;

import java.awt.Point;
import java.awt.im.InputContext;
import java.io.File;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import mpo.dayon.common.network.message.*;

import mpo.dayon.common.capture.CaptureEngineConfiguration;
import mpo.dayon.common.compressor.CompressorEngineConfiguration;
import mpo.dayon.common.buffer.MemByteBuffer;
import mpo.dayon.common.concurrent.DefaultThreadFactoryEx;
import mpo.dayon.common.concurrent.Executable;
import mpo.dayon.common.squeeze.CompressionMethod;
import mpo.dayon.common.version.Version;

public class NetworkSender {
    private final ObjectOutputStream out;

    private ScheduledThreadPoolExecutor executor;

    private Semaphore semaphore;

    private final Semaphore mousePermit = new Semaphore(1);

    private int queueSize;

    NetworkSender(ObjectOutputStream out) {
        this.out = out;
    }

    /**
     * The compressor engine has merged (into its internal queue) captures
     * waiting to be sent over the network. So I guess the queue-size should not
     * be too big as we would sent old captures for nothing - think about the
     * mouse location messages as well ...
     */
    public void start(int queueSize) {
        // THREAD = 1
        //
        // We're serializing access to the output stream (i.e., socket) (!)
        this.queueSize = queueSize;
        executor = new ScheduledThreadPoolExecutor(1);
        executor.setThreadFactory(new DefaultThreadFactoryEx("NetworkSender"));
        semaphore = new Semaphore(queueSize, true);
    }

    public void startHeartbeat(long intervalMs) {
        executor.scheduleAtFixedRate(this::heartbeat, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    public void cancel() {
        if (executor != null) {
            executor.shutdownNow();
        }
        if (semaphore != null) {
            // Producers may be blocked in send(...) because the sender thread is
            // stuck on a dead socket. Release the permits so they wake up and
            // their messages are rejected by the shutdown executor instead of
            // blocking the reconnect forever.
            semaphore.release(queueSize);
        }
    }

    /**
     * Might block (!)
     * <p/>
     * Assisted 2 assistant.
     */
    public void sendHello(char osId) {
        final Version version = Version.get();
        final String inputLocale = InputContext.getInstance().getLocale().toString();
        send(true, new NetworkHelloMessage(version.getMajor(), version.getMinor(), osId, inputLocale));
    }

    /**
     * Might block (!)
     * <p/>
     * Assisted 2 assistant.
     */
    public void sendCapture(int captureId, CompressionMethod compressionMethod, CompressorEngineConfiguration compressionConfiguration,
                            MemByteBuffer compressed) {
        send(true, new NetworkCaptureMessage(captureId, compressionMethod, compressionConfiguration, compressed));
    }

    /**
     * Might block (!)
     * <p/>
     * Assisted 2 assistant.
     */
    public boolean sendMouseLocation(Point location) {
        // No point to buffer old location of the mouse - here the mouse engine
        // is directly connected
        // to that post (i.e., there'no intermediate queue as for the capture
        // engine and its compressor
        // engine in between).

        // own permit: captures hold theirs while being written and would starve the mouse
        if (!mousePermit.tryAcquire()) {
            return false;
        }
        try {
            executor.execute(new MyExecutable(executor, mousePermit, out, new NetworkMouseLocationMessage(location.x, location.y)));
        } catch (RejectedExecutionException ex) {
            mousePermit.release();
        }
        return true;
    }

    /**
     * Might block (!)
     * <p/>
     * Assistant 2 assisted.
     */
    public void sendCaptureConfiguration(CaptureEngineConfiguration configuration, boolean monochromePeer) {
        send(true, new NetworkCaptureConfigurationMessage(configuration, monochromePeer));
    }

    /**
     * Might block (!)
     * <p/>
     * Assistant 2 assisted.
     */
    public void sendCompressorConfiguration(CompressorEngineConfiguration configuration) {
        send(true, new NetworkCompressorConfigurationMessage(configuration));
    }

    /**
     * Might block (!)
     * <p/>
     * Assistant 2 assisted.
     */
    public void sendMouseControl(NetworkMouseControlMessage message) {
        send(true, message);
    }

    /**
     * Might block (!)
     * <p/>
     * Assistant 2 assisted.
     */
    public void sendKeyControl(NetworkKeyControlMessage message) {
        send(true, message);
    }

    /**
     * Might block (!)
     * <p/>
     * Assistant 2 assisted .
     */
    public void sendRemoteClipboardRequest() {
        send(true, new NetworkClipboardRequestMessage());
    }

    /**
     * Might block (!)
     * <p/>
     * Assistant 2 assisted .
     */
    public void sendScreenshotRequest() {
        send(true, new NetworkScreenshotRequestMessage());
    }

    /**
     * Might block (!)
     * <p/>
     * Assistant 2 assisted or vice versa.
     */
    void sendClipboardContentText(String text, int size) {
        send(true, new NetworkClipboardTextMessage(text, size));
    }

    /**
     * Might block (!)
     * <p/>
     * Assistant 2 assisted or vice versa.
     */
    void sendClipboardContentGraphic(TransferableImage image) {
        send(true, new NetworkClipboardGraphicMessage(image));
    }

    /**
     * Might block (!)
     * <p/>
     * Assistant 2 assisted or vice versa.
     *
     * @return true when a message was queued, false when no readable file was left
     */
    boolean sendClipboardContentFiles(List<File> files, long size, String basePath) {
        final NetworkClipboardFilesMessage message = new NetworkClipboardFilesMessage(files, size, basePath);
        if (message.isEmpty()) {
            return false;
        }
        send(true, message);
        return true;
    }

    /**
     * Assisted 2 assistant.
     */
    public void sendResizeScreen(int width, int height) {
        send(true, new NetworkResizeScreenMessage(width, height));
    }

    /**
     * Assisted 2 assistant.
     */
    public void sendGoodbye() {
        sendWithoutPermit(new NetworkGoodbyeMessage());
    }

    /**
     * Assisted 2 assistant.
     */
    public void ping() {
        sendWithoutPermit(new NetworkPingMessage());
    }

    public void heartbeat() {
        sendWithoutPermit(new NetworkHeartbeatMessage());
    }

    // bypasses the queue limit, so it must not release a permit
    private void sendWithoutPermit(NetworkMessage message) {
        try {
            executor.execute(new MyExecutable(executor, null, out, message));
        } catch (RejectedExecutionException ex) {
            // sender cancelled
        }
    }

    private void send(boolean acquireSemaphore, NetworkMessage message) {
        try {
            if (acquireSemaphore) {
                semaphore.acquire();
            }
            executor.execute(new MyExecutable(executor, semaphore, out, message));
        } catch (RejectedExecutionException ex) {
            semaphore.release(); // unlikely as we have an unbounded queue
            // (!)
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static class MyExecutable extends Executable {
        private final Semaphore semaphore;
        private final ObjectOutputStream out;
        private final NetworkMessage message;

        MyExecutable(ExecutorService executor, Semaphore semaphore, ObjectOutputStream out, NetworkMessage message) {
            super(executor);
            this.semaphore = semaphore;
            this.out = out;
            this.message = message;
        }

        // holds the permit until written, so no stale capture queues up behind a slow link
        @Override
        protected void execute() throws IOException {
            try {
                NetworkMessage.marshallMagicNumber(out);
                message.marshall(out);
                out.flush();
            } finally {
                if (semaphore != null) {
                    semaphore.release();
                }
            }
        }

    }

}
