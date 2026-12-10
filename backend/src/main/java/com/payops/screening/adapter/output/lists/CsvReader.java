package com.payops.screening.adapter.output.lists;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal RFC 4180 reader: comma separated, fields optionally in double quotes, doubled quotes
 * inside quoted fields, line breaks inside quoted fields. OFAC writes "-0-" for an empty
 * field; it is returned as an empty string. Fields are trimmed.
 */
final class CsvReader {

    private static final String OFAC_EMPTY = "-0-";

    private CsvReader() {
    }

    static List<List<String>> parse(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean fieldStarted = false;
        int start = !text.isEmpty() && text.charAt(0) == '﻿' ? 1 : 0;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"' && field.toString().isBlank()) {
                field.setLength(0);
                quoted = true;
                fieldStarted = true;
            } else if (c == ',') {
                row.add(clean(field));
                field.setLength(0);
                fieldStarted = true;
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                endRow(rows, row, field, fieldStarted);
                row = new ArrayList<>();
                field.setLength(0);
                fieldStarted = false;
            } else {
                field.append(c);
                fieldStarted = true;
            }
        }
        endRow(rows, row, field, fieldStarted || quoted);
        return rows;
    }

    private static void endRow(List<List<String>> rows, List<String> row, StringBuilder field, boolean started) {
        if (started || !row.isEmpty()) {
            row.add(clean(field));
            rows.add(row);
        }
    }

    private static String clean(StringBuilder field) {
        String value = field.toString().trim();
        return OFAC_EMPTY.equals(value) ? "" : value;
    }
}
