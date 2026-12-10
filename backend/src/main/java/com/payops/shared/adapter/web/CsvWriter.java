package com.payops.shared.adapter.web;

import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Streams RFC 4180 CSV straight to the response, written on the request thread so the
 * tenant scope and security context stay in place.
 * <ul>
 *     <li>Starts with a UTF-8 byte order mark so Excel shows Arabic text correctly.</li>
 *     <li>Neutralises spreadsheet formulas: a cell that starts with = + - @ tab or CR gets a
 *         leading apostrophe (CSV injection, OWASP).</li>
 * </ul>
 */
public final class CsvWriter implements AutoCloseable {

    private final Writer out;

    private CsvWriter(Writer out) {
        this.out = out;
    }

    public static CsvWriter attachment(HttpServletResponse response, String filename) {
        response.setContentType("text/csv; charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + filename.replaceAll("[^A-Za-z0-9._-]", "_") + "\"");
        response.setHeader("Cache-Control", "no-store");
        try {
            Writer writer = new OutputStreamWriter(response.getOutputStream(), StandardCharsets.UTF_8);
            writer.write('﻿');
            return new CsvWriter(writer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void row(List<?> cells) {
        try {
            for (int i = 0; i < cells.size(); i++) {
                if (i > 0) {
                    out.write(',');
                }
                out.write(escape(cells.get(i)));
            }
            out.write("\r\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String escape(Object value) {
        if (value == null) {
            return "";
        }
        String text = value.toString();
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0 && !(value instanceof Number)) {
            text = "'" + text;
        }
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            text = "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    @Override
    public void close() {
        try {
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
