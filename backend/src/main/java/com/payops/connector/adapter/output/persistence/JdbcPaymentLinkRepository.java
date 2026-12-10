package com.payops.connector.adapter.output.persistence;

import com.payops.connector.application.port.output.PaymentLinkRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcPaymentLinkRepository implements PaymentLinkRepository {

    private final JdbcTemplate jdbc;

    @Override
    public Optional<String> paymentReference(long connectionId, String externalPaymentId) {
        return jdbc.queryForList("""
                SELECT payment_reference FROM connector_payment_links
                WHERE connection_id = ? AND external_payment_id = ?
                """, String.class, connectionId, externalPaymentId).stream().findFirst();
    }

    @Override
    public Optional<String> externalPaymentId(long organizationId, long connectionId, String paymentReference) {
        return jdbc.queryForList("""
                SELECT external_payment_id FROM connector_payment_links
                WHERE organization_id = ? AND connection_id = ? AND payment_reference = ?
                ORDER BY id LIMIT 1
                """, String.class, organizationId, connectionId, paymentReference).stream().findFirst();
    }

    @Override
    public void save(long organizationId, long connectionId, String externalPaymentId, String paymentReference) {
        jdbc.update("""
                INSERT INTO connector_payment_links (organization_id, connection_id, external_payment_id,
                                                     payment_reference)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (connection_id, external_payment_id) DO NOTHING
                """, organizationId, connectionId, externalPaymentId, paymentReference);
    }
}
