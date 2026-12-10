package com.payops.audit.adapter.output.anchor;

import com.payops.audit.application.port.output.AuditAnchorStore;
import com.payops.audit.domain.AuditAnchor;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Anchors in an S3 bucket with Object Lock (compliance mode, default retention set on the
 * bucket): once written, an anchor cannot be overwritten or deleted until it expires.
 * <p>
 * Key: {@code <prefix>/org-<id>/<19 digits of (Long.MAX_VALUE - entryId)>.json}. S3 lists keys
 * in ascending order, so the first key under a tenant is its newest anchor: reading the latest
 * anchor is one list call with {@code max-keys=1} and one get, however many anchors exist.
 */
class S3AuditAnchorStore implements AuditAnchorStore, AutoCloseable {

    private final S3Client s3;
    private final String bucket;
    private final String prefix;
    private final ObjectMapper json;

    S3AuditAnchorStore(S3Client s3, String bucket, String prefix, ObjectMapper json) {
        this.s3 = s3;
        this.bucket = bucket;
        this.prefix = prefix.endsWith("/") ? prefix.substring(0, prefix.length() - 1) : prefix;
        this.json = json;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public void publish(AuditAnchor anchor) {
        byte[] body = json.writeValueAsBytes(anchor);
        // Object Lock requires an integrity checksum on every upload.
        s3.putObject(b -> b.bucket(bucket).key(key(anchor.organizationId(), anchor.entryId()))
                        .contentType("application/json").checksumAlgorithm(ChecksumAlgorithm.SHA256),
                RequestBody.fromBytes(body));
    }

    @Override
    public Optional<AuditAnchor> latest(long organizationId) {
        ListObjectsV2Response listing = s3.listObjectsV2(b -> b.bucket(bucket)
                .prefix(tenantPrefix(organizationId)).maxKeys(1));
        Optional<S3Object> newest = listing.contents().stream().findFirst();
        if (newest.isEmpty()) {
            return Optional.empty();
        }
        byte[] body = s3.getObjectAsBytes(b -> b.bucket(bucket).key(newest.get().key())).asByteArray();
        AuditAnchor anchor = json.readValue(new String(body, StandardCharsets.UTF_8), AuditAnchor.class);
        if (anchor.organizationId() != organizationId || !newest.get().key().equals(key(organizationId, anchor.entryId()))) {
            throw new IllegalStateException("Anchor object " + newest.get().key() + " does not match its key");
        }
        return Optional.of(anchor);
    }

    @Override
    public void close() {
        s3.close();
    }

    String key(long organizationId, long entryId) {
        return tenantPrefix(organizationId) + String.format("%019d", Long.MAX_VALUE - entryId) + ".json";
    }

    private String tenantPrefix(long organizationId) {
        return prefix + "/org-" + organizationId + "/";
    }
}
