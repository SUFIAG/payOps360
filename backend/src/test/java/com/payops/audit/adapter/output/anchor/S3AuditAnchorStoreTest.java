package com.payops.audit.adapter.output.anchor;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class S3AuditAnchorStoreTest {

    private final S3AuditAnchorStore store = new S3AuditAnchorStore(null, "bucket", "prod/anchors/", null);

    @Test
    void newerAnchorsSortFirstSoOneListCallFindsTheLatest() {
        String older = store.key(7, 41);
        String newer = store.key(7, 1_000_000);
        assertThat(newer).isLessThan(older);
        assertThat(newer).startsWith("prod/anchors/org-7/").endsWith(".json");
        assertThat(store.key(7, 1).length()).isEqualTo(store.key(7, Long.MAX_VALUE - 1).length());
    }

    @Test
    void tenantsHaveDisjointPrefixes() {
        assertThat(store.key(1, 5)).doesNotStartWith("prod/anchors/org-12/");
        assertThat(store.key(12, 5)).startsWith("prod/anchors/org-12/");
    }
}
