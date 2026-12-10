package com.payops.screening.adapter.output.lists;

import com.payops.screening.domain.EntryType;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.SanctionsEntry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Parses the OFAC SDN list in its legacy CSV format: sdn.csv (ent_num, SDN_Name, SDN_Type,
 * Program, Title, Call_Sign, Vess_type, Tonnage, GRT, Vess_flag, Vess_owner, Remarks) plus
 * alt.csv (ent_num, alt_num, alt_type, alt_name, alt_remarks) for aliases. Neither file has a
 * header row; rows whose first field is not a number (such as a trailing end-of-file marker) are skipped.
 */
final class OfacSdnParser {

    private OfacSdnParser() {
    }

    static List<SanctionsEntry> parse(String sdnCsv, String altCsv) {
        Map<String, Set<String>> aliases = new HashMap<>();
        if (altCsv != null) {
            for (List<String> row : CsvReader.parse(altCsv)) {
                if (row.size() >= 4 && isNumber(row.get(0)) && !row.get(3).isBlank()) {
                    aliases.computeIfAbsent(row.get(0), k -> new LinkedHashSet<>()).add(row.get(3));
                }
            }
        }
        List<SanctionsEntry> entries = new ArrayList<>();
        for (List<String> row : CsvReader.parse(sdnCsv)) {
            if (row.size() < 3 || !isNumber(row.get(0)) || row.get(1).isBlank()) {
                continue;
            }
            String id = row.get(0);
            entries.add(new SanctionsEntry(ListSource.OFAC_SDN, id, type(row.get(2)), row.get(1),
                    new ArrayList<>(aliases.getOrDefault(id, Set.of())), List.of()));
        }
        return entries;
    }

    private static EntryType type(String sdnType) {
        return switch (sdnType.toLowerCase(Locale.ROOT)) {
            case "individual" -> EntryType.INDIVIDUAL;
            case "vessel" -> EntryType.VESSEL;
            case "" -> EntryType.ENTITY;
            default -> EntryType.OTHER;
        };
    }

    private static boolean isNumber(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
