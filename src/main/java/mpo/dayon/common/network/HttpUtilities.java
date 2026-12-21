package mpo.dayon.common.network;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLConnection;
import java.time.Duration;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Plain HttpURLConnection, as java.net.http is not available on Android.
 */
public final class HttpUtilities {

    public static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36";

    private HttpUtilities() {
    }

    public static final class Response {
        private final int statusCode;
        private final String body;

        Response(int statusCode, String body) {
            this.statusCode = statusCode;
            this.body = body;
        }

        public int statusCode() {
            return statusCode;
        }

        public String body() {
            return body;
        }
    }

    public static Response get(String url, Duration timeout) throws IOException, InterruptedException {
        final HttpURLConnection connection = open(url, "GET", timeout);
        try {
            final int status = connection.getResponseCode();
            checkInterrupted();
            try (InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
                return new Response(status, in == null ? "" : new String(readAll(in), UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    /**
     * @return the Location header of the (not followed) redirect, null if there is none
     */
    public static String headLocation(String url, Duration timeout) throws IOException, InterruptedException {
        final HttpURLConnection connection = open(url, "HEAD", timeout);
        try {
            connection.getResponseCode();
            checkInterrupted();
            return connection.getHeaderField("Location");
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(String url, String method, Duration timeout) throws IOException, InterruptedException {
        checkInterrupted();
        final URLConnection urlConnection;
        try {
            urlConnection = URI.create(url).toURL().openConnection();
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid URL " + url, ex);
        }
        if (!(urlConnection instanceof HttpURLConnection)) {
            throw new IOException("Not an HTTP URL " + url);
        }
        final HttpURLConnection connection = (HttpURLConnection) urlConnection;
        final int timeoutMs = (int) timeout.toMillis();
        connection.setConnectTimeout(timeoutMs);
        connection.setReadTimeout(timeoutMs);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setRequestMethod(method);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        return connection;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
    }
}
