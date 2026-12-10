package com.payops.screening.adapter.output.lists;

import com.payops.screening.adapter.config.ScreeningProperties;
import com.payops.screening.application.port.output.SanctionsListSource;
import com.payops.screening.domain.ListSource;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;

@Component
@RequiredArgsConstructor
class UnConsolidatedListSource implements SanctionsListSource {

    private final ListDownloader downloader;
    private final ScreeningProperties properties;

    @Override
    public ListSource source() {
        return ListSource.UN_CONSOLIDATED;
    }

    @Override
    public Snapshot fetch() {
        byte[] xml = downloader.download(properties.unUrl());
        return new Snapshot(UnConsolidatedParser.parse(new ByteArrayInputStream(xml)), ListDownloader.sha256(xml));
    }
}
