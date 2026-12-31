package mpo.dayon.android;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

import mpo.dayon.common.security.CustomTrustManager;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class KeystoreFactoryTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final Locale defaultLocale = Locale.getDefault();

    @Before
    public void setUp() {
        System.setProperty("dayon.application.name", "dayon_assistant");
        System.setProperty("dayon.home", folder.getRoot().getAbsolutePath());
    }

    @After
    public void tearDown() {
        Locale.setDefault(defaultLocale);
    }

    @Test
    public void createsAValidSelfSignedCertificate() throws Exception {
        // given
        final File home = folder.newFolder();

        // when
        KeystoreFactory.prepare(home);

        // then
        final X509Certificate certificate = readCertificate(home);
        certificate.verify(certificate.getPublicKey());
        certificate.checkValidity();
        assertEquals("CN=Dayon!", certificate.getSubjectX500Principal().getName());
        assertEquals(certificate.getSubjectX500Principal(), certificate.getIssuerX500Principal());
        assertEquals(3, certificate.getVersion());
        assertTrue(certificate.getSerialNumber().signum() > 0);
        assertFalse(home.toPath().resolve("keystore.jks.tmp").toFile().exists());
    }

    @Test
    public void createsAValidCertificateWithNonAsciiDigitsInTheDefaultLocale() throws Exception {
        // given
        Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"));
        final File home = folder.newFolder();

        // when
        KeystoreFactory.prepare(home);

        // then
        readCertificate(home).checkValidity();
    }

    @Test
    public void keepsAnExistingKeystore() throws Exception {
        // given
        final File home = folder.newFolder();
        final Path keystore = home.toPath().resolve(KeystoreFactory.KEYSTORE);
        final byte[] existing = {1, 2, 3};
        Files.write(keystore, existing);

        // when
        KeystoreFactory.prepare(home);

        // then
        assertArrayEquals(existing, Files.readAllBytes(keystore));
    }

    @Test
    public void replacesTheLeftoverOfAnInterruptedRun() throws Exception {
        // given
        final File home = folder.newFolder();
        final Path leftover = home.toPath().resolve("keystore.jks.tmp");
        Files.write(leftover, new byte[]{1, 2, 3});

        // when
        KeystoreFactory.prepare(home);

        // then
        assertNotNull(readCertificate(home));
        assertFalse(leftover.toFile().exists());
    }

    @Test
    public void everyInstallationIsIdentifiedByItsOwnCertificate() throws Exception {
        // given
        final File assistantHome = folder.newFolder();
        final File assistedHome = folder.newFolder();
        KeystoreFactory.prepare(assistantHome);
        KeystoreFactory.prepare(assistedHome);

        // when - mutual TLS as in a session
        final byte[][] seen = handshake(sslContext(assistantHome), sslContext(assistedHome));

        // then - each side sees the individual certificate of the other one
        assertArrayEquals(readCertificate(assistedHome).getEncoded(), seen[0]);
        assertArrayEquals(readCertificate(assistantHome).getEncoded(), seen[1]);
        assertFalse(Arrays.equals(seen[0], seen[1]));
    }

    private static X509Certificate readCertificate(File home) throws Exception {
        final KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(home.toPath().resolve(KeystoreFactory.KEYSTORE))) {
            keyStore.load(in, "spasspass".toCharArray());
        }
        return (X509Certificate) keyStore.getCertificate("genkey");
    }

    private static SSLContext sslContext(File home) throws Exception {
        System.setProperty("dayon.home", home.getAbsolutePath());
        return CustomTrustManager.initSslContext(false);
    }

    /**
     * @return the peer certificates as seen by the server and by the client
     */
    private static byte[][] handshake(SSLContext serverContext, SSLContext clientContext) throws Exception {
        final InetAddress loopback = InetAddress.getLoopbackAddress();
        try (SSLServerSocket server = (SSLServerSocket) serverContext.getServerSocketFactory().createServerSocket(0, 1, loopback)) {
            server.setNeedClientAuth(true);
            server.setSoTimeout(10_000);
            final CompletableFuture<byte[]> seenByServer = CompletableFuture.supplyAsync(() -> {
                try (SSLSocket accepted = (SSLSocket) server.accept()) {
                    final byte[] certificate = peerCertificate(accepted);
                    accepted.getOutputStream().write(1);
                    return certificate;
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            });
            try (SSLSocket client = (SSLSocket) clientContext.getSocketFactory().createSocket(loopback, server.getLocalPort())) {
                client.setSoTimeout(10_000);
                final byte[] seenByClient = peerCertificate(client);
                assertEquals(1, client.getInputStream().read());
                return new byte[][]{seenByServer.join(), seenByClient};
            }
        }
    }

    private static byte[] peerCertificate(SSLSocket socket) throws Exception {
        socket.startHandshake();
        final SSLSession session = socket.getSession();
        assertEquals("TLSv1.3", session.getProtocol());
        return session.getPeerCertificates()[0].getEncoded();
    }
}
