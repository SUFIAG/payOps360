package com.payops.payout.adapter.output.screening;

import com.payops.payout.application.port.output.BeneficiaryScreening;
import com.payops.payout.domain.BeneficiaryScreeningStatus;
import com.payops.screening.application.port.input.ScreeningUseCase;
import com.payops.screening.application.port.input.ScreeningUseCase.CheckResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Screens beneficiaries through the screening module's input port (in-memory lookup, nothing is
 * stored there). The review of a potential match happens on the beneficiary itself.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ScreeningBeneficiaryAdapter implements BeneficiaryScreening {

    private final ScreeningUseCase screening;

    @Override
    public Outcome screen(String name, String country) {
        CheckResult result;
        try {
            result = screening.check(name, country);
        } catch (RuntimeException e) {
            log.error("Beneficiary screening failed; marked NOT_SCREENED", e);
            return new Outcome(BeneficiaryScreeningStatus.NOT_SCREENED, "Screening failed: try again later");
        }
        return switch (result.status()) {
            case POTENTIAL_MATCH, CONFIRMED_MATCH -> new Outcome(BeneficiaryScreeningStatus.PENDING_REVIEW,
                    describe(result, country));
            case NOT_SCREENED -> new Outcome(BeneficiaryScreeningStatus.NOT_SCREENED,
                    "No sanctions list is loaded; the name could not be screened");
            case CLEAR -> new Outcome(BeneficiaryScreeningStatus.CLEAR, null);
        };
    }

    private static String describe(CheckResult result, String country) {
        List<String> parts = new ArrayList<>();
        if (result.countryHighRisk() && country != null) {
            parts.add("High-risk country " + country.toUpperCase(Locale.ROOT));
        }
        result.candidates().stream().filter(ScreeningUseCase.Candidate::aboveThreshold).limit(3)
                .forEach(c -> parts.add(c.listSource() + " " + c.listRef() + " \"" + c.primaryName() + "\" ("
                        + Math.round(c.score() * 100) + "%)"));
        String text = String.join("; ", parts);
        return text.length() > 500 ? text.substring(0, 500) : text;
    }
}
