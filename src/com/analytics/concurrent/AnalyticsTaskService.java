package com.analytics.concurrent;

import com.analytics.io.TextFiles;
import com.analytics.model.Student;
import com.analytics.service.AttendanceAlert;
import com.analytics.service.AttendanceAlertService;
import com.analytics.service.PerformanceReportService;
import com.analytics.service.ReportGenerator;
import com.analytics.service.ReportType;
import com.analytics.service.StudentManager;
import com.analytics.service.AnalyticsService;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Background analytics with the java.util.concurrent utilities:
 *
 *   ExecutorService (fixed thread pool)  : a few worker threads are created ONCE and reused for many tasks
 *   Runnable                             : a task that returns nothing (report generation)
 *   Callable<V>                          : a task that RETURNS a value (attendance / performance calculation)
 *   Future<V>                            : a receipt for the result; get() waits until the task is finished
 *   ScheduledExecutorService             : runs a task after a delay or again and again (automatic attendance scan)
 *   shutdown() + awaitTermination()      : stop accepting tasks, wait for the running ones, then force-stop
 *
 * Every task works on a SNAPSHOT copy of the data (manager.snapshotStudents()), never on the live objects.
 */
public class AnalyticsTaskService {
    /** Result of the attendance analysis task. */
    public record AttendanceSummary(int studentsChecked, int studentsBelowLimit, int alertCount, double averageAttendance) {
    }

    /** Result of the performance calculation task. */
    public record PerformanceSummary(int studentsWithMarks, double classAverage, double passPercentage,
                                     String topper, double highest, double lowest) {
    }

    private final StudentManager manager;
    private final AnalyticsService analytics;
    private final AttendanceAlertService alertService;
    private final PerformanceReportService performanceService;
    private final ReportGenerator generator;
    private final TaskMonitor monitor;
    private final Path reportFolder;

    private final ExecutorService pool;
    private final ScheduledExecutorService scheduler;
    private ScheduledFuture<?> scheduledScan;          // guarded by "this"
    private volatile int scheduledPeriodSeconds = 0;
    private final AtomicInteger scheduledRuns = new AtomicInteger();

    public AnalyticsTaskService(StudentManager manager, AnalyticsService analytics, AttendanceAlertService alertService,
                                PerformanceReportService performanceService, ReportGenerator generator,
                                TaskMonitor monitor, Path reportFolder, int poolSize) {
        this.manager = manager;
        this.analytics = analytics;
        this.alertService = alertService;
        this.performanceService = performanceService;
        this.generator = generator;
        this.monitor = monitor;
        this.reportFolder = reportFolder;
        this.pool = Executors.newFixedThreadPool(poolSize, namedDaemonThreads("analytics-worker-"));
        this.scheduler = Executors.newScheduledThreadPool(1, namedDaemonThreads("analytics-scheduler-"));
    }

    private static ThreadFactory namedDaemonThreads(String prefix) {
        AtomicInteger n = new AtomicInteger(1);
        return runnable -> {
            Thread t = new Thread(runnable, prefix + n.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
    }

    // ================= Callable tasks (return a value) =================

    /** Callable<AttendanceSummary>: count students below the limit. */
    public Callable<AttendanceSummary> attendanceAnalysisTask() {
        return () -> {
            List<Student> students = manager.snapshotStudents();
            List<AttendanceAlert> alerts = alertService.findAlerts(students);
            double avg = students.stream().filter(Student::hasRecords)
                    .mapToDouble(Student::getAverageAttendance).average().orElse(0.0);
            int checked = (int) students.stream().filter(Student::hasRecords).count();
            return new AttendanceSummary(checked, (int) alertService.countStudents(alerts), alerts.size(), avg);
        };
    }

    /** Callable<PerformanceSummary>: class average, pass %, topper, highest and lowest percentage. */
    public Callable<PerformanceSummary> performanceCalculationTask() {
        return () -> {
            List<Student> students = manager.snapshotStudents();
            List<Student> withMarks = students.stream().filter(Student::hasRecords).toList();
            DoubleSummaryStatistics stats = withMarks.stream().mapToDouble(Student::getPercentage).summaryStatistics();
            String topper = withMarks.stream().max(java.util.Comparator.comparingDouble(Student::getPercentage))
                    .map(Student::getName).orElse("-");
            return new PerformanceSummary(withMarks.size(), analytics.classAverage(withMarks),
                    analytics.passPercentage(withMarks), topper,
                    withMarks.isEmpty() ? 0 : stats.getMax(), withMarks.isEmpty() ? 0 : stats.getMin());
        };
    }

    /** Wraps a Callable so that its progress is visible on the dashboard, then submits it to the pool. */
    private <V> Future<V> submitTracked(String type, Callable<V> work, java.util.function.Function<V, String> describe) {
        TaskInfo info = monitor.register(type, "ExecutorService");
        return pool.submit(() -> {
            info.markRunning();
            try {
                V result = work.call();
                info.markCompleted(describe.apply(result), null);
                return result;
            } catch (Exception e) {
                info.markFailed(e.getClass().getSimpleName() + ": " + e.getMessage());
                throw e;
            }
        });
    }

    /** Submits the attendance analysis and returns the Future immediately (the result comes later). */
    public Future<AttendanceSummary> submitAttendanceAnalysis() {
        return submitTracked("Attendance analysis", attendanceAnalysisTask(), r -> String.format(java.util.Locale.US,
                "%d of %d students below limit, %d alert(s), average attendance %.1f%%",
                r.studentsBelowLimit(), r.studentsChecked(), r.alertCount(), r.averageAttendance()));
    }

    public Future<PerformanceSummary> submitPerformanceCalculation() {
        return submitTracked("Performance calculation", performanceCalculationTask(), r -> String.format(java.util.Locale.US,
                "class average %.1f%%, pass %.1f%%, topper %s", r.classAverage(), r.passPercentage(), r.topper()));
    }

    // ================= Runnable task (returns nothing) =================

    /** Runnable: builds a report and writes it to the reports folder. Used for reports that are NOT queued. */
    public void submitReportGeneration(ReportType type) {
        TaskInfo info = monitor.register(type.getLabel(), "ExecutorService");
        Runnable job = () -> {
            info.markRunning();
            try {
                String text = generator.generate(type, manager.snapshotStudents(), manager.getAllSubjects());
                String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
                String fileName = type.getFilePrefix() + "_" + stamp + ".txt";
                TextFiles.writeBytes(reportFolder.resolve(fileName), text);
                info.markCompleted("report written", fileName);
            } catch (IOException | RuntimeException e) {
                info.markFailed(e.getMessage());
            }
        };
        pool.execute(job);
    }

    // ================= Future.get(): run three calculations in PARALLEL and wait =================

    /** The numbers shown on the "Performance Analytics" page. */
    public record ParallelResult(AttendanceSummary attendance, PerformanceSummary performance,
                                 Map<Boolean, Long> passFail) {
    }

    /**
     * Submits three Callables at the same time to the pool, then waits for each result with Future.get(timeout).
     * While the pool works on them, this thread simply waits (blocks) in get().
     */
    public ParallelResult runParallelAnalytics() throws InterruptedException, ExecutionException, TimeoutException {
        Callable<Map<Boolean, Long>> passFailTask =
                () -> performanceService.passFailCount(manager.snapshotStudents());
        Future<AttendanceSummary> f1 = pool.submit(attendanceAnalysisTask());
        Future<PerformanceSummary> f2 = pool.submit(performanceCalculationTask());
        Future<Map<Boolean, Long>> f3 = pool.submit(passFailTask);
        return new ParallelResult(f1.get(5, TimeUnit.SECONDS), f2.get(5, TimeUnit.SECONDS), f3.get(5, TimeUnit.SECONDS));
    }

    // ================= ScheduledExecutorService =================

    /** Starts (or restarts) an automatic attendance scan every periodSeconds seconds. */
    public synchronized void startScheduledScan(int periodSeconds) {
        if (periodSeconds < 5 || periodSeconds > 3600) {
            throw new IllegalArgumentException("Scan interval must be between 5 and 3600 seconds.");
        }
        stopScheduledScan();
        scheduledPeriodSeconds = periodSeconds;
        Runnable scan = () -> {
            TaskInfo info = monitor.register("Scheduled attendance scan", "ScheduledExecutorService");
            info.markRunning();
            try {
                AttendanceSummary r = attendanceAnalysisTask().call();
                scheduledRuns.incrementAndGet();
                info.markCompleted(r.studentsBelowLimit() + " student(s) below limit, " + r.alertCount() + " alert(s)", null);
            } catch (Exception e) {
                info.markFailed(e.getMessage());   // an exception must not escape: it would cancel all later runs
            }
        };
        scheduledScan = scheduler.scheduleAtFixedRate(scan, periodSeconds, periodSeconds, TimeUnit.SECONDS);
    }

    /** Runs ONE attendance scan after a delay (schedule(), not scheduleAtFixedRate()). */
    public ScheduledFuture<AttendanceSummary> scheduleOneScan(long delayMillis) {
        TaskInfo info = monitor.register("Delayed attendance scan", "ScheduledExecutorService");
        return scheduler.schedule(() -> {
            info.markRunning();
            try {
                AttendanceSummary r = attendanceAnalysisTask().call();
                info.markCompleted(r.studentsBelowLimit() + " student(s) below limit", null);
                return r;
            } catch (Exception e) {
                info.markFailed(e.getMessage());
                throw e;
            }
        }, delayMillis, TimeUnit.MILLISECONDS);
    }

    public synchronized void stopScheduledScan() {
        if (scheduledScan != null) {
            scheduledScan.cancel(false);
            scheduledScan = null;
        }
        scheduledPeriodSeconds = 0;
    }

    public int getScheduledPeriodSeconds() {
        return scheduledPeriodSeconds;
    }

    public int getScheduledRuns() {
        return scheduledRuns.get();
    }

    // ================= pool information & shutdown =================

    public int getActiveThreads() {
        return pool instanceof ThreadPoolExecutor ? ((ThreadPoolExecutor) pool).getActiveCount() : 0;
    }

    public long getCompletedTasks() {
        return pool instanceof ThreadPoolExecutor ? ((ThreadPoolExecutor) pool).getCompletedTaskCount() : 0;
    }

    public int getPoolSize() {
        return pool instanceof ThreadPoolExecutor ? ((ThreadPoolExecutor) pool).getMaximumPoolSize() : 0;
    }

    /**
     * Proper shutdown: shutdown() = accept no new tasks, let the running ones finish;
     * awaitTermination() = wait (up to 5 s); shutdownNow() = interrupt whatever is still running.
     */
    public void shutdown() {
        stopScheduledScan();
        List<ExecutorService> services = new ArrayList<>(List.of(pool, scheduler));
        for (ExecutorService service : services) {
            service.shutdown();
        }
        for (ExecutorService service : services) {
            try {
                if (!service.awaitTermination(5, TimeUnit.SECONDS)) {
                    service.shutdownNow();
                }
            } catch (InterruptedException e) {
                service.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    public boolean isShutdown() {
        return pool.isShutdown();
    }

    /** Used by the API to avoid RejectedExecutionException messages: true while tasks can still be submitted. */
    public boolean isAccepting() {
        return !pool.isShutdown();
    }
}
