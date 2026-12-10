package com.payops.screening.adapter.output.lists;

import com.payops.screening.domain.EntryType;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.SanctionsEntry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PepListParserTest {

    private static final String CSV = """
            id,schema,name,aliases,birth_date,countries,addresses,identifiers,sanctions,phones,emails,dataset,first_seen,last_seen,last_change
            Q1,Person,Jane Example Minister,"J. Example;Jane Ex",1960-01-01,sa;ae,,,,,,PEPs,2024-01-01,2026-01-01,2026-01-01
            Q2,Company,State Holding Co,,,"fr",,,,,,PEPs,2024-01-01,2026-01-01,2026-01-01
            ,Person,No Id,,,sa,,,,,,PEPs,,,
            """;

    @Test
    void parsesOpenSanctionsSimpleLayout() {
        List<SanctionsEntry> entries = PepListParser.parse(CSV, Set.of());
        assertThat(entries).hasSize(2);
        SanctionsEntry jane = entries.get(0);
        assertThat(jane.listSource()).isEqualTo(ListSource.PEP);
        assertThat(jane.entryType()).isEqualTo(EntryType.INDIVIDUAL);
        assertThat(jane.aliases()).containsExactly("J. Example", "Jane Ex");
        assertThat(jane.countries()).containsExactly("sa", "ae");
        assertThat(entries.get(1).entryType()).isEqualTo(EntryType.ENTITY);
    }

    @Test
    void countryFilterAndHeaderCheck() {
        assertThat(PepListParser.parse(CSV, Set.of("SA"))).extracting(SanctionsEntry::listRef).containsExactly("Q1");
        assertThatThrownBy(() -> PepListParser.parse("foo,bar\n1,2\n", Set.of()))
                .hasMessageContaining("id and name");
    }
}
