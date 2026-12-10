package com.payops.schedule.adapter.output.bridge;

import com.payops.alert.application.port.input.RaiseAlertUseCase;
import com.payops.alert.domain.AlertSource;
import com.payops.alert.domain.AlertType;
import com.payops.schedule.application.port.output.ScheduleAlertPort;
import com.payops.schedule.domain.PaymentSchedule;
import com.payops.shared.domain.Severity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Raises an alert for an auto-paused schedule. Alerts publish ALERT_RAISED operational events,
 * which the notification module routes to the tenant's channels (Slack, e-mail, ...).
 */
@Component
@RequiredArgsConstructor
class ScheduleAlertAdapter implements ScheduleAlertPort {

    private final RaiseAlertUseCase alerts;

    @Override
    public void autoPaused(PaymentSchedule s) {
        alerts.raise(new RaiseAlertUseCase.RaiseAlertCommand(s.organizationId(), AlertType.FAILURE_CLUSTER,
                Severity.HIGH, AlertSource.RULE,
                "Scheduled payment \"" + s.name() + "\" paused after repeated failures",
                s.pauseReason() + " Fix the cause, then resume the schedule under Schedules (#" + s.id() + ").",
                null, null, BigDecimal.valueOf(s.consecutiveFailures()), null, "schedule-paused:" + s.id()));
    }
}
