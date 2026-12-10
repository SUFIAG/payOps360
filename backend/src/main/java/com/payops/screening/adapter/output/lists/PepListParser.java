package com.payops.screening.adapter.output.lists;

import com.payops.screening.domain.EntryType;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.SanctionsEntry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Parses a politically exposed persons (PEP) list in the OpenSanctions "targets.simple.csv"
 * layout: a header row with at least {@code id}, {@code schema} and {@code name}; optional
 * {@code aliases} and {@code countries} hold values separated by ';'. Commercial PEP vendors
 * can export the same columns. Rows without an id or a name are skipped.
 */
final class PepListParser {

    private PepListParser() {
    }

    /** @param countries keep only entries linked to one of these ISO codes (lower or upper case); empty keeps all */
    static List<SanctionsEntry> parse(String csv, Set<String> countries) {
        List<List<String>> rows = CsvReader.parse(csv);
        if (rows.isEmpty()) {
            throw new IllegalStateException("PEP list is empty");
        }
        Map<String, Integer> col = new HashMap<>();
        List<String> header = rows.get(0);
        for (int i = 0; i < header.size(); i++) {
            col.put(header.get(i).trim().toLowerCase(Locale.ROOT), i);
        }
        if (!col.containsKey("id") || !col.containsKey("name")) {
            throw new IllegalStateException("PEP list header must contain id and name columns");
        }
        List<SanctionsEntry> entries = new ArrayList<>();
        for (List<String> row : rows.subList(1, rows.size())) {
            String id = cell(row, col.get("id"));
            String name = cell(row, col.get("name"));
            if (id.isEmpty() || name.isEmpty()) {
                continue;
            }
            List<String> rowCountries = split(cell(row, col.get("countries")));
            if (!countries.isEmpty() && rowCountries.stream()
                    .noneMatch(c -> countries.contains(c.toUpperCase(Locale.ROOT)))) {
                continue;
            }
            List<String> aliases = split(cell(row, col.get("aliases"))).stream()
                    .filter(a -> !a.equalsIgnoreCase(name)).limit(50).toList();
            entries.add(new SanctionsEntry(ListSource.PEP, truncate(id, 64), type(cell(row, col.get("schema"))), name,
                    aliases, rowCountries));
        }
        return entries;
    }

    private static EntryType type(String schema) {
        return switch (schema) {
            case "Person" -> EntryType.INDIVIDUAL;
            case "Company", "Organization", "LegalEntity", "PublicBody" -> EntryType.ENTITY;
            default -> EntryType.OTHER;
        };
    }

    private static String cell(List<String> row, Integer index) {
        return index == null || index >= row.size() || row.get(index) == null ? "" : row.get(index).trim();
    }

    private static List<String> split(String value) {
        return value.isEmpty() ? List.of()
                : Arrays.stream(value.split(";")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
