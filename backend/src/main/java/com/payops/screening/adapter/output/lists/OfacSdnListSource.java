package com.payops.screening.adapter.output.lists;

import com.payops.screening.adapter.config.ScreeningProperties;
import com.payops.screening.application.port.output.SanctionsListSource;
import com.payops.screening.domain.ListSource;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
@RequiredArgsConstructor
class OfacSdnListSource implements SanctionsListSource {

    private final ListDownloader downloader;
    private final ScreeningProperties properties;

    @Override
    public ListSource source() {
        return ListSource.OFAC_SDN;
    }

    @Override
    public Snapshot fetch() {
        byte[] sdn = downloader.download(properties.ofacSdnUrl());
        byte[] alt = downloader.download(properties.ofacAltUrl());
        return new Snapshot(OfacSdnParser.parse(new String(sdn, StandardCharsets.UTF_8),
                new String(alt, StandardCharsets.UTF_8)), ListDownloader.sha256(sdn, alt));
    }
}
