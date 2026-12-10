package com.payops.screening.adapter.output.lists;

import com.payops.screening.adapter.config.ScreeningProperties;
import com.payops.screening.application.port.output.SanctionsListSource;
import com.payops.screening.domain.ListSource;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Politically exposed persons list. Only active when {@code payops.screening.pep-url} is set:
 * PEP data is licensed (OpenSanctions PEP data needs a commercial licence for business use, or
 * use a vendor feed in the same CSV layout), so nothing is downloaded by default.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnExpression("!'${payops.screening.pep-url:}'.isBlank()")
class PepListSource implements SanctionsListSource {

    private final ListDownloader downloader;
    private final ScreeningProperties properties;

    @Override
    public ListSource source() {
        return ListSource.PEP;
    }

    @Override
    public Snapshot fetch() {
        byte[] csv = downloader.download(properties.pepUrl());
        Set<String> countries = properties.pepCountries() == null ? Set.of() : properties.pepCountries().stream()
                .map(c -> c.trim().toUpperCase(Locale.ROOT)).filter(c -> !c.isEmpty()).collect(Collectors.toSet());
        return new Snapshot(PepListParser.parse(new String(csv, StandardCharsets.UTF_8), countries),
                ListDownloader.sha256(csv));
    }
}
