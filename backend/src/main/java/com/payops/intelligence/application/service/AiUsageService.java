package com.payops.intelligence.application.service;

import com.payops.intelligence.application.port.input.AiUsageUseCase;
import com.payops.intelligence.application.port.output.AiGovernancePort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AiUsageService implements AiUsageUseCase {

    private final AiGovernancePort governance;

    @Override
    public long tokensUsed(long organizationId, Instant from, Instant to) {
        return governance.tokensUsed(organizationId, from, to);
    }
}
