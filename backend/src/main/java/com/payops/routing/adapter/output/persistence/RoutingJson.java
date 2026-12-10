package com.payops.routing.adapter.output.persistence;

import com.payops.routing.domain.CandidateEvaluation;
import com.payops.routing.domain.CandidateVerdict;
import com.payops.routing.domain.RoutingConditions;
import com.payops.routing.domain.RoutingTarget;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;

/** JSON columns of the routing tables, through plain DTOs so the domain stays Jackson-free. */
@Component
class RoutingJson {

    record ConditionsJson(List<String> currencies, List<String> methods, List<String> countries,
                          BigDecimal minAmount, BigDecimal maxAmount, String customerPrefix) {
    }

    record TargetJson(String providerCode, int weight) {
    }

    record CandidateJson(String providerCode, int rank, String verdict, BigDecimal score, String detail) {
    }

    private static final TypeReference<List<TargetJson>> TARGETS = new TypeReference<>() {
    };
    private static final TypeReference<List<CandidateJson>> CANDIDATES = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    private final ObjectMapper mapper;

    RoutingJson(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    String conditions(RoutingConditions c) {
        return mapper.writeValueAsString(new ConditionsJson(List.copyOf(c.currencies()), List.copyOf(c.methods()),
                List.copyOf(c.countries()), c.minAmount(), c.maxAmount(), c.customerPrefix()));
    }

    RoutingConditions conditions(String json) {
        if (json == null || json.isBlank()) {
            return RoutingConditions.none();
        }
        ConditionsJson c = mapper.readValue(json, ConditionsJson.class);
        return new RoutingConditions(set(c.currencies()), set(c.methods()), set(c.countries()), c.minAmount(),
                c.maxAmount(), c.customerPrefix());
    }

    String targets(List<RoutingTarget> targets) {
        return mapper.writeValueAsString(targets.stream().map(t -> new TargetJson(t.providerCode(), t.weight())).toList());
    }

    List<RoutingTarget> targets(String json) {
        return mapper.readValue(json, TARGETS).stream().map(t -> new RoutingTarget(t.providerCode(), t.weight())).toList();
    }

    String candidates(List<CandidateEvaluation> candidates) {
        return mapper.writeValueAsString(candidates.stream().map(c -> new CandidateJson(c.providerCode(), c.rank(),
                c.verdict().name(), c.score(), c.detail())).toList());
    }

    List<CandidateEvaluation> candidates(String json) {
        return mapper.readValue(json == null ? "[]" : json, CANDIDATES).stream()
                .map(c -> new CandidateEvaluation(c.providerCode(), c.rank(), CandidateVerdict.valueOf(c.verdict()),
                        c.score(), c.detail())).toList();
    }

    String strings(List<String> values) {
        return mapper.writeValueAsString(values);
    }

    List<String> strings(String json) {
        return mapper.readValue(json == null ? "[]" : json, STRINGS);
    }

    private static java.util.Set<String> set(List<String> values) {
        return values == null ? java.util.Set.of() : new LinkedHashSet<>(values);
    }
}
