package com.payops.schedule.application.port.output;

import com.payops.schedule.domain.PaymentSchedule;

/** Tells operators about schedules that need attention (routed to the tenant's notification channels). */
public interface ScheduleAlertPort {

    void autoPaused(PaymentSchedule schedule);
}
