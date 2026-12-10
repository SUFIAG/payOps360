package com.payops.payout.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads a payout CSV into raw {@link PayoutLine}s. The first non-blank line is the header;
 * column names are case-insensitive and may come in any order:
 * {@code name, iban, amount} (required), {@code currency, country, reference, email,
 * beneficiary_id} (optional). Comma or semicolon separated, RFC 4180 quoting, UTF-8 BOM
 * tolerated. Row numbers are file line numbers, so the header is row 1.
 */
public final class PayoutCsvParser {

    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("name", "name"), Map.entry("beneficiary", "name"), Map.entry("beneficiary_name", "name"),
            Map.entry("beneficiary name", "name"), Map.entry("iban", "iban"), Map.entry("amount", "amount"),
            Map.entry("currency", "currency"), Map.entry("country", "country"), Map.entry("reference", "reference"),
            Map.entry("remittance", "reference"), Map.entry("description", "reference"), Map.entry("email", "email"),
            Map.entry("beneficiary_id", "beneficiary_id"), Map.entry("beneficiaryid", "beneficiary_id"));

    private PayoutCsvParser() {
    }

    public record Parsed(List<PayoutLine> lines, List<RowError> errors) {
    }

    public static Parsed parse(String content, int maxRows) {
        List<RowError> errors = new ArrayList<>();
        List<PayoutLine> lines = new ArrayList<>();
        if (content == null || content.isBlank()) {
            errors.add(new RowError(0, null, "CSV_EMPTY", "The file is empty"));
            return new Parsed(lines, errors);
        }
        String text = content.startsWith("﻿") ? content.substring(1) : content;
        List<String> physical = List.of(text.split("\\r?\\n|\\r", -1));

        int headerIndex = -1;
        for (int i = 0; i < physical.size(); i++) {
            if (!physical.get(i).isBlank()) {
                headerIndex = i;
                break;
            }
        }
        if (headerIndex < 0) {
            errors.add(new RowError(0, null, "CSV_EMPTY", "The file is empty"));
            return new Parsed(lines, errors);
        }
        String headerLine = physical.get(headerIndex);
        char delimiter = headerLine.indexOf(';') >= 0 && headerLine.indexOf(',') < 0 ? ';' : ',';
        List<String> header = split(headerLine, delimiter);
        if (header == null) {
            errors.add(new RowError(headerIndex + 1, null, "CSV_MALFORMED", "The header row has an unclosed quote"));
            return new Parsed(lines, errors);
        }
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String canonical = ALIASES.get(header.get(i).trim().toLowerCase(Locale.ROOT));
            if (canonical != null) {
                columns.putIfAbsent(canonical, i);
            }
        }
        boolean byId = columns.containsKey("beneficiary_id");
        for (String required : byId ? List.of("amount") : List.of("name", "iban", "amount")) {
            if (!columns.containsKey(required)) {
                errors.add(new RowError(headerIndex + 1, required, "CSV_COLUMN_MISSING",
                        "The header has no '" + required + "' column"));
            }
        }
        if (!errors.isEmpty()) {
            return new Parsed(lines, errors);
        }

        // Join physical lines while a quoted field is still open (quoted line breaks).
        StringBuilder pending = null;
        int pendingStart = 0;
        for (int i = headerIndex + 1; i < physical.size(); i++) {
            String line = physical.get(i);
            if (pending == null) {
                if (line.isBlank()) {
                    continue;
                }
                pending = new StringBuilder(line);
                pendingStart = i + 1;
            } else {
                pending.append('\n').append(line);
            }
            List<String> fields = split(pending.toString(), delimiter);
            if (fields == null && i < physical.size() - 1) {
                continue;
            }
            int row = pendingStart;
            pending = null;
            if (fields == null) {
                errors.add(new RowError(row, null, "CSV_MALFORMED", "The row has an unclosed quote"));
                continue;
            }
            if (lines.size() >= maxRows) {
                errors.add(new RowError(0, null, "CSV_TOO_MANY_ROWS",
                        "The file has more than " + maxRows + " payout rows; split it into several batches"));
                return new Parsed(lines, errors);
            }
            Long beneficiaryId = null;
            String idText = byId ? field(fields, columns, "beneficiary_id") : null;
            if (idText != null && !idText.isBlank()) {
                try {
                    beneficiaryId = Long.parseLong(idText.trim());
                } catch (NumberFormatException e) {
                    errors.add(new RowError(row, "beneficiary_id", "BENEFICIARY_ID_INVALID",
                            "The beneficiary id is not a number"));
                }
            } else if (byId && (field(fields, columns, "iban") == null || field(fields, columns, "iban").isBlank())) {
                errors.add(new RowError(row, "beneficiary_id", "BENEFICIARY_REQUIRED",
                        "Give a beneficiary id or the beneficiary's name and IBAN"));
            }
            lines.add(new PayoutLine(row, beneficiaryId, field(fields, columns, "name"), field(fields, columns, "iban"),
                    field(fields, columns, "country"), field(fields, columns, "currency"),
                    field(fields, columns, "amount"), field(fields, columns, "email"),
                    field(fields, columns, "reference")));
        }
        if (lines.isEmpty() && errors.isEmpty()) {
            errors.add(new RowError(0, null, "CSV_EMPTY", "The file has a header but no payout rows"));
        }
        return new Parsed(lines, errors);
    }

    private static String field(List<String> fields, Map<String, Integer> columns, String name) {
        Integer index = columns.get(name);
        return index == null || index >= fields.size() ? null : fields.get(index);
    }

    /** Splits one record; null when a quoted field is not closed. */
    static List<String> split(String line, char delimiter) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == delimiter) {
                out.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (quoted) {
            return null;
        }
        out.add(current.toString());
        return out;
    }
}
