package mpo.dayon.assisted.mouse;

import mpo.dayon.common.concurrent.RunnableEx;
import mpo.dayon.common.event.Listeners;
import mpo.dayon.common.log.Log;

import java.awt.*;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MouseEngine {
    private static final long TICK_NANOS = TimeUnit.MILLISECONDS.toNanos(50);
    private static final long IDLE_NANOS = TimeUnit.SECONDS.toNanos(59);
    private final Listeners<MouseEngineListener> listeners = new Listeners<>();
    private final Thread thread;
    private final AtomicBoolean running = new AtomicBoolean();
    private final Random random = new Random();

    public MouseEngine(MouseEngineListener listener) {
        listeners.add(listener);
        thread = new Thread(new RunnableEx() {
            @Override
            protected void doRun() {
                try {
                    MouseEngine.this.mainLoop();
                } catch (InterruptedException e) {
                    thread.interrupt();
                }
            }
        }, "MouseEngine");
    }

    public void start() {
        if (running.get()) {
            Log.debug("MouseEngine already running");
            return;
        }
        Log.debug("MouseEngine start");
        running.set(true);
        thread.start();
    }

    public void stop() {
        Log.debug("MouseEngine stop");
        running.set(false);
        if (thread != null) {
            thread.interrupt();
        }
    }

    @SuppressWarnings("squid:S2189")
    private void mainLoop() throws InterruptedException {
        long start = System.nanoTime();
        long lastMovement = start;
        int captureCount = 0;
        Point previous = new Point(-1, -1);

        while (running.get()) {
            final PointerInfo pointerInfo = MouseInfo.getPointerInfo();
            // can happen if windows the ctrl + alt + delete screen is active
            if (pointerInfo != null) {
                final Point current = pointerInfo.getLocation();
                if (current.equals(previous) && System.nanoTime() - lastMovement > IDLE_NANOS) {
                    moveMouse(current);
                }
                if (!current.equals(previous) && fireOnLocationUpdated(current)) {
                    previous = current;
                    lastMovement = System.nanoTime();
                }
            }
            ++captureCount;
            captureCount += syncOnTick(start, captureCount);
        }
    }

    private static int syncOnTick(final long start, final int captureCount) throws InterruptedException {
        int delayedCaptureCount = 0;
        while (true) {
            final long captureMaxEnd = start + (captureCount + delayedCaptureCount) * TICK_NANOS;
            final long capturePause = captureMaxEnd - System.nanoTime();
            if (capturePause < 0) {
                ++delayedCaptureCount;
            } else if (capturePause > 0) {
                TimeUnit.NANOSECONDS.sleep(capturePause);
                return delayedCaptureCount;
            }
        }
    }

    private void moveMouse(Point current) {
        current.translate(random.nextInt(5) - 2, random.nextInt(3) - 1);
        try {
            new Robot().mouseMove(current.x, current.y);
        } catch (AWTException e) {
            Log.error("Failed to move mouse", e);
        }
    }

    private boolean fireOnLocationUpdated(Point location) {
        return listeners.getListeners().stream().allMatch(listener -> listener.onLocationUpdated(location));
    }

}
