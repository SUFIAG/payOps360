package com.payops.connector.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Shortest legal path through a state machine (breadth-first search). Provider events can skip
 * states PayOps360 tracks (Stripe reports "succeeded" without a separate authorisation), so the
 * connector walks the intermediate states instead of jumping.
 */
public final class TransitionPath {

    private TransitionPath() {
    }

    /**
     * States to pass through after {@code from}, ending with {@code to}. Empty when {@code from}
     * equals {@code to} or when {@code to} cannot be reached (stale or out-of-order event).
     */
    public static <S> List<S> shortest(S from, S to, Function<S, Set<S>> next) {
        if (from.equals(to)) {
            return List.of();
        }
        Map<S, S> parent = new HashMap<>();
        Deque<S> queue = new ArrayDeque<>();
        queue.add(from);
        parent.put(from, from);
        while (!queue.isEmpty()) {
            S current = queue.poll();
            for (S candidate : next.apply(current)) {
                if (parent.containsKey(candidate)) {
                    continue;
                }
                parent.put(candidate, current);
                if (candidate.equals(to)) {
                    List<S> path = new ArrayList<>();
                    for (S step = to; !step.equals(from); step = parent.get(step)) {
                        path.add(step);
                    }
                    Collections.reverse(path);
                    return List.copyOf(path);
                }
                queue.add(candidate);
            }
        }
        return List.of();
    }
}
