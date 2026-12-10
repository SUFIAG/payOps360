package com.payops.screening.adapter.output.lists;

import com.payops.screening.domain.EntryType;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.SanctionsEntry;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SanctionsListParsersTest {

    @Test
    void csvReaderHandlesQuotesEscapedQuotesLineBreaksAndOfacEmptyMarker() {
        List<List<String>> rows = CsvReader.parse("1,\"a, b\",-0- ,\"say \"\"hi\"\"\"\r\n2,\"multi\nline\",x\n");
        assertThat(rows).containsExactly(List.of("1", "a, b", "", "say \"hi\""), List.of("2", "multi\nline", "x"));
    }

    @Test
    void parsesOfacSdnWithAliases() throws IOException {
        List<SanctionsEntry> entries = OfacSdnParser.parse(resource("sdn.csv"), resource("alt.csv"));
        Map<String, SanctionsEntry> byRef = entries.stream()
                .collect(Collectors.toMap(SanctionsEntry::listRef, Function.identity()));

        assertThat(entries).hasSize(5).allMatch(e -> e.listSource() == ListSource.OFAC_SDN);
        assertThat(byRef.get("2674").entryType()).isEqualTo(EntryType.INDIVIDUAL);
        assertThat(byRef.get("2674").primaryName()).isEqualTo("HUSSEIN, Saddam");
        assertThat(byRef.get("2674").aliases()).containsExactly("AL-TIKRITI, Saddam Hussein", "ABU ODAY");
        assertThat(byRef.get("36").entryType()).isEqualTo(EntryType.ENTITY);
        assertThat(byRef.get("9647").entryType()).isEqualTo(EntryType.VESSEL);
        assertThat(byRef.get("7157").aliases()).containsExactly("NATIONAL BANK OF CUBA");
    }

    @Test
    void parsesUnConsolidatedXml() throws IOException {
        List<SanctionsEntry> entries;
        try (InputStream in = stream("consolidated.xml")) {
            entries = UnConsolidatedParser.parse(in);
        }
        assertThat(entries).hasSize(3).allMatch(e -> e.listSource() == ListSource.UN_CONSOLIDATED);

        SanctionsEntry zawahiri = entries.get(0);
        assertThat(zawahiri.listRef()).isEqualTo("QDi.006");
        assertThat(zawahiri.primaryName()).isEqualTo("AYMAN MUHAMMED RABI AL-ZAWAHIRI");
        assertThat(zawahiri.aliases()).containsExactly("أيمن محمد ربيع الظواهري", "Ayman al-Zawahari", "Abu Muhammad");
        assertThat(zawahiri.countries()).containsExactly("Egypt", "Pakistan");

        assertThat(entries.get(1).primaryName()).isEqualTo("JOSÉ PÉREZ");
        assertThat(entries.get(1).aliases()).isEmpty();

        SanctionsEntry entity = entries.get(2);
        assertThat(entity.entryType()).isEqualTo(EntryType.ENTITY);
        assertThat(entity.primaryName()).isEqualTo("AL-HARAMAIN FOUNDATION (SOMALIA)");
        assertThat(entity.aliases()).containsExactly("Al Haramain Islamic Foundation");
        assertThat(entity.countries()).containsExactly("Somalia");
    }

    @Test
    void rejectsMalformedXmlAndExternalEntities() {
        assertThatThrownBy(() -> UnConsolidatedParser.parse(new java.io.ByteArrayInputStream(
                "<CONSOLIDATED_LIST><INDIVIDUALS>".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalStateException.class);
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
                + "<CONSOLIDATED_LIST><INDIVIDUALS><INDIVIDUAL><FIRST_NAME>&e;</FIRST_NAME></INDIVIDUAL>"
                + "</INDIVIDUALS></CONSOLIDATED_LIST>";
        assertThatThrownBy(() -> UnConsolidatedParser.parse(new java.io.ByteArrayInputStream(
                xxe.getBytes(StandardCharsets.UTF_8)))).isInstanceOf(IllegalStateException.class);
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = stream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static InputStream stream(String name) {
        return SanctionsListParsersTest.class.getResourceAsStream("/sanctions/" + name);
    }
}
