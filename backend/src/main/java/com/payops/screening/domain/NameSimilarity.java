package com.payops.screening.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Similarity measures for normalized names. Every method expects tokens that are already
 * normalized, sorted and free of duplicates (see {@link NameNormalizer#variants}).
 */
public final class NameSimilarity {

    private NameSimilarity() {
    }

    /**
     * Best of three views: Jaro-Winkler on the token-sorted names (spelling variants, word
     * order), the token-set ratio (extra or missing words), and an exact token-subset rule:
     * when every token of the shorter name (at least two tokens) occurs in the other, the score is 1.
     */
    public static double score(List<String> a, List<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        if (isTokenSubset(a, b)) {
            return 1;
        }
        return Math.max(jaroWinkler(String.join(" ", a), String.join(" ", b)), tokenSetRatio(a, b));
    }

    /** True when the shorter list has at least two tokens and all of them occur in the longer one. */
    public static boolean isTokenSubset(List<String> a, List<String> b) {
        List<String> small = a.size() <= b.size() ? a : b;
        List<String> large = small == a ? b : a;
        return small.size() >= 2 && commonCount(small, large) == small.size();
    }

    /**
     * Token-set ratio: compares the shared tokens plus each side's remainder. Partial overlap
     * only counts when at least two tokens are shared, so a single common first name does not
     * make two different people similar.
     */
    public static double tokenSetRatio(List<String> a, List<String> b) {
        List<String> common = new ArrayList<>();
        List<String> onlyA = new ArrayList<>();
        List<String> onlyB = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < a.size() || j < b.size()) {
            int cmp = i >= a.size() ? 1 : j >= b.size() ? -1 : a.get(i).compareTo(b.get(j));
            if (cmp == 0) {
                common.add(a.get(i++));
                j++;
            } else if (cmp < 0) {
                onlyA.add(a.get(i++));
            } else {
                onlyB.add(b.get(j++));
            }
        }
        String t0 = String.join(" ", common);
        String t1 = join(t0, onlyA);
        String t2 = join(t0, onlyB);
        double best = ratio(t1, t2);
        if (common.size() >= 2) {
            best = Math.max(best, Math.max(ratio(t0, t1), ratio(t0, t2)));
        }
        return best;
    }

    /** Number of tokens two sorted, duplicate-free lists share. */
    public static int commonCount(List<String> a, List<String> b) {
        int i = 0;
        int j = 0;
        int common = 0;
        while (i < a.size() && j < b.size()) {
            int cmp = a.get(i).compareTo(b.get(j));
            if (cmp == 0) {
                common++;
                i++;
                j++;
            } else if (cmp < 0) {
                i++;
            } else {
                j++;
            }
        }
        return common;
    }

    /** Indel similarity: 2 * longest common subsequence / total length (1 = identical). */
    public static double ratio(String a, String b) {
        int total = a.length() + b.length();
        if (total == 0) {
            return 1;
        }
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int x = 1; x <= a.length(); x++) {
            char ca = a.charAt(x - 1);
            for (int y = 1; y <= b.length(); y++) {
                current[y] = ca == b.charAt(y - 1) ? previous[y - 1] + 1 : Math.max(previous[y], current[y - 1]);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return 2.0 * previous[b.length()] / total;
    }

    /** Jaro-Winkler similarity with the usual prefix scale 0.1 over at most 4 characters. */
    public static double jaroWinkler(String a, String b) {
        if (a.equals(b)) {
            return 1;
        }
        int la = a.length();
        int lb = b.length();
        if (la == 0 || lb == 0) {
            return 0;
        }
        int window = Math.max(0, Math.max(la, lb) / 2 - 1);
        boolean[] matchedA = new boolean[la];
        boolean[] matchedB = new boolean[lb];
        int matches = 0;
        for (int i = 0; i < la; i++) {
            int from = Math.max(0, i - window);
            int to = Math.min(lb - 1, i + window);
            char c = a.charAt(i);
            for (int j = from; j <= to; j++) {
                if (!matchedB[j] && b.charAt(j) == c) {
                    matchedA[i] = true;
                    matchedB[j] = true;
                    matches++;
                    break;
                }
            }
        }
        if (matches == 0) {
            return 0;
        }
        int transpositions = 0;
        int k = 0;
        for (int i = 0; i < la; i++) {
            if (matchedA[i]) {
                while (!matchedB[k]) {
                    k++;
                }
                if (a.charAt(i) != b.charAt(k)) {
                    transpositions++;
                }
                k++;
            }
        }
        double m = matches;
        double jaro = (m / la + m / lb + (m - transpositions / 2.0) / m) / 3.0;
        int prefix = 0;
        int maxPrefix = Math.min(4, Math.min(la, lb));
        while (prefix < maxPrefix && a.charAt(prefix) == b.charAt(prefix)) {
            prefix++;
        }
        return jaro + prefix * 0.1 * (1 - jaro);
    }

    private static String join(String head, List<String> tail) {
        if (tail.isEmpty()) {
            return head;
        }
        String rest = String.join(" ", tail);
        return head.isEmpty() ? rest : head + " " + rest;
    }
}
