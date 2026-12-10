package com.payops.ops.application.port.output;

import java.util.List;

/** Packs evidence documents into one archive. */
public interface EvidenceArchiveWriter {

    /** A file of the package: JSON documents are given as objects, CSV files as rows. */
    sealed interface Document permits JsonDocument, CsvDocument, TextDocument {
        String name();
    }

    record JsonDocument(String name, Object content) implements Document {
    }

    record CsvDocument(String name, List<String> header, List<List<?>> rows) implements Document {
    }

    record TextDocument(String name, String content) implements Document {
    }

    /** Writes every document plus a manifest.json with the SHA-256 of each file. */
    Archive write(List<Document> documents, Object manifest);

    record Archive(byte[] content, String sha256, List<String> files) {
    }
}
