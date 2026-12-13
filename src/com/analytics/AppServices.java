package com.analytics;

import com.analytics.concurrent.AnalyticsTaskService;
import com.analytics.concurrent.ReportQueueService;
import com.analytics.concurrent.TaskMonitor;
import com.analytics.io.MarksTokenImporter;
import com.analytics.io.StudentCsvService;
import com.analytics.security.AuthService;
import com.analytics.service.AnalyticsService;
import com.analytics.service.AttendanceAlertService;
import com.analytics.service.AttendanceSettings;
import com.analytics.service.PerformanceReportService;
import com.analytics.service.ReportGenerator;
import com.analytics.service.StudentManager;
import com.analytics.service.StudentQueryService;
import com.analytics.storage.DataStore;
import com.analytics.util.ReportExporter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Creates and connects all the objects of the application in one place (the "wiring").
 * The web layer receives ONE AppServices object instead of a long list of parameters.
 */
public class AppServices {
    public final StudentManager manager;
    public final AnalyticsService analytics;
    public final ReportExporter exporter;
    public final DataStore store;

    public final AttendanceSettings settings;
    public final AttendanceAlertService alerts;
    public final PerformanceReportService performance;
    public final StudentQueryService query;
    public final ReportGenerator generator;
    public final StudentCsvService csv = new StudentCsvService();
    public final MarksTokenImporter marksImporter = new MarksTokenImporter();

    public final AuthService auth;
    public final TaskMonitor monitor = new TaskMonitor();
    public final ReportQueueService reportQueue;
    public final AnalyticsTaskService tasks;
    public final Path reportFolder;

    public AppServices(StudentManager manager, AnalyticsService analytics, ReportExporter exporter, DataStore store,
                       AuthService auth, AttendanceSettings settings, Path reportFolder, long demoDelayMillis) {
        this.manager = manager;
        this.analytics = analytics;
        this.exporter = exporter;
        this.store = store;
        this.auth = auth;
        this.settings = settings;
        this.reportFolder = reportFolder;
        this.analytics.setAttendanceLimit(settings.getThreshold());

        this.alerts = new AttendanceAlertService(settings);
        this.performance = new PerformanceReportService(analytics);
        this.query = new StudentQueryService(analytics);
        this.generator = new ReportGenerator(analytics, exporter, performance, alerts);
        this.reportQueue = new ReportQueueService(manager, generator, monitor, reportFolder, 5, 2, demoDelayMillis);
        this.tasks = new AnalyticsTaskService(manager, analytics, alerts, performance, generator,
                monitor, reportFolder, 3);
    }

    /**
     * Simple version used by the old 6-argument WebServer.start(...) and by tests: nothing is written to the
     * project folders (settings stay in memory, reports go to a temporary folder).
     */
    public static AppServices lightweight(StudentManager manager, AnalyticsService analytics,
                                          ReportExporter exporter, DataStore store) throws IOException {
        return new AppServices(manager, analytics, exporter, store,
                new AuthService(AuthService.DEFAULT_TEACHER_PASSWORD, AuthService.DEFAULT_ADMIN_PASSWORD),
                AttendanceSettings.inMemory(AttendanceSettings.DEFAULT_THRESHOLD),
                Files.createTempDirectory("analytics-reports"), 0);
    }

    /** Stops the background threads in an orderly way (called when the program ends). */
    public void shutdown() {
        reportQueue.shutdown();
        tasks.shutdown();
    }
}
