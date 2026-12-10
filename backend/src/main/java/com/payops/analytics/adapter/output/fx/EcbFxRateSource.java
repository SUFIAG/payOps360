package com.payops.analytics.adapter.output.fx;

import com.payops.analytics.application.port.output.FxRateSource;
import com.payops.analytics.domain.FxFeed;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * European Central Bank daily euro foreign exchange reference rates (about 30 currencies,
 * published around 16:00 CET on TARGET working days). The document quotes units per 1 EUR;
 * {@link FxFeed#fromEurBase} converts to units per 1 USD.
 */
public class EcbFxRateSource implements FxRateSource {

    public static final String SOURCE = "ECB";
    private static final int MAX_BYTES = 256 * 1024;

    private final URI url;
    private final Duration timeout;
    private final HttpClient http;

    public EcbFxRateSource(URI url, Duration timeout) {
        this.url = url;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    @Override
    public FxFeed fetchLatest() {
        HttpRequest request = HttpRequest.newBuilder(url).timeout(timeout).header("Accept", "application/xml").GET().build();
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) {
                    throw new IllegalStateException("ECB feed answered HTTP " + response.statusCode());
                }
                return parse(new BoundedInputStream(body, MAX_BYTES));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("ECB feed could not be read", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading the ECB feed", e);
        }
    }

    /** Parses an {@code eurofxref-daily.xml} document. External entities and DTDs are disabled. */
    public static FxFeed parse(InputStream xml) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try {
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        } catch (IllegalArgumentException ignored) {
            // Property not supported by this StAX implementation; DTD support is already off.
        }
        LocalDate date = null;
        Map<String, BigDecimal> perEur = new HashMap<>();
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(xml);
            try {
                while (reader.hasNext()) {
                    if (reader.next() != XMLStreamConstants.START_ELEMENT || !"Cube".equals(reader.getLocalName())) {
                        continue;
                    }
                    String time = reader.getAttributeValue(null, "time");
                    if (time != null) {
                        if (date != null) {
                            break; // Historical documents list several days, newest first: keep the first.
                        }
                        date = LocalDate.parse(time);
                    }
                    String currency = reader.getAttributeValue(null, "currency");
                    String rate = reader.getAttributeValue(null, "rate");
                    if (currency != null && rate != null) {
                        perEur.put(currency.trim(), new BigDecimal(rate.trim()));
                    }
                }
            } finally {
                reader.close();
            }
        } catch (XMLStreamException | RuntimeException e) {
            throw new IllegalStateException("ECB feed is not a valid reference rate document", e);
        }
        if (date == null || perEur.isEmpty()) {
            throw new IllegalStateException("ECB feed has no reference rates");
        }
        return FxFeed.fromEurBase(date, perEur, SOURCE);
    }

    /** Fails once more than {@code limit} bytes were read, so a hostile response cannot exhaust memory. */
    private static final class BoundedInputStream extends java.io.FilterInputStream {
        private final long limit;
        private long count;

        BoundedInputStream(InputStream in, long limit) {
            super(in);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, length);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        private void count(int n) throws IOException {
            count += n;
            if (count > limit) {
                throw new IOException("ECB feed exceeds " + limit + " bytes");
            }
        }
    }
}
