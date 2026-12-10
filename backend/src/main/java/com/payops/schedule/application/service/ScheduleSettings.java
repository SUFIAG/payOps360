package com.payops.schedule.application.service;

/**
 * @param maxConsecutiveFailures failed runs in a row after which a schedule pauses itself
 * @param batchSize              schedules processed per runner poll at most
 * @param maxCatchUp             missed occurrences examined per schedule when catching up
 */
public record ScheduleSettings(int maxConsecutiveFailures, int batchSize, int maxCatchUp) {

    public ScheduleSettings {
        maxConsecutiveFailures = Math.max(1, maxConsecutiveFailures);
        batchSize = Math.max(1, batchSize);
        maxCatchUp = Math.max(1, maxCatchUp);
    }
}
