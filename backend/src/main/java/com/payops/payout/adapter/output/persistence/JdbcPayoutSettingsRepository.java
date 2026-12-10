package com.payops.payout.adapter.output.persistence;

import com.payops.payout.application.port.output.PayoutSettingsRepository;
import com.payops.payout.domain.PayoutSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

@Component
@RequiredArgsConstructor
class JdbcPayoutSettingsRepository implements PayoutSettingsRepository {

    private final JdbcTemplate jdbc;

    @Override
    public Optional<PayoutSettings> find(long organizationId) {
        Map<String, BigDecimal> thresholds = new TreeMap<>();
        jdbc.query("SELECT currency, amount FROM payout_approval_thresholds WHERE organization_id = ?",
                rs -> {
                    thresholds.put(rs.getString("currency"),
                            Sql.amount(rs.getBigDecimal("amount"), rs.getString("currency")));
                }, organizationId);
        List<PayoutSettings> rows = jdbc.query("SELECT * FROM payout_settings WHERE organization_id = ?",
                (rs, n) -> new PayoutSettings(organizationId, rs.getString("debtor_name"), rs.getString("debtor_iban"),
                        rs.getString("debtor_bic"), thresholds), organizationId);
        if (rows.isEmpty()) {
            return thresholds.isEmpty() ? Optional.empty()
                    : Optional.of(new PayoutSettings(organizationId, null, null, null, thresholds));
        }
        return Optional.of(rows.get(0));
    }

    @Override
    public PayoutSettings save(PayoutSettings s) {
        jdbc.update("""
                INSERT INTO payout_settings (organization_id, debtor_name, debtor_iban, debtor_bic, updated_at)
                VALUES (?, ?, ?, ?, now())
                ON CONFLICT (organization_id) DO UPDATE SET debtor_name = EXCLUDED.debtor_name,
                       debtor_iban = EXCLUDED.debtor_iban, debtor_bic = EXCLUDED.debtor_bic, updated_at = now()
                """, s.organizationId(), s.debtorName(), s.debtorIban(), s.debtorBic());
        jdbc.update("DELETE FROM payout_approval_thresholds WHERE organization_id = ?", s.organizationId());
        s.approvalThresholds().forEach((currency, amount) -> jdbc.update(
                "INSERT INTO payout_approval_thresholds (organization_id, currency, amount) VALUES (?, ?, ?)",
                s.organizationId(), currency, amount));
        return find(s.organizationId()).orElse(s);
    }
}
