package com.payops.notification.adapter.input.scheduler;

import com.payops.notification.application.port.input.WebhookDeliveryUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class MerchantWebhookJob {

    private final WebhookDeliveryUseCase delivery;

    @Scheduled(fixedDelayString = "${payops.webhooks.poll-interval:PT5S}", initialDelayString = "PT20S")
    @SchedulerLock(name = "merchant-webhooks", lockAtMostFor = "PT5M")
    void deliver() {
        int processed = delivery.deliverDue();
        if (processed > 0) {
            log.debug("Processed {} webhook deliveries", processed);
        }
    }
}
