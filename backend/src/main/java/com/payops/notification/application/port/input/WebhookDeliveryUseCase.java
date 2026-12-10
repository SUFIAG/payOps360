package com.payops.notification.application.port.input;

/** Background delivery of due webhook deliveries. */
public interface WebhookDeliveryUseCase {

    int deliverDue();
}
