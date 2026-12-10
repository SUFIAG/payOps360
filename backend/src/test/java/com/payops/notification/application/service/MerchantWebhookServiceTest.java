package com.payops.notification.application.service;

import com.payops.notification.application.port.output.MerchantWebhookRepository;
import com.payops.notification.application.port.output.MerchantWebhookTransport;
import com.payops.notification.domain.WebhookDelivery;
import com.payops.notification.domain.WebhookEndpoint;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MerchantWebhookServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
    private final MerchantWebhookRepository repository = mock(MerchantWebhookRepository.class);
    private final MerchantWebhookTransport transport = mock(MerchantWebhookTransport.class);
    private final MerchantWebhookService service = new MerchantWebhookService(repository, transport,
            new ChannelDeliverySettings(50, false, "https://console"), Clock.fixed(NOW, ZoneOffset.UTC));
    private final WebhookEndpoint endpoint = new WebhookEndpoint(7L, UUID.randomUUID(), 1, "https://merchant.test/h",
            null, List.of("payment.created"), "whsec_test", true, NOW, NOW);

    private WebhookDelivery delivery(int attempts) {
        return new WebhookDelivery(3, UUID.randomUUID(), 1, 7, endpoint.publicId(), UUID.randomUUID(),
                "payment.created", "PAY-1", "{\"id\":\"x\"}", NOW, "PENDING", attempts, NOW, null, null, NOW, null);
    }

    @Test
    void signsBodyAndMarksDeliveredOn2xx() {
        WebhookDelivery d = delivery(0);
        when(repository.dueDeliveries(any(), eq(50))).thenReturn(List.of(d));
        when(repository.endpointById(7)).thenReturn(Optional.of(endpoint));
        Map<String, String> sent = new HashMap<>();
        when(transport.post(eq(endpoint.url()), eq(d.payload()), anyMap())).thenAnswer(inv -> {
            sent.putAll(inv.getArgument(2));
            return 204;
        });

        assertThat(service.deliverDue()).isEqualTo(1);

        long ts = NOW.getEpochSecond();
        assertThat(sent.get("X-PayOps-Signature"))
                .isEqualTo("t=" + ts + ",v1=" + MerchantWebhookService.sign("whsec_test", ts + "." + d.payload()));
        assertThat(sent.get("X-PayOps-Event-Id")).isEqualTo(d.eventId().toString());
        verify(repository).markDelivered(3, 204, NOW);
    }

    @Test
    void retriesWithBackoffThenGivesUp() {
        when(repository.endpointById(7)).thenReturn(Optional.of(endpoint));
        when(transport.post(anyString(), anyString(), anyMap())).thenReturn(500);

        when(repository.dueDeliveries(any(), eq(50))).thenReturn(List.of(delivery(0)));
        service.deliverDue();
        verify(repository).markFailed(3, 500, "HTTP 500", NOW.plus(Duration.ofMinutes(1)), false);

        when(repository.dueDeliveries(any(), eq(50))).thenReturn(List.of(delivery(WebhookEndpoint.MAX_ATTEMPTS - 1)));
        service.deliverDue();
        verify(repository).markFailed(eq(3L), eq(500), eq("HTTP 500"), any(), eq(true));
    }

    @Test
    void networkErrorIsRecordedAndNoEventIsWrittenWithoutSubscribers() {
        when(repository.endpointById(7)).thenReturn(Optional.of(endpoint));
        when(repository.dueDeliveries(any(), eq(50))).thenReturn(List.of(delivery(1)));
        when(transport.post(anyString(), anyString(), anyMap()))
                .thenThrow(new IllegalArgumentException("Target resolves to a private, local or reserved address"));
        service.deliverDue();
        verify(repository).markFailed(eq(3L), eq(null), org.mockito.ArgumentMatchers.contains("private"),
                eq(NOW.plus(Duration.ofMinutes(5))), eq(false));

        when(repository.anySubscriber(1, "payment.created")).thenReturn(false);
        service.publish(1, "payment.created", "PAY-1", Map.of());
        verify(repository, never()).recordEvent(any(Long.class), any(), any(), any(), any(), any());
    }
}
