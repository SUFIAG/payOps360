package com.payops.screening.domain;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable in-memory search structure over all sanctions entries. Every name (primary and
 * aliases, with and without a separate Arabic article) is normalized once at build time and
 * filed under the first letter of each of its tokens. A query only scores names that share at
 * least one token initial with it. Before the comparatively expensive similarity measures run,
 * a character-histogram bound rules out names that cannot reach the minimum score (exact: it
 * never drops a name {@link NameSimilarity#score} would accept). Safe for concurrent searches.
 */
public final class SanctionsIndex {

    private static final int BINS = 32;

    private record IndexedName(int entry, String display, List<String> tokens, String joined, byte[] bag) {
    }

    private final List<SanctionsEntry> entries;
    private final IndexedName[] names;
    private final Map<Integer, int[]> buckets;

    private SanctionsIndex(List<SanctionsEntry> entries, IndexedName[] names, Map<Integer, int[]> buckets) {
        this.entries = entries;
        this.names = names;
        this.buckets = buckets;
    }

    public static SanctionsIndex empty() {
        return new SanctionsIndex(List.of(), new IndexedName[0], Map.of());
    }

    public static SanctionsIndex build(Collection<SanctionsEntry> source) {
        List<SanctionsEntry> entries = List.copyOf(source);
        List<IndexedName> names = new ArrayList<>(entries.size() * 3);
        for (int e = 0; e < entries.size(); e++) {
            for (String name : entries.get(e).allNames()) {
                for (List<String> variant : NameNormalizer.variants(name)) {
                    String joined = String.join(" ", variant);
                    names.add(new IndexedName(e, name, variant, joined, bag(joined)));
                }
            }
        }
        Map<Integer, List<Integer>> grouped = new HashMap<>();
        for (int id = 0; id < names.size(); id++) {
            int finalId = id;
            names.get(id).tokens().stream().map(t -> t.codePointAt(0)).distinct()
                    .forEach(initial -> grouped.computeIfAbsent(initial, k -> new ArrayList<>()).add(finalId));
        }
        Map<Integer, int[]> buckets = new HashMap<>(grouped.size() * 2);
        grouped.forEach((initial, ids) -> buckets.put(initial, ids.stream().mapToInt(Integer::intValue).toArray()));
        return new SanctionsIndex(entries, names.toArray(IndexedName[]::new), buckets);
    }

    public int entryCount() {
        return entries.size();
    }

    public int nameCount() {
        return names.length;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /**
     * Entries resembling {@code name} with a score of at least {@code minScore}, best first,
     * one candidate per entry (its best-matching name).
     */
    public List<NameCandidate> search(String name, double minScore, int limit) {
        List<List<String>> variants = NameNormalizer.variants(name);
        if (variants.isEmpty() || names.length == 0 || limit <= 0) {
            return List.of();
        }
        Map<Integer, NameCandidate> best = new HashMap<>();
        BitSet seen = new BitSet(names.length);
        for (List<String> query : variants) {
            seen.clear();
            String joined = String.join(" ", query);
            byte[] bag = bag(joined);
            for (String token : query) {
                int[] bucket = buckets.get(token.codePointAt(0));
                if (bucket == null) {
                    continue;
                }
                for (int id : bucket) {
                    if (seen.get(id)) {
                        continue;
                    }
                    seen.set(id);
                    IndexedName candidate = names[id];
                    double score = score(query, joined, bag, candidate, minScore);
                    if (score >= minScore) {
                        NameCandidate current = best.get(candidate.entry());
                        if (current == null || score > current.score()) {
                            best.put(candidate.entry(),
                                    new NameCandidate(entries.get(candidate.entry()), candidate.display(), score));
                        }
                    }
                }
            }
        }
        return best.values().stream()
                .sorted(Comparator.comparingDouble(NameCandidate::score).reversed()
                        .thenComparing(NameCandidate::matchedName))
                .limit(limit)
                .toList();
    }

    /**
     * {@link NameSimilarity#score}, or 0 when the candidate provably cannot reach {@code minScore}.
     * With fewer than two shared tokens the score is the larger of Jaro-Winkler on the joined
     * names and the indel ratio of the same characters; both are bounded by the number of
     * characters the two names have in common, which the histograms over-estimate cheaply.
     */
    private static double score(List<String> query, String joined, byte[] bag, IndexedName candidate,
                                double minScore) {
        int common = NameSimilarity.commonCount(query, candidate.tokens());
        if (common >= 2 && common == Math.min(query.size(), candidate.tokens().size())) {
            return 1;
        }
        if (common < 2 && upperBound(joined.length(), candidate.joined().length(), overlap(bag, candidate.bag()))
                < minScore) {
            return 0;
        }
        return Math.max(NameSimilarity.jaroWinkler(joined, candidate.joined()),
                NameSimilarity.tokenSetRatio(query, candidate.tokens()));
    }

    /** Best possible Jaro-Winkler or indel ratio for strings of these lengths sharing at most {@code shared} characters. */
    private static double upperBound(int la, int lb, int shared) {
        int m = Math.min(shared, Math.min(la, lb));
        double ratio = 2.0 * m / (la + lb);
        double jaro = ((double) m / la + (double) m / lb + 1) / 3;
        return Math.max(ratio, jaro + 0.4 * (1 - jaro));
    }

    /** Character histogram folded into 32 bins; folding can only over-estimate the overlap. */
    private static byte[] bag(String s) {
        byte[] bag = new byte[BINS];
        for (int i = 0; i < s.length(); i++) {
            int bin = s.charAt(i) & (BINS - 1);
            if (bag[bin] < Byte.MAX_VALUE) {
                bag[bin]++;
            }
        }
        return bag;
    }

    private static int overlap(byte[] a, byte[] b) {
        int shared = 0;
        for (int i = 0; i < BINS; i++) {
            shared += Math.min(a[i], b[i]);
        }
        return shared;
    }
}
