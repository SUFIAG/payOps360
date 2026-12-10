package com.payops.shared.adapter.web.live;

import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.application.SessionLiveness;
import com.payops.shared.domain.RateLimitExceededException;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The SSE connections open on this instance, partitioned by tenant so an operator only
 * ever receives events of their own organisation.
 * <ul>
 *     <li>At most {@value #MAX_CONNECTIONS_PER_USER} streams per user (browser tabs) and
 *         {@value #MAX_CONNECTIONS_PER_TENANT} per tenant on one instance: one user cannot
 *         take every slot of the tenant.</li>
 *     <li>Every {@value #SESSION_CHECK_EVERY_BEATS}th heartbeat re-checks the sign-in session.
 *         A stream whose session was logged out or revoked is closed within about a minute.</li>
 * </ul>
 * Events reach this registry through a {@link LiveFanout}: directly on a single instance,
 * through Redis pub/sub when several instances run.
 */
@Slf4j
@Component
public class LiveConnections {

    static final int MAX_CONNECTIONS_PER_TENANT = 500;
    static final int MAX_CONNECTIONS_PER_USER = 5;
    static final int SESSION_CHECK_EVERY_BEATS = 3;
    private static final Duration TIMEOUT = Duration.ofMinutes(30);

    record Connection(SseEmitter emitter, long userId, UUID sessionId) {
    }

    private final Map<Long, Set<Connection>> byTenant = new ConcurrentHashMap<>();
    private final SessionLiveness sessions;
    private final Clock clock;
    private final AtomicInteger beats = new AtomicInteger();

    public LiveConnections(SessionLiveness sessions, Clock clock, MeterRegistry meters) {
        this.sessions = sessions;
        this.clock = clock;
        Gauge.builder("payops.live.connections", byTenant, m -> m.values().stream().mapToInt(Set::size).sum())
                .description("Open live-stream (SSE) connections on this instance")
                .register(meters);
    }

    public SseEmitter subscribe(AuthenticatedUser user) {
        Set<Connection> tenant = byTenant.computeIfAbsent(user.organizationId(), k -> ConcurrentHashMap.newKeySet());
        SseEmitter emitter = new SseEmitter(TIMEOUT.toMillis());
        Connection connection = new Connection(emitter, user.userId(), user.sessionId());
        synchronized (tenant) {
            long mine = tenant.stream().filter(c -> c.userId() == user.userId()).count();
            if (mine >= MAX_CONNECTIONS_PER_USER || tenant.size() >= MAX_CONNECTIONS_PER_TENANT) {
                throw new RateLimitExceededException(30);
            }
            tenant.add(connection);
        }
        Runnable remove = () -> tenant.remove(connection);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        send(connection, "connected", "{\"at\":\"" + clock.instant() + "\"}");
        return emitter;
    }

    /** Sends an already serialised JSON event to every stream of the tenant on this instance. */
    public void deliver(long organizationId, String type, String json) {
        Set<Connection> tenant = byTenant.get(organizationId);
        if (tenant == null || tenant.isEmpty()) {
            return;
        }
        tenant.forEach(connection -> {
            if (!send(connection, type, json)) {
                tenant.remove(connection);
            }
        });
    }

    /** Keeps idle connections (and intermediaries) alive and drops streams of ended sessions. */
    @Scheduled(fixedRate = 20_000)
    void heartbeat() {
        boolean checkSessions = beats.incrementAndGet() % SESSION_CHECK_EVERY_BEATS == 0;
        Map<UUID, Boolean> active = new HashMap<>();
        byTenant.values().forEach(tenant -> tenant.removeIf(connection -> {
            if (checkSessions && connection.sessionId() != null
                    && !active.computeIfAbsent(connection.sessionId(), sessions::isActive)) {
                connection.emitter().complete();
                return true;
            }
            return !send(connection, "heartbeat", "{}");
        }));
        byTenant.values().removeIf(Set::isEmpty);
    }

    int count(long organizationId) {
        Set<Connection> tenant = byTenant.get(organizationId);
        return tenant == null ? 0 : tenant.size();
    }

    private static boolean send(Connection connection, String type, String json) {
        SseEmitter emitter = connection.emitter();
        try {
            synchronized (emitter) {
                emitter.send(SseEmitter.event().name(type).data(json));
            }
            return true;
        } catch (IOException | IllegalStateException e) {
            emitter.completeWithError(e);
            return false;
        }
    }
}
