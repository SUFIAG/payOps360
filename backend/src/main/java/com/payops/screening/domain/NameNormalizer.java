package com.payops.screening.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Brings person and company names into a comparable form: diacritics stripped, upper case,
 * punctuation removed, honorifics and company suffixes dropped. Arabic-script names keep their
 * script; only letter variants that are spelled interchangeably are unified (alef forms, ta
 * marbuta, alef maksura, hamza carriers, tatweel). Transliteration between scripts is out of scope.
 */
public final class NameNormalizer {

    /** Honorifics and legal-form suffixes that carry no identifying information. */
    private static final Set<String> NOISE = Set.of(
            "MR", "MRS", "MS", "MISS", "DR", "PROF", "SIR",
            "LTD", "LIMITED", "LLC", "LLP", "INC", "INCORPORATED", "CO", "COMPANY", "CORP", "CORPORATION",
            "SA", "PLC", "GMBH", "AG", "JSC", "PJSC", "OJSC", "FZE", "FZCO");
    /** Arabic article written as a separate token after punctuation removal (AL-QAIDA, EL-SAYED). */
    private static final Set<String> ARTICLES = Set.of("AL", "EL");

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern APOSTROPHES = Pattern.compile("['‘’ʼ`´]");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    private NameNormalizer() {
    }

    /** Normalized name with tokens in their original order, e.g. "Dr. José Pérez-López" -> "JOSE PEREZ LOPEZ". */
    public static String normalize(String raw) {
        return String.join(" ", tokens(raw));
    }

    /** Normalized tokens in their original order; empty for a null or blank name. */
    public static List<String> tokens(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKD);
        s = MARKS.matcher(s).replaceAll("");
        s = unifyArabic(s);
        s = APOSTROPHES.matcher(s).replaceAll("");
        s = NON_WORD.matcher(s.toUpperCase(Locale.ROOT)).replaceAll(" ").trim();
        if (s.isEmpty()) {
            return List.of();
        }
        List<String> all = Arrays.asList(s.split(" "));
        List<String> kept = all.stream().filter(t -> !NOISE.contains(t)).toList();
        return kept.isEmpty() ? all : kept;
    }

    /**
     * Token sets to compare, each sorted and without duplicates: the normalized name and, when it
     * contains a separate Arabic article (AL, EL), the same name without it.
     */
    public static List<List<String>> variants(String raw) {
        List<String> tokens = tokens(raw);
        if (tokens.isEmpty()) {
            return List.of();
        }
        List<List<String>> variants = new ArrayList<>(2);
        variants.add(sortedUnique(tokens));
        List<String> withoutArticle = tokens.stream().filter(t -> !ARTICLES.contains(t)).toList();
        if (!withoutArticle.isEmpty() && withoutArticle.size() < tokens.size()) {
            variants.add(sortedUnique(withoutArticle));
        }
        return variants;
    }

    private static List<String> sortedUnique(List<String> tokens) {
        return List.copyOf(new TreeSet<>(tokens));
    }

    /** Maps Arabic letters written interchangeably to one form. Runs after NFKD removed the hamza and madda marks. */
    private static String unifyArabic(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case 'ـ' -> { }                      // tatweel (kashida)
                case 'ٱ' -> out.append('ا');    // alef wasla -> alef
                case 'ة' -> out.append('ه');    // ta marbuta -> ha
                case 'ى', 'ی' -> out.append('ي'); // alef maksura, Farsi yeh -> yeh
                case 'ک' -> out.append('ك');    // keheh -> kaf
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
