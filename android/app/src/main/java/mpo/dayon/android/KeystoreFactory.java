package mpo.dayon.android;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import mpo.dayon.common.log.Log;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

/**
 * Creates the individual keystore of this installation, as the desktop Runner does by means of the keytool.
 * It is loaded by the CustomTrustManager, which falls back to the bundled (shared) certificate without it.
 */
final class KeystoreFactory {
    static final String KEYSTORE = "keystore.jks";

    // pro forma password as on the desktop, the file is only accessible by this app
    private static final char[] PASSWORD = "spasspass".toCharArray();

    // the desktop uses 4096 bits, which takes too long on a phone
    private static final int KEY_SIZE = 3072;
    private static final int VALIDITY_DAYS = 3210;

    // DER tags
    private static final int INTEGER = 0x02;
    private static final int BIT_STRING = 0x03;
    private static final int UTF8_STRING = 0x0C;
    private static final int UTC_TIME = 0x17;
    private static final int SEQUENCE = 0x30;
    private static final int SET = 0x31;
    private static final int EXPLICIT_0 = 0xA0;

    // sha256WithRSAEncryption (1.2.840.113549.1.1.11) with NULL parameters
    private static final byte[] SHA256_WITH_RSA = der(SEQUENCE,
            new byte[]{0x06, 0x09, 0x2A, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xF7, 0x0D, 0x01, 0x01, 0x0B, 0x05, 0x00});
    // commonName (2.5.4.3)
    private static final byte[] COMMON_NAME = {0x06, 0x03, 0x55, 0x04, 0x03};

    private KeystoreFactory() {
    }

    /**
     * Takes some seconds on the first start (!)
     */
    static synchronized void prepare(File appHomeDir) {
        final Path keystore = appHomeDir.toPath().resolve(KEYSTORE);
        if (Files.exists(keystore)) {
            return;
        }
        Log.info("Creating new keystore [" + keystore + "]");
        // an interrupted run must not leave an incomplete keystore behind
        final Path tmpKeystore = keystore.resolveSibling(KEYSTORE + ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(tmpKeystore)) {
                create().store(out, PASSWORD);
            }
            Files.move(tmpKeystore, keystore, ATOMIC_MOVE);
        } catch (IOException | GeneralSecurityException ex) {
            Log.error("Failed to create keystore [" + keystore + "]", ex);
        }
    }

    private static KeyStore create() throws IOException, GeneralSecurityException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(KEY_SIZE);
        final KeyPair keyPair = generator.generateKeyPair();
        final KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry("genkey", keyPair.getPrivate(), PASSWORD, new Certificate[]{selfSign(keyPair)});
        return keyStore;
    }

    /**
     * Android has no public API to create a certificate for a key outside of its own keystore: a minimal
     * X.509 v3 certificate (RFC 5280) without extensions. The peers only compare its fingerprint.
     */
    private static X509Certificate selfSign(KeyPair keyPair) throws GeneralSecurityException {
        final BigInteger serial = new BigInteger(127, new SecureRandom()).add(BigInteger.ONE);
        final byte[] name = der(SEQUENCE, der(SET, der(SEQUENCE, COMMON_NAME, der(UTF8_STRING, "Dayon!".getBytes(UTF_8)))));
        final ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        final byte[] tbsCertificate = der(SEQUENCE,
                der(EXPLICIT_0, der(INTEGER, new byte[]{2})),
                der(INTEGER, serial.toByteArray()),
                SHA256_WITH_RSA,
                name,
                // tolerates a peer whose clock is behind
                der(SEQUENCE, utcTime(now.minusDays(1)), utcTime(now.plusDays(VALIDITY_DAYS))),
                name,
                keyPair.getPublic().getEncoded());

        final Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(keyPair.getPrivate());
        signature.update(tbsCertificate);
        final byte[] certificate = der(SEQUENCE, tbsCertificate, SHA256_WITH_RSA,
                der(BIT_STRING, new byte[]{0}, signature.sign()));
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(certificate));
    }

    // two-digit years, unambiguous until 2049
    private static byte[] utcTime(ZonedDateTime time) {
        // the default locale might use other than ASCII digits
        return der(UTC_TIME, DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'", Locale.ROOT).format(time).getBytes(US_ASCII));
    }

    private static byte[] der(int tag, byte[]... contents) {
        int length = 0;
        for (byte[] content : contents) {
            length += content.length;
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream(length + 4);
        out.write(tag);
        if (length > 0xFF) {
            out.write(0x82);
            out.write(length >> 8);
        } else if (length > 0x7F) {
            out.write(0x81);
        }
        out.write(length);
        for (byte[] content : contents) {
            out.write(content, 0, content.length);
        }
        return out.toByteArray();
    }
}
