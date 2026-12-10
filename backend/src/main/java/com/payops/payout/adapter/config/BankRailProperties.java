package com.payops.payout.adapter.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * Bank host-to-host settings ({@code payops.payouts.bank.*}), used when {@code payops.payouts.rail=bank-h2h}.
 *
 * @param channel         {@code s3} (bucket behind AWS Transfer Family SFTP) or {@code directory}
 * @param directory       base folder for the directory channel
 * @param bucket          S3 bucket for the s3 channel
 * @param outboundPrefix  folder the bank collects pain.001 files from
 * @param inboundPrefix   folder the bank drops pain.002 status reports in
 * @param archivePrefix   folder processed status reports are moved to
 * @param successStatuses pain.002 statuses that mean paid
 * @param interval        delay between file runs
 */
@ConfigurationProperties(prefix = "payops.payouts.bank")
public record BankRailProperties(
        @DefaultValue("directory") String channel,
        @DefaultValue("./bank-h2h") String directory,
        String bucket,
        @DefaultValue("outbound/") String outboundPrefix,
        @DefaultValue("inbound/") String inboundPrefix,
        @DefaultValue("archive/") String archivePrefix,
        @DefaultValue({"ACSC", "ACCC", "ACSP"}) List<String> successStatuses,
        @DefaultValue("PT1M") Duration interval) {
}
