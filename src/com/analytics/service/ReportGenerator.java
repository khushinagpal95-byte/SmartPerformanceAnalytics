package com.analytics.service;

import com.analytics.model.ParentDetails;
import com.analytics.model.Student;
import com.analytics.util.ReportExporter;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Builds the TEXT of each report type from a snapshot of the data.
 * It only reads the lists it is given, so it can run on any thread (report consumer, executor, web thread).
 */
public class ReportGenerator {
    private final AnalyticsService analytics;
    private final ReportExporter exporter;
    private final PerformanceReportService performance;
    private final AttendanceAlertService alerts;

    public ReportGenerator(AnalyticsService analytics, ReportExporter exporter,
                           PerformanceReportService performance, AttendanceAlertService alerts) {
        this.analytics = analytics;
        this.exporter = exporter;
        this.performance = performance;
        this.alerts = alerts;
    }

    public String generate(ReportType type, List<Student> students, List<String> subjects) {
        List<Student> withMarks = students.stream().filter(Student::hasRecords).collect(Collectors.toList());
        switch (type) {
            case CLASS_REPORT:
                return withMarks.isEmpty() ? "No marks entered yet.\n" : exporter.buildClassReport(withMarks, subjects);
            case PERFORMANCE_SUMMARY:
                return withMarks.isEmpty() ? "No marks entered yet.\n"
                        : performance.buildSummaryText(withMarks, alerts.getThreshold());
            case ATTENDANCE_REPORT:
                return buildAttendanceReport(students);
            case LOW_ATTENDANCE_REPORT:
                return buildLowAttendanceReport(students);
            default:
                throw new IllegalArgumentException("Unknown report type: " + type);
        }
    }

    /** Average attendance of every student (this is the real percentage, not the attendance marks). */
    public String buildAttendanceReport(List<Student> students) {
        StringBuilder sb = new StringBuilder();
        String line = "-".repeat(72);
        sb.append("ATTENDANCE REPORT (required: ").append(alerts.getThreshold()).append("%)\n").append(line).append('\n');
        sb.append(String.format("%-10s %-22s %8s %10s  %s%n", "Roll No", "Name", "Subjects", "Average %", "Status"));
        sb.append(line).append('\n');
        for (Student s : students) {
            if (!s.hasRecords()) {
                sb.append(String.format("%-10s %-22s %8d %10s  %s%n", s.getRollNo(), s.getName(), 0, "-", "No data"));
                continue;
            }
            double avg = s.getAverageAttendance();
            sb.append(String.format(Locale.US, "%-10s %-22s %8d %9.1f%%  %s%n", s.getRollNo(), s.getName(),
                    s.getRecords().size(), avg, avg < alerts.getThreshold() ? "BELOW LIMIT" : "OK"));
        }
        return sb.toString();
    }

    /** The shortage list WITH parent contact details (this report is only created for logged-in teachers). */
    public String buildLowAttendanceReport(List<Student> students) {
        List<AttendanceAlert> list = alerts.findAlerts(students);
        StringBuilder sb = new StringBuilder();
        String line = "-".repeat(72);
        sb.append("LOW ATTENDANCE ALERTS (required: ").append(alerts.getThreshold()).append("%)\n").append(line).append('\n');
        if (list.isEmpty()) {
            sb.append("No student is below the required attendance.\n");
            return sb.toString();
        }
        for (AttendanceAlert a : list) {
            ParentDetails p = a.parent();
            sb.append(String.format(Locale.US, "%s (%s)  %s: %.1f%%  [%s, short by %.1f points]%n",
                    a.studentName(), a.rollNo(), a.subject(), a.attendance(), a.status(), a.shortage()));
            if (p != null) {
                sb.append(String.format("    Father: %s   Mother: %s   Phone: %s%s%n", p.getFatherName(),
                        p.getMotherName(), p.getParentPhone(),
                        p.hasAlternatePhone() ? "   Alternate: " + p.getAlternatePhone() : ""));
            } else {
                sb.append("    Parent details not entered yet.\n");
            }
        }
        sb.append(line).append('\n');
        sb.append(list.size()).append(" alert(s) for ").append(alerts.countStudents(list)).append(" student(s).\n");
        return sb.toString();
    }

    public AnalyticsService getAnalytics() {
        return analytics;
    }
}
