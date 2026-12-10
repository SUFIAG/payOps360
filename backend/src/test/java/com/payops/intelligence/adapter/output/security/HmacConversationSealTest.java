package com.payops.intelligence.adapter.output.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HmacConversationSealTest {

    private final HmacConversationSeal seal = new HmacConversationSeal("dGVzdC1vbmx5LWFlcy1rZXktZm9yLWl0LXRlc3RzISE=");

    @Test
    void sealIsBoundToOrganisationUserAndContent() {
        String s = seal.seal(1, 2, "answer");
        assertThat(seal.verify(1, 2, "answer", s)).isTrue();
        assertThat(seal.verify(1, 3, "answer", s)).isFalse();
        assertThat(seal.verify(9, 2, "answer", s)).isFalse();
        assertThat(seal.verify(1, 2, "answer!", s)).isFalse();
        assertThat(seal.verify(1, 2, "answer", null)).isFalse();
    }
}
