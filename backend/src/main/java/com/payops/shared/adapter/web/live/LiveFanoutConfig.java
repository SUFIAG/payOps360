package com.payops.shared.adapter.web.live;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Chooses how live events travel: in-process on a single instance, or through the Redis
 * channel {@value RedisFanout#CHANNEL} when {@code payops.redis.enabled=true}, so a payment
 * ingested on instance A reaches an operator streaming from instance B.
 */
@Configuration(proxyBeanMethods = false)
class LiveFanoutConfig {

    @Bean
    @ConditionalOnProperty(name = "payops.redis.enabled", havingValue = "false", matchIfMissing = true)
    LiveFanout localFanout(LiveConnections connections) {
        return connections::deliver;
    }

    @Bean
    @ConditionalOnProperty(name = "payops.redis.enabled", havingValue = "true")
    RedisFanout redisFanout(StringRedisTemplate redis, ObjectMapper objectMapper, LiveConnections connections) {
        return new RedisFanout(redis, objectMapper, connections);
    }

    @Bean
    @ConditionalOnProperty(name = "payops.redis.enabled", havingValue = "true")
    RedisMessageListenerContainer liveEventListener(RedisConnectionFactory connectionFactory, RedisFanout fanout) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(fanout, new ChannelTopic(RedisFanout.CHANNEL));
        return container;
    }

    /** Publishes to Redis; every instance (this one included) delivers what it receives locally. */
    @Slf4j
    @RequiredArgsConstructor
    static class RedisFanout implements LiveFanout, MessageListener {

        static final String CHANNEL = "payops:live";

        private final StringRedisTemplate redis;
        private final ObjectMapper objectMapper;
        private final LiveConnections connections;

        @Override
        public void broadcast(long organizationId, String type, String json) {
            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("o", organizationId);
            envelope.put("t", type);
            envelope.put("d", json);
            try {
                redis.convertAndSend(CHANNEL, objectMapper.writeValueAsString(envelope));
            } catch (RuntimeException e) {
                // Live events are best-effort: the console also polls. Keep local streams working.
                log.warn("Redis publish failed, delivering live event {} locally only: {}", type, e.getMessage());
                connections.deliver(organizationId, type, json);
            }
        }

        @Override
        public void onMessage(Message message, byte[] pattern) {
            try {
                JsonNode envelope = objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
                connections.deliver(envelope.get("o").asLong(), envelope.get("t").asString(), envelope.get("d").asString());
            } catch (JacksonException | NullPointerException e) {
                log.warn("Ignoring malformed live event on {}", CHANNEL);
            }
        }
    }
}
