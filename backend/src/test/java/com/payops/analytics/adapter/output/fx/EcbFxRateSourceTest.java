package com.payops.analytics.adapter.output.fx;

import com.payops.analytics.domain.FxFeed;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Parses a captured document: no network. */
class EcbFxRateSourceTest {

    private static final String DAILY = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gesmes:Envelope xmlns:gesmes="http://www.gesmes.org/xml/2002-08-01" xmlns="http://www.ecb.int/vocabulary/2002-08-01/eurofxref">
              <gesmes:subject>Reference rates</gesmes:subject>
              <gesmes:Sender><gesmes:name>European Central Bank</gesmes:name></gesmes:Sender>
              <Cube>
                <Cube time="2026-12-04">
                  <Cube currency="USD" rate="1.0500"/>
                  <Cube currency="JPY" rate="157.50"/>
                  <Cube currency="GBP" rate="0.8400"/>
                  <Cube currency="INR" rate="89.25"/>
                </Cube>
              </Cube>
            </gesmes:Envelope>
            """;

    @Test
    void parsesTheDailyDocumentIntoPerUsdRates() {
        FxFeed feed = EcbFxRateSource.parse(new ByteArrayInputStream(DAILY.getBytes(StandardCharsets.UTF_8)));

        assertThat(feed.asOf()).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(feed.source()).isEqualTo("ECB");
        assertThat(feed.perUsd())
                .containsEntry("EUR", new BigDecimal("0.952381"))
                .containsEntry("JPY", new BigDecimal("150.000000"))
                .containsEntry("INR", new BigDecimal("85.000000"))
                .containsEntry("USD", new BigDecimal("1.000000"));
    }

    @Test
    void rejectsDocumentsWithoutRates() {
        String empty = "<Envelope><Cube><Cube time=\"2026-12-04\"/></Cube></Envelope>";
        assertThatThrownBy(() -> EcbFxRateSource.parse(new ByteArrayInputStream(empty.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refusesDoctypeDeclarations() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
                + "<Envelope><Cube><Cube time=\"2026-12-04\"><Cube currency=\"USD\" rate=\"1.05\"/>"
                + "<Cube currency=\"&e;\" rate=\"1\"/></Cube></Cube></Envelope>";
        assertThatThrownBy(() -> EcbFxRateSource.parse(new ByteArrayInputStream(xxe.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalStateException.class);
    }
}
