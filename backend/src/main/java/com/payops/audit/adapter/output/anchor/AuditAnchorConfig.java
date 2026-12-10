package com.payops.audit.adapter.output.anchor;

import com.payops.audit.application.port.output.AuditAnchorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.ObjectMapper;

/**
 * S3 anchor store when {@code payops.audit.anchor.bucket} (env {@code AUDIT_ANCHOR_BUCKET}) is
 * set; otherwise anchoring is off. In ECS the client takes its region and credentials from
 * the task (AWS_REGION and the task role).
 */
@Configuration
class AuditAnchorConfig {

    @Bean
    AuditAnchorStore auditAnchorStore(@Value("${payops.audit.anchor.bucket:}") String bucket,
                                      @Value("${payops.audit.anchor.prefix:anchors}") String prefix,
                                      ObjectMapper json) {
        if (bucket.isBlank()) {
            return new DisabledAuditAnchorStore();
        }
        return new S3AuditAnchorStore(S3Client.create(), bucket, prefix, json);
    }
}
