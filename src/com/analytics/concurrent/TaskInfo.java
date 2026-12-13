package com.analytics.concurrent;

import java.time.LocalDateTime;

/**
 * Information about ONE background task (what the monitoring page shows).
 * The task thread writes the fields and the web thread reads them, so the fields are "volatile":
 * a change made by one thread is immediately visible to the others.
 */
public class TaskInfo {
    private final String id;
    private final String type;          // e.g. "Attendance analysis", "Class report"
    private final String mechanism;     // "ExecutorService", "Producer-Consumer queue", "Scheduler"
    private final LocalDateTime submittedAt = LocalDateTime.now();

    private volatile TaskStatus status = TaskStatus.QUEUED;
    private volatile String threadName = "-";
    private volatile LocalDateTime startedAt;
    private volatile LocalDateTime finishedAt;
    private volatile String result = "";
    private volatile String outputFile;  // file name inside the reports folder, if the task wrote one

    public TaskInfo(String id, String type, String mechanism) {
        this.id = id;
        this.type = type;
        this.mechanism = mechanism;
    }

    public void markRunning() {
        threadName = Thread.currentThread().getName();
        startedAt = LocalDateTime.now();
        status = TaskStatus.RUNNING;
    }

    public void markCompleted(String resultText, String file) {
        result = resultText;
        outputFile = file;
        finishedAt = LocalDateTime.now();
        status = TaskStatus.COMPLETED;
    }

    public void markFailed(String message) {
        result = message;
        finishedAt = LocalDateTime.now();
        status = TaskStatus.FAILED;
    }

    public String getId() {
        return id;
    }

    public String getType() {
        return type;
    }

    public String getMechanism() {
        return mechanism;
    }

    public LocalDateTime getSubmittedAt() {
        return submittedAt;
    }

    public TaskStatus getStatus() {
        return status;
    }

    public String getThreadName() {
        return threadName;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public String getResult() {
        return result;
    }

    public String getOutputFile() {
        return outputFile;
    }

    public boolean isFinished() {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED;
    }

    /** Running time in milliseconds (so far, if the task is still running); -1 if it has not started. */
    public long getDurationMillis() {
        if (startedAt == null) {
            return -1;
        }
        LocalDateTime end = finishedAt != null ? finishedAt : LocalDateTime.now();
        return java.time.Duration.between(startedAt, end).toMillis();
    }
}
