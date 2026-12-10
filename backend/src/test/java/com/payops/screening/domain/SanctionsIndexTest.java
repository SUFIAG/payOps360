package com.payops.screening.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class SanctionsIndexTest {

    private static final SanctionsEntry SADDAM = new SanctionsEntry(ListSource.OFAC_SDN, "2674", EntryType.INDIVIDUAL,
            "HUSSEIN, Saddam", List.of("AL-TIKRITI, Saddam Hussein", "ABU ODAY"), List.of());
    private static final SanctionsEntry ZAWAHIRI = new SanctionsEntry(ListSource.UN_CONSOLIDATED, "QDi.006",
            EntryType.INDIVIDUAL, "AYMAN MUHAMMED RABI AL-ZAWAHIRI", List.of("أيمن محمد ربيع الظواهري"),
            List.of("Egypt"));
    private static final SanctionsEntry BANK = new SanctionsEntry(ListSource.OFAC_SDN, "7157", EntryType.ENTITY,
            "BANCO NACIONAL DE CUBA", List.of("NATIONAL BANK OF CUBA"), List.of());

    private final SanctionsIndex index = SanctionsIndex.build(List.of(SADDAM, ZAWAHIRI, BANK));

    @Test
    void findsPrimaryNamesAliasesAndReorderedNames() {
        assertThat(index.search("Saddam Hussein", 0.9, 5)).first()
                .satisfies(c -> {
                    assertThat(c.entry()).isEqualTo(SADDAM);
                    assertThat(c.score()).isEqualTo(1.0);
                });
        assertThat(index.search("National Bank of Cuba Ltd", 0.9, 5)).extracting(NameCandidate::entry)
                .containsExactly(BANK);
        assertThat(index.search("Ayman Zawahiri", 0.9, 5)).extracting(NameCandidate::entry)
                .containsExactly(ZAWAHIRI);
    }

    @Test
    void arabicScriptNamesAreScreenedAsWritten() {
        // Different alef/hamza spelling of the same Arabic name
        assertThat(index.search("ايمن محمد ربيع الظواهري", 0.9, 5)).extracting(NameCandidate::entry)
                .containsExactly(ZAWAHIRI);
    }

    @Test
    void unrelatedNamesDoNotMatchAndOneCandidatePerEntry() {
        assertThat(index.search("Fatima Al Saud", 0.9, 5)).isEmpty();
        assertThat(index.search("", 0.9, 5)).isEmpty();
        assertThat(index.search("Saddam Hussein al-Tikriti", 0.5, 5)).extracting(NameCandidate::entry)
                .doesNotHaveDuplicates();
        assertThat(SanctionsIndex.empty().search("Saddam Hussein", 0.9, 5)).isEmpty();
    }

    @Test
    void searchOverTwentyThousandEntriesIsFast() {
        Random random = new Random(42);
        List<SanctionsEntry> entries = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) {
            entries.add(new SanctionsEntry(ListSource.OFAC_SDN, String.valueOf(i), EntryType.INDIVIDUAL,
                    name(random, 2 + random.nextInt(3)), List.of(name(random, 2)), List.of()));
        }
        SanctionsIndex big = SanctionsIndex.build(entries);
        List<String> queries = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            queries.add(name(random, 2 + random.nextInt(2)));
        }
        queries.forEach(q -> big.search(q, 0.9, 5)); // warm-up
        long start = System.nanoTime();
        for (String q : queries) {
            big.search(q, 0.9, 5);
        }
        double perNameMs = (System.nanoTime() - start) / 1_000_000.0 / queries.size();
        System.out.printf("Sanctions index: %d names, %.2f ms per screened name%n", big.nameCount(), perNameMs);
        assertThat(perNameMs).isLessThan(50.0);
    }

    private static final String[] SYLLABLES = {"AL", "BA", "KAR", "MO", "HAM", "MED", "SA", "LIM", "ZA", "RA",
            "NI", "FA", "TI", "MA", "HU", "SEIN", "OR", "TEG", "VAN", "DER", "LO", "PEZ", "KO", "VIC", "IV", "AN",
            "ER", "SON", "GU", "YEN", "WEI", "CHEN", "PA", "TEL"};

    private static String name(Random random, int tokens) {
        StringBuilder name = new StringBuilder();
        for (int t = 0; t < tokens; t++) {
            if (t > 0) {
                name.append(' ');
            }
            int syllables = 2 + random.nextInt(2);
            for (int s = 0; s < syllables; s++) {
                name.append(SYLLABLES[random.nextInt(SYLLABLES.length)]);
            }
        }
        return name.toString();
    }
}
