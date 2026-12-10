package com.payops.kyc.adapter.output.bridge;

import com.payops.kyc.application.port.output.KycScreening;
import com.payops.screening.application.port.input.ScreeningUseCase;
import com.payops.screening.application.port.input.ScreeningUseCase.Candidate;
import com.payops.screening.domain.ListSource;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
class KycScreeningAdapter implements KycScreening {

    private final ScreeningUseCase screening;

    @Override
    public Result screen(String name, String country) {
        ScreeningUseCase.CheckResult check = screening.check(name, country);
        List<Candidate> hits = check.candidates().stream().filter(Candidate::aboveThreshold).toList();
        return new Result(check.listsLoaded(), check.countryHighRisk(),
                hits.stream().filter(c -> c.listSource() != ListSource.PEP).map(KycScreeningAdapter::describe).toList(),
                hits.stream().filter(c -> c.listSource() == ListSource.PEP).map(KycScreeningAdapter::describe).toList());
    }

    private static String describe(Candidate c) {
        return c.primaryName() + " (" + c.listSource() + " " + c.listRef() + ", score " + c.score() + ")";
    }
}
