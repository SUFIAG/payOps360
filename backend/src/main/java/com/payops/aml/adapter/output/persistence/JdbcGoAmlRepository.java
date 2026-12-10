package com.payops.aml.adapter.output.persistence;

import com.payops.aml.application.port.output.GoAmlRepository;
import com.payops.aml.domain.GoAmlSettings;
import com.payops.identity.application.port.output.SecretCipher;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class JdbcGoAmlRepository implements GoAmlRepository {

    private static final TypeReference<Map<String, String>> MAP = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final SecretCipher cipher;
    private final ObjectMapper objectMapper;

    @Override
    public Optional<GoAmlSettings> settings(long organizationId) {
        return jdbc.query("SELECT * FROM aml_goaml_settings WHERE organization_id = ?", (rs, i) -> new GoAmlSettings(
                rs.getLong("organization_id"), rs.getString("rentity_id"), rs.getString("rentity_branch"),
                rs.getString("reporting_first_name"), rs.getString("reporting_last_name"),
                rs.getString("reporting_email"), rs.getString("reporting_occupation"),
                rs.getString("currency_code_local"), rs.getString("funds_code"), map(rs.getString("transmode_codes")),
                map(rs.getString("indicator_codes")), GoAmlSettings.SubmissionMode.valueOf(rs.getString("submission_mode")),
                rs.getString("credential_encrypted") != null, rs.getTimestamp("updated_at").toInstant(),
                rs.getString("updated_by_email")), organizationId).stream().findFirst();
    }

    @Override
    public void saveSettings(GoAmlSettings s, String credential) {
        String encrypted = credential == null || credential.isBlank() ? null : cipher.encrypt(credential);
        jdbc.update("""
                INSERT INTO aml_goaml_settings (organization_id, rentity_id, rentity_branch, reporting_first_name,
                       reporting_last_name, reporting_email, reporting_occupation, currency_code_local, funds_code,
                       transmode_codes, indicator_codes, submission_mode, credential_encrypted, updated_at, updated_by_email)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?)
                ON CONFLICT (organization_id) DO UPDATE SET rentity_id = EXCLUDED.rentity_id,
                       rentity_branch = EXCLUDED.rentity_branch, reporting_first_name = EXCLUDED.reporting_first_name,
                       reporting_last_name = EXCLUDED.reporting_last_name, reporting_email = EXCLUDED.reporting_email,
                       reporting_occupation = EXCLUDED.reporting_occupation,
                       currency_code_local = EXCLUDED.currency_code_local, funds_code = EXCLUDED.funds_code,
                       transmode_codes = EXCLUDED.transmode_codes, indicator_codes = EXCLUDED.indicator_codes,
                       submission_mode = EXCLUDED.submission_mode,
                       credential_encrypted = CASE WHEN ? THEN EXCLUDED.credential_encrypted
                                                   ELSE aml_goaml_settings.credential_encrypted END,
                       updated_at = EXCLUDED.updated_at, updated_by_email = EXCLUDED.updated_by_email
                """, s.organizationId(), s.rentityId(), s.rentityBranch(), s.reportingFirstName(), s.reportingLastName(),
                s.reportingEmail(), s.reportingOccupation(), s.currencyCodeLocal(), s.fundsCode(),
                json(s.transmodeCodes()), json(s.indicatorCodes()), s.submissionMode().name(), encrypted,
                Timestamp.from(s.updatedAt()), s.updatedByEmail(), credential != null);
    }

    @Override
    public Optional<String> credential(long organizationId) {
        return jdbc.queryForList("SELECT credential_encrypted FROM aml_goaml_settings WHERE organization_id = ? "
                + "AND credential_encrypted IS NOT NULL", String.class, organizationId).stream().findFirst()
                .map(cipher::decrypt);
    }

    @Override
    public void recordSubmission(Submission s) {
        jdbc.update("INSERT INTO aml_str_submissions (organization_id, case_id, mode, success, http_status, "
                        + "fiu_reference, response_excerpt, document_sha256, submitted_by, submitted_by_email, submitted_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", s.organizationId(), s.caseId(), s.mode(), s.success(),
                s.httpStatus(), s.fiuReference(), s.responseExcerpt(), s.documentSha256(), s.submittedBy(),
                s.submittedByEmail(), Timestamp.from(s.submittedAt()));
    }

    @Override
    public List<Submission> submissions(long organizationId, long caseId) {
        return jdbc.query("SELECT * FROM aml_str_submissions WHERE organization_id = ? AND case_id = ? "
                + "ORDER BY submitted_at DESC", (rs, i) -> new Submission(rs.getLong("organization_id"),
                rs.getLong("case_id"), rs.getString("mode"), rs.getBoolean("success"),
                (Integer) rs.getObject("http_status"), rs.getString("fiu_reference"), rs.getString("response_excerpt"),
                rs.getString("document_sha256"), (Long) rs.getObject("submitted_by"),
                rs.getString("submitted_by_email"), rs.getTimestamp("submitted_at").toInstant()),
                organizationId, caseId);
    }

    private Map<String, String> map(String json) {
        try {
            return json == null ? Map.of() : objectMapper.readValue(json, MAP);
        } catch (JacksonException e) {
            return Map.of();
        }
    }

    private String json(Map<String, String> value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (JacksonException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
