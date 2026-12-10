package com.payops.payout.adapter.output.bank;

import com.payops.payout.adapter.config.BankRailProperties;
import com.payops.payout.application.port.output.BankFileChannel;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

import java.util.List;

/**
 * S3 bucket behind an AWS Transfer Family SFTP server: the bank connects over SFTP with its own key,
 * collects files from the outbound prefix and drops status reports in the inbound prefix. Objects
 * are written with KMS server-side encryption.
 */
@Component
@ConditionalOnProperty(name = "payops.payouts.bank.channel", havingValue = "s3")
class S3BankFileChannel implements BankFileChannel, DisposableBean {

    private final S3Client s3;
    private final BankRailProperties properties;

    S3BankFileChannel(BankRailProperties properties) {
        if (properties.bucket() == null || properties.bucket().isBlank()) {
            throw new IllegalStateException("payops.payouts.bank.bucket is required for the s3 channel");
        }
        this.s3 = S3Client.create();
        this.properties = properties;
    }

    @Override
    public void putOutbound(String fileName, byte[] content) {
        s3.putObject(b -> b.bucket(properties.bucket()).key(properties.outboundPrefix() + fileName)
                .contentType("application/xml").serverSideEncryption(ServerSideEncryption.AWS_KMS),
                RequestBody.fromBytes(content));
    }

    @Override
    public List<String> listInbound() {
        String prefix = properties.inboundPrefix();
        return s3.listObjectsV2Paginator(b -> b.bucket(properties.bucket()).prefix(prefix)).contents().stream()
                .map(o -> o.key().substring(prefix.length()))
                .filter(n -> !n.isEmpty() && !n.contains("/"))
                .sorted().toList();
    }

    @Override
    public byte[] readInbound(String fileName) {
        return s3.getObjectAsBytes(b -> b.bucket(properties.bucket()).key(properties.inboundPrefix() + fileName))
                .asByteArray();
    }

    @Override
    public void archiveInbound(String fileName) {
        s3.copyObject(b -> b.sourceBucket(properties.bucket()).sourceKey(properties.inboundPrefix() + fileName)
                .destinationBucket(properties.bucket()).destinationKey(properties.archivePrefix() + fileName)
                .serverSideEncryption(ServerSideEncryption.AWS_KMS));
        s3.deleteObject(b -> b.bucket(properties.bucket()).key(properties.inboundPrefix() + fileName));
    }

    @Override
    public void destroy() {
        s3.close();
    }
}
