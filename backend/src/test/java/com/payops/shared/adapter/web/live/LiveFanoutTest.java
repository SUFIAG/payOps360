package com.payops.shared.adapter.web.live;

import com.github.fppt.jedismock.RedisServer;
import com.payops.shared.adapter.web.AuthenticatedUser;
import com.payops.shared.domain.RateLimitExceededException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

class LiveFanoutTest {

    private final Set<UUID> activeSessions = ConcurrentHashMap.newKeySet();

    private LiveConnections connections() {
        return new LiveConnections(activeSessions::contains, Clock.systemUTC(), new SimpleMeterRegistry());
    }

    private AuthenticatedUser user(long userId, long org) {
        UUID session = UUID.randomUUID();
        activeSessions.add(session);
        return new AuthenticatedUser(userId, org, "u" + userId + "@x.io", "ANALYST", List.of(), session);
    }

    @Test
    void oneUserCannotTakeEveryTenantSlot() {
        LiveConnections connections = connections();
        AuthenticatedUser greedy = user(1, 7);
        for (int i = 0; i < LiveConnections.MAX_CONNECTIONS_PER_USER; i++) {
            connections.subscribe(greedy);
        }
        assertThatThrownBy(() -> connections.subscribe(greedy)).isInstanceOf(RateLimitExceededException.class);
        connections.subscribe(user(2, 7));
        assertThat(connections.count(7)).isEqualTo(LiveConnections.MAX_CONNECTIONS_PER_USER + 1);
    }

    @Test
    void streamsCloseOnceTheirSessionEnds() {
        LiveConnections connections = connections();
        AuthenticatedUser loggedOut = user(1, 7);
        connections.subscribe(loggedOut);
        connections.subscribe(user(2, 7));
        activeSessions.remove(loggedOut.sessionId());

        for (int i = 0; i < LiveConnections.SESSION_CHECK_EVERY_BEATS; i++) {
            connections.heartbeat();
        }
        assertThat(connections.count(7)).isOne();
    }

    @Test
    void redisCarriesEventsToEveryInstance() throws Exception {
        RedisServer server = RedisServer.newRedisServer().start();
        LettuceConnectionFactory factory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(server.getHost(), server.getBindPort()));
        factory.afterPropertiesSet();
        factory.start();
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        try {
            StringRedisTemplate redis = new StringRedisTemplate(factory);
            redis.afterPropertiesSet();
            JsonMapper json = JsonMapper.builder().build();
            LiveConnections instanceA = mock(LiveConnections.class);
            LiveConnections instanceB = mock(LiveConnections.class);
            var fanoutA = new LiveFanoutConfig.RedisFanout(redis, json, instanceA);
            var fanoutB = new LiveFanoutConfig.RedisFanout(redis, json, instanceB);
            container.setConnectionFactory(factory);
            container.addMessageListener(fanoutA, new ChannelTopic(LiveFanoutConfig.RedisFanout.CHANNEL));
            container.addMessageListener(fanoutB, new ChannelTopic(LiveFanoutConfig.RedisFanout.CHANNEL));
            container.afterPropertiesSet();
            container.start();
            Thread.sleep(300); // let the subscription register

            fanoutA.broadcast(42L, "payment.created", "{\"reference\":\"PAY-1\"}");

            verify(instanceA, timeout(3000)).deliver(42L, "payment.created", "{\"reference\":\"PAY-1\"}");
            verify(instanceB, timeout(3000)).deliver(42L, "payment.created", "{\"reference\":\"PAY-1\"}");
        } finally {
            container.stop();
            container.destroy();
            factory.destroy();
            server.stop();
        }
    }
}
