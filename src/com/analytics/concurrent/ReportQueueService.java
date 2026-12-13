package com.analytics.concurrent;

import com.analytics.io.TextFiles;
import com.analytics.model.Student;
import com.analytics.service.ReportGenerator;
import com.analytics.service.ReportType;
import com.analytics.service.StudentManager;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * PRODUCER-CONSUMER report processing.
 *
 *   PRODUCER : the web request thread. submit() creates a ReportJob and puts it into the BoundedBuffer.
 *   BUFFER   : the shared queue (waits when full / empty, see BoundedBuffer).
 *   CONSUMER : worker threads started here. Each one loops: take() a job, build the report from a snapshot
 *              of the data, write the file into the reports folder, update the task status.
 *
 * The producer returns immediately, so the dashboard never freezes while a report is being built.
 */
public class ReportQueueService {

    /** One request waiting in the buffer. */
    private static final class ReportJob {
        final ReportType type;
        final TaskInfo info;

        ReportJob(ReportType type, TaskInfo info) {
            this.type = type;
            this.info = info;
        }
    }

    private final StudentManager manager;
    private final ReportGenerator generator;
    private final TaskMonitor monitor;
    private final Path reportFolder;
    private final BoundedBuffer<ReportJob> buffer;
    private final List<Thread> consumers = new ArrayList<>();
    private final long demoDelayMillis;

    public ReportQueueService(StudentManager manager, ReportGenerator generator, TaskMonitor monitor,
                              Path reportFolder, int capacity, int consumerCount, long demoDelayMillis) {
        this.manager = manager;
        this.generator = generator;
        this.monitor = monitor;
        this.reportFolder = reportFolder;
        this.buffer = new BoundedBuffer<>(capacity);
        this.demoDelayMillis = demoDelayMillis;
        for (int i = 1; i <= consumerCount; i++) {
            Thread t = new Thread(this::consumeLoop, "report-consumer-" + i);
            t.setDaemon(true);   // a daemon thread never keeps the program alive when main/web server stops
            consumers.add(t);
            t.start();
        }
    }

    /**
     * Producer method. Returns the TaskInfo, or null if the queue stayed full for 2 seconds
     * (the dashboard then tells the teacher to try again).
     */
    public TaskInfo submit(ReportType type) throws InterruptedException {
        TaskInfo info = monitor.register(type.getLabel(), "Producer-Consumer queue");
        boolean accepted = buffer.offer(new ReportJob(type, info), 2000);
        if (!accepted) {
            info.markFailed("Queue is full - try again in a moment.");
            return null;
        }
        return info;
    }

    /** Consumer thread body. */
    private void consumeLoop() {
        try {
            ReportJob job;
            while ((job = buffer.take()) != null) {      // null = buffer closed and empty -> thread ends
                process(job);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();          // restore the flag and let the thread finish
        }
    }

    private void process(ReportJob job) throws InterruptedException {
        job.info.markRunning();
        try {
            if (demoDelayMillis > 0) {
                Thread.sleep(demoDelayMillis);           // makes the queue visible on the dashboard during demos
            }
            List<Student> snapshot = manager.snapshotStudents();
            List<String> subjects = manager.getAllSubjects();
            String text = generator.generate(job.type, snapshot, subjects);
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
            String fileName = job.type.getFilePrefix() + "_" + stamp + ".txt";
            Path file = reportFolder.resolve(fileName);
            TextFiles.writeBytes(file, text);
            job.info.markCompleted(text.split("\n").length + " lines written", fileName);
        } catch (IOException | RuntimeException e) {
            job.info.markFailed("Could not create the report: " + e.getMessage());
        }
    }

    public int getQueueSize() {
        return buffer.size();
    }

    public int getCapacity() {
        return buffer.getCapacity();
    }

    public long getProduced() {
        return buffer.getTotalPut();
    }

    public long getConsumed() {
        return buffer.getTotalTaken();
    }

    public int getConsumerCount() {
        return consumers.size();
    }

    /** Stops accepting jobs, lets the consumers finish what is queued, waits up to 3 seconds. */
    public void shutdown() {
        buffer.close();
        for (Thread t : consumers) {
            try {
                t.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
