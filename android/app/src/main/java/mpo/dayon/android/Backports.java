package mpo.dayon.android;

import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.stream.Stream;

/**
 * JDK methods used by libraries but missing on Android: the calls are redirected here at build time
 * (see app/build.gradle).
 */
public final class Backports {

    private Backports() {
    }

    /**
     * java.net.NetworkInterface.networkInterfaces() (Java 9), called by ice4j.
     */
    public static Stream<NetworkInterface> networkInterfaces() throws SocketException {
        return Collections.list(NetworkInterface.getNetworkInterfaces()).stream();
    }
}
