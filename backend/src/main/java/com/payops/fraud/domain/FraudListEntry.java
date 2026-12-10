package com.payops.fraud.domain;

import com.payops.shared.domain.DomainException;

import java.time.Instant;
import java.util.Locale;
import java.util.regex.Pattern;

/** A block- or allow-list entry. Entries past {@code expiresAt} are ignored. */
public record FraudListEntry(Long id, long organizationId, ListType listType, ListKind kind, String value, String note,
                             Instant expiresAt, String createdBy, Instant createdAt) {

    private static final Pattern COUNTRY = Pattern.compile("^[A-Z]{2}$");
    private static final Pattern BIN = Pattern.compile("^\\d{4,8}$");
    private static final Pattern DOMAIN = Pattern.compile("^[a-z0-9.-]+\\.[a-z]{2,}$");

    public FraudListEntry {
        if (listType == null || kind == null) {
            throw invalid("List type and kind are required");
        }
        if (value == null || value.isBlank() || value.length() > 140) {
            throw invalid("A list value is required (max 140 characters)");
        }
        value = normalise(kind, value);
        boolean ok = switch (kind) {
            case COUNTRY -> COUNTRY.matcher(value).matches();
            case BIN -> BIN.matcher(value).matches();
            case EMAIL_DOMAIN -> DOMAIN.matcher(value).matches();
            case CUSTOMER -> true;
        };
        if (!ok) {
            throw invalid("Invalid " + kind + " value '" + value + "'");
        }
        note = note == null || note.isBlank() ? null : note.trim();
    }

    public static String normalise(ListKind kind, String value) {
        String v = value.trim();
        return switch (kind) {
            case COUNTRY -> v.toUpperCase(Locale.ROOT);
            case EMAIL_DOMAIN -> (v.startsWith("@") ? v.substring(1) : v).toLowerCase(Locale.ROOT);
            default -> v;
        };
    }

    public boolean activeAt(Instant now) {
        return expiresAt == null || expiresAt.isAfter(now);
    }

    public boolean matches(FraudSubject s) {
        return switch (kind) {
            case CUSTOMER -> value.equals(s.customerRef());
            case COUNTRY -> value.equals(s.country());
            case BIN -> s.cardBin() != null && s.cardBin().startsWith(value);
            case EMAIL_DOMAIN -> value.equals(s.emailDomain());
        };
    }

    private static DomainException invalid(String message) {
        return new DomainException("INVALID_LIST_ENTRY", message);
    }
}
