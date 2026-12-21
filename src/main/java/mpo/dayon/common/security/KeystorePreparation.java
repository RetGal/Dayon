package mpo.dayon.common.security;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Lets the network engines wait for the keystore, which each platform prepares in the background at startup.
 */
public final class KeystorePreparation {

    private static final AtomicReference<CompletableFuture<Void>> PREPARATION =
            new AtomicReference<>(CompletableFuture.completedFuture(null));

    private KeystorePreparation() {
    }

    public static void start(Runnable preparation) {
        PREPARATION.set(CompletableFuture.runAsync(preparation));
    }

    /**
     * Blocks until the preparation is done, returns immediately if none was started
     */
    public static void await() {
        PREPARATION.get().join();
    }
}
