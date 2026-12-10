package com.payops.audit.domain;

import java.time.Instant;

/**
 * The head of one tenant's audit chain, copied to write-once storage outside the database.
 * Because every seal covers the seal before it, an anchored head fixes the whole chain up to
 * that entry: rewriting or truncating it afterwards cannot reproduce the anchored seal, even
 * for someone who can write to the database and holds the HMAC key.
 */
public record AuditAnchor(long organizationId, long entryId, String entryHash, Instant anchoredAt) {
}
