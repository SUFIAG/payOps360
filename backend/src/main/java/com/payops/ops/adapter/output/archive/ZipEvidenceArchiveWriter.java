package com.payops.ops.adapter.output.archive;

import com.payops.ops.application.port.output.EvidenceArchiveWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes the evidence package as a ZIP: pretty-printed JSON, RFC 4180 CSV (UTF-8 with BOM so
 * Excel shows Arabic names, spreadsheet formulas neutralised against CSV injection), and a
 * manifest.json listing the SHA-256 of every file.
 */
@Component
@RequiredArgsConstructor
class ZipEvidenceArchiveWriter implements EvidenceArchiveWriter {

    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private final ObjectMapper objectMapper;

    @Override
    public Archive write(List<Document> documents, Object manifest) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        List<String> names = new ArrayList<>();
        Map<String, String> hashes = new LinkedHashMap<>();
        try (ZipOutputStream zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
            for (Document document : documents) {
                byte[] bytes = render(document);
                put(zip, document.name(), bytes);
                names.add(document.name());
                hashes.put(document.name(), sha256(bytes));
            }
            Map<String, Object> fullManifest = new LinkedHashMap<>();
            fullManifest.put("manifest", manifest);
            fullManifest.put("files", hashes);
            put(zip, "manifest.json", json(fullManifest));
            names.add("manifest.json");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        byte[] content = buffer.toByteArray();
        return new Archive(content, sha256(content), List.copyOf(names));
    }

    private byte[] render(Document document) {
        if (document instanceof JsonDocument json) {
            return json(json.content());
        }
        if (document instanceof CsvDocument csv) {
            return csv(csv);
        }
        return ((TextDocument) document).content().getBytes(StandardCharsets.UTF_8);
    }

    private byte[] json(Object value) {
        return objectMapper.writer().with(SerializationFeature.INDENT_OUTPUT).writeValueAsBytes(value);
    }

    static byte[] csv(CsvDocument csv) {
        StringBuilder out = new StringBuilder();
        appendRow(out, csv.header());
        for (List<?> row : csv.rows()) {
            appendRow(out, row);
        }
        byte[] body = out.toString().getBytes(StandardCharsets.UTF_8);
        byte[] bytes = new byte[BOM.length + body.length];
        System.arraycopy(BOM, 0, bytes, 0, BOM.length);
        System.arraycopy(body, 0, bytes, BOM.length, body.length);
        return bytes;
    }

    private static void appendRow(StringBuilder out, List<?> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(escape(cells.get(i)));
        }
        out.append("\r\n");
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

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
