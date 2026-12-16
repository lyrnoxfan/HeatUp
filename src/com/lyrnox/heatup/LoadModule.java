package com.lyrnox.heatup;

/**
 * Common lifecycle contract for load modules. Implementations own their threads
 * and resources; StressEngine only orchestrates them.
 */
public interface LoadModule {
    String STATE_STOPPED = "stopped";
    String STATE_STARTING = "starting";
    String STATE_RUNNING = "running";
    String STATE_LIMIT = "limit";
    String STATE_UNAVAILABLE = "unavailable";
    String STATE_ERROR = "error";

    void start();

    void stop();

    boolean isRequested();

    boolean isRunning();

    String getName();

    String getState();

    String getError();

    String getSummary();
}
