package com.payops.ledger.domain;

import java.time.Instant;

public record LedgerAccount(long id, long organizationId, String code, String name, AccountType type, boolean system,
                            boolean active, Instant createdAt) {
}
