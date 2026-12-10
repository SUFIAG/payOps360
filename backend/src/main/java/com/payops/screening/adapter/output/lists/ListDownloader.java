package com.payops.screening.adapter.output.lists;

import com.payops.screening.adapter.config.ScreeningProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;

/** Plain HTTPS download of a published list file, following redirects. */
@Component
class ListDownloader {

    /** Upper bound for one list file; the real files are a few megabytes. */
    private static final int MAX_BYTES = 100 * 1024 * 1024;

    private final HttpClient http;
    private final Duration timeout;

    ListDownloader(ScreeningProperties properties) {
        this.timeout = properties.httpTimeout();
        this.http = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    byte[] download(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("User-Agent", "PayOps360-sanctions-refresh")
                .GET()
                .build();
        try {
            HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("GET " + url + " returned HTTP " + response.statusCode());
            }
            byte[] body = response.body();
            if (body.length == 0 || body.length > MAX_BYTES) {
                throw new IllegalStateException("GET " + url + " returned " + body.length + " bytes");
            }
            return body;
        } catch (IOException e) {
            throw new UncheckedIOException("GET " + url + " failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while downloading " + url, e);
        }
    }

    static String sha256(byte[]... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (byte[] part : parts) {
                digest.update(part);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
