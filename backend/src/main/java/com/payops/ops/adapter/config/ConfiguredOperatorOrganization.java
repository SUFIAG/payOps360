package com.payops.ops.adapter.config;

import com.payops.ops.application.port.output.OperatorOrganization;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.OptionalLong;

/**
 * The platform operator organisation, from configuration:
 * <ul>
 *     <li>{@code payops.ops.operator-organization-id} (env {@code PAYOPS_OPERATOR_ORGANIZATION_ID}) wins;</li>
 *     <li>otherwise {@code payops.ops.operator-organization-slug} is looked up once found (the dev
 *         profile points it at the seeded demo organisation, whose id is not known in advance).</li>
 * </ul>
 * Neither set: nobody can manage the status page; the public page still works.
 */
@Slf4j
@Component
class ConfiguredOperatorOrganization implements OperatorOrganization {

    private final JdbcTemplate jdbc;
    private final Long configuredId;
    private final String slug;
    private volatile Long resolved;

    ConfiguredOperatorOrganization(JdbcTemplate jdbc,
                                   @Value("${payops.ops.operator-organization-id:}") String configuredId,
                                   @Value("${payops.ops.operator-organization-slug:}") String slug) {
        this.jdbc = jdbc;
        this.configuredId = configuredId == null || configuredId.isBlank() ? null : Long.valueOf(configuredId.strip());
        this.slug = slug == null || slug.isBlank() ? null : slug.strip();
        if (this.configuredId == null && this.slug == null) {
            log.info("No platform operator organisation configured (payops.ops.operator-organization-id): "
                    + "status-page management is disabled");
        }
    }

    @Override
    public OptionalLong id() {
        if (configuredId != null) {
            return OptionalLong.of(configuredId);
        }
        if (slug == null) {
            return OptionalLong.empty();
        }
        Long known = resolved;
        if (known == null) {
            // organizations has no row-level security, so this works under any tenant scope.
            List<Long> ids = jdbc.queryForList("SELECT id FROM organizations WHERE slug = ?", Long.class, slug);
            if (ids.isEmpty()) {
                return OptionalLong.empty();
            }
            known = ids.get(0);
            resolved = known;
        }
        return OptionalLong.of(known);
    }
}
