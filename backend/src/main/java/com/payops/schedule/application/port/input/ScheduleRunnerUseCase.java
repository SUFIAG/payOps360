package com.payops.schedule.application.port.input;

/** Executes due schedules. Invoked by the scheduler; safe to run on several instances at once. */
public interface ScheduleRunnerUseCase {

    /** @return the number of schedules processed */
    int runDue();
}
