package com.payops.payment.adapter.output.screening;

import com.payops.payment.application.port.output.CounterpartyScreeningPort;
import com.payops.payment.domain.PaymentScreeningStatus;
import com.payops.screening.application.port.input.ScreeningUseCase;
import com.payops.screening.application.port.input.ScreeningUseCase.Match;
import com.payops.screening.application.port.input.ScreeningUseCase.ScreeningResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Bridges the payment module to the screening module through its input port.
 */
@Component
@RequiredArgsConstructor
class CounterpartyScreeningAdapter implements CounterpartyScreeningPort {

    private final ScreeningUseCase screening;

    @Override
    public Outcome screen(long organizationId, String paymentReference, String counterpartyName, String country) {
        ScreeningResult result = screening.screen(organizationId, paymentReference, counterpartyName, country);
        String summary = result.matches().stream()
                .map(m -> m.listSource().name() + " " + m.listRef() + " (" + percent(m) + ")")
                .collect(Collectors.joining("; "));
        return new Outcome(PaymentScreeningStatus.valueOf(result.status().name()), result.matches().size(), summary);
    }

    private static String percent(Match m) {
        return String.format(Locale.ROOT, "%.0f%%", m.score() * 100);
    }
}
