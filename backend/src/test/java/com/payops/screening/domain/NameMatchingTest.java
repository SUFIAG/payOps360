package com.payops.screening.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class NameMatchingTest {

    @Test
    void normalizeStripsDiacriticsPunctuationHonorificsAndSuffixes() {
        assertThat(NameNormalizer.normalize("Dr. José  Pérez-López")).isEqualTo("JOSE PEREZ LOPEZ");
        assertThat(NameNormalizer.normalize("Acme Trading Co., LTD.")).isEqualTo("ACME TRADING");
        assertThat(NameNormalizer.normalize("O'Brien, Mr Seán")).isEqualTo("OBRIEN SEAN");
        assertThat(NameNormalizer.normalize("  ")).isEmpty();
        assertThat(NameNormalizer.normalize(null)).isEmpty();
    }

    @Test
    void aNameMadeOnlyOfNoiseWordsIsKept() {
        assertThat(NameNormalizer.normalize("CO LTD")).isEqualTo("CO LTD");
    }

    @Test
    void arabicLetterVariantsAreUnified() {
        // alef with hamza / madda -> alef, ta marbuta -> ha, alef maksura -> ya, tatweel removed
        assertThat(NameNormalizer.normalize("أسامة")).isEqualTo(NameNormalizer.normalize("اسامه"));
        assertThat(NameNormalizer.normalize("مصطفى")).isEqualTo(NameNormalizer.normalize("مصطفي"));
        assertThat(NameNormalizer.normalize("آمنة")).isEqualTo(NameNormalizer.normalize("امنه"));
        assertThat(NameNormalizer.normalize("محـــمد")).isEqualTo("محمد");
    }

    @Test
    void arabicArticleIsKeptAndAlsoTriedWithout() {
        List<List<String>> variants = NameNormalizer.variants("Al-Rashid Trading");
        assertThat(variants).containsExactly(List.of("AL", "RASHID", "TRADING"), List.of("RASHID", "TRADING"));
        assertThat(NameNormalizer.variants("Ali Hassan")).hasSize(1);
    }

    @Test
    void jaroWinklerMatchesKnownValues() {
        assertThat(NameSimilarity.jaroWinkler("MARTHA", "MARHTA")).isCloseTo(0.9611, within(0.0001));
        assertThat(NameSimilarity.jaroWinkler("DWAYNE", "DUANE")).isCloseTo(0.84, within(0.0001));
        assertThat(NameSimilarity.jaroWinkler("ABC", "ABC")).isEqualTo(1.0);
        assertThat(NameSimilarity.jaroWinkler("ABC", "XYZ")).isZero();
    }

    @Test
    void wordOrderAndSmallSpellingDifferencesScoreHigh() {
        assertThat(score("Saddam Hussein", "HUSSEIN, Saddam")).isEqualTo(1.0);
        assertThat(score("Usama bin Ladin", "Usama bin Laden")).isGreaterThan(0.9);
        assertThat(score("Mohammed Hassan", "Muhammad Hasan")).isGreaterThan(0.85);
    }

    @Test
    void tokenSubsetOfTwoOrMoreTokensIsAFullMatch() {
        assertThat(score("Saddam Hussein", "Saddam Hussein al-Tikriti")).isEqualTo(1.0);
        assertThat(NameSimilarity.isTokenSubset(List.of("ALI"), List.of("ALI", "HASSAN"))).isFalse();
    }

    @Test
    void aSingleSharedFirstNameIsNotAMatch() {
        assertThat(score("Ali Smith", "Ali Hassan Mahmoud")).isLessThan(0.9);
        assertThat(score("John Smith", "Jane Doe")).isLessThan(0.6);
    }

    private static double score(String a, String b) {
        return NameNormalizer.variants(a).stream().flatMap(va -> NameNormalizer.variants(b).stream()
                .map(vb -> NameSimilarity.score(va, vb))).max(Double::compare).orElse(0.0);
    }
}
