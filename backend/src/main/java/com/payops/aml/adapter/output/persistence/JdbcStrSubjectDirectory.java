package com.payops.aml.adapter.output.persistence;

import com.payops.aml.application.port.output.StrSubjectDirectory;
import com.payops.aml.domain.StrSubject;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.util.Optional;

/** The reported customer's identity from the KYC profile (read-only, same tenant). */
@Component
@RequiredArgsConstructor
class JdbcStrSubjectDirectory implements StrSubjectDirectory {

    private final JdbcTemplate jdbc;

    @Override
    public Optional<StrSubject> find(long organizationId, String customerRef) {
        if (customerRef == null || customerRef.isBlank()) {
            return Optional.empty();
        }
        return jdbc.query("SELECT party_type, full_name, date_of_birth, country, registration_no FROM kyc_profiles "
                + "WHERE organization_id = ? AND customer_ref = ?", (rs, i) -> {
            Date dob = rs.getDate("date_of_birth");
            return new StrSubject("BUSINESS".equals(rs.getString("party_type")), rs.getString("full_name"),
                    dob == null ? null : dob.toLocalDate(), rs.getString("country"), rs.getString("registration_no"));
        }, organizationId, customerRef).stream().findFirst();
    }
}
