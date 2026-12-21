package mpo.dayon.common.security;

import mpo.dayon.common.log.Log;

import java.io.*;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.*;

import static java.lang.System.getProperty;

public class CustomTrustManager implements X509TrustManager {
	private static final X509Certificate[] ACCEPTED = {};

	@Override
	public X509Certificate[] getAcceptedIssuers() {
		return ACCEPTED;
	}

	@Override
	@SuppressWarnings("squid:S4830")
	public void checkServerTrusted(X509Certificate[] chain, String authType) {
		// we want to trust our individually generated, self-signed certificates
	}

	@Override
	@SuppressWarnings("squid:S4830")
	public void checkClientTrusted(X509Certificate[] chain, String authType) {
		// we want to trust our individually generated, self-signed certificates
	}

	@SuppressWarnings("squid:S6437") // pro forma password, without security relevance
	public static SSLContext initSslContext(boolean compatibilityMode) throws NoSuchAlgorithmException, IOException, KeyManagementException {
		final char[] keyStorePass = "spasspass".toCharArray();
		// SunX509 on the desktop, PKIX on Android
		KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
		Path keystorePath = Paths.get(new File(getProperty("dayon.home"), "keystore.jks").getAbsolutePath());
		try {
			// the desktop default, loads JKS too; Android defaults to BKS
			KeyStore keyStore = KeyStore.getInstance("PKCS12");
			try (InputStream inputStream = compatibilityMode || !keystorePath.toFile().exists()
					? CustomTrustManager.class.getResourceAsStream("/trust/X509")
					: Files.newInputStream(keystorePath)) {
				keyStore.load(inputStream, keyStorePass);
			}
			kmf.init(keyStore, keyStorePass);
		} catch (KeyStoreException | CertificateException | UnrecoverableKeyException e) {
			Log.error("Fatal, can not init encryption", e);
			throw new UnsupportedOperationException(e);
		}
		SSLContext sslContext = SSLContext.getInstance("TLSv1.3");
		sslContext.init(kmf.getKeyManagers(), new TrustManager[]{new CustomTrustManager()}, new SecureRandom());
		return sslContext;
	}

	public static String calculateFingerprints(SSLSession session, String side) throws NoSuchAlgorithmException,
			CertificateEncodingException, SSLPeerUnverifiedException {
		if (session != null && session.getSessionContext() != null) {
			return side.equals("NetworkAssistedEngine") ? calculateFingerprint(session.getPeerCertificates()[0]) + ":" + calculateFingerprint(session.getLocalCertificates()[0]) :
					calculateFingerprint(session.getLocalCertificates()[0]) + ":" +  calculateFingerprint(session.getPeerCertificates()[0]);
		}
		return null;
	}

	/**
	 * Full SHA-256 fingerprint of the peer certificate of the given TLS session.
	 * Used to bind the file transfer connection to the same peer as the main session.
	 */
	@SuppressWarnings("squid:S1168") // returning null is fine here, everything else would complicate things
	public static byte[] calculatePeerCertificateFingerprint(SSLSession session) {
		if (session == null) {
			return null;
		}
		try {
			Certificate[] peerCertificates = session.getPeerCertificates();
			if (peerCertificates == null || peerCertificates.length == 0) {
				return null;
			}
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			return md.digest(peerCertificates[0].getEncoded());
		} catch (SSLPeerUnverifiedException | NoSuchAlgorithmException | CertificateEncodingException ex) {
			Log.warn("Could not determine the peer certificate fingerprint");
			return null;
		}
	}

	private static String calculateFingerprint(final Certificate cert) throws NoSuchAlgorithmException,
			CertificateEncodingException {
		MessageDigest md = MessageDigest.getInstance("SHA-256");
		md.update(cert.getEncoded());
		return new BigInteger(1, md.digest()).toString(16).substring(7, 13).toUpperCase();
	}
}
