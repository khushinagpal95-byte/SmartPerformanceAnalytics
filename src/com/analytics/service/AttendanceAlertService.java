package com.analytics.service;

import com.analytics.model.Student;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Finds students whose attendance in a subject is below the required percentage.
 * IMPORTANT: it uses the real attendance PERCENTAGE stored for the subject (0-100),
 * never the "attendance marks out of 10" that are part of the subject total.
 */
public class AttendanceAlertService {
    private final AttendanceSettings settings;

    public AttendanceAlertService(AttendanceSettings settings) {
        this.settings = settings;
    }

    public double getThreshold() {
        return settings.getThreshold();
    }

    /** Stream pipeline: students -> their subject records -> keep the low ones -> alert objects -> sorted list. */
    public List<AttendanceAlert> findAlerts(Collection<Student> students) {
        final double required = settings.getThreshold();
        return students.stream()
                .flatMap(s -> s.getRecords().stream()
                        .filter(r -> r.getAttendancePercent() < required)          // lambda used as a Predicate
                        .map(r -> new AttendanceAlert(s.getRollNo(), s.getName(), r.getSubject(),
                                r.getAttendancePercent(), required, s.getParentDetails())))
                .sorted(Comparator.comparingDouble(AttendanceAlert::attendance)    // lowest attendance first
                        .thenComparing(AttendanceAlert::studentName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(AttendanceAlert::subject))
                .collect(Collectors.toList());
    }

    /**
     * Search / filter the alerts: text matches student name, roll number or father's / mother's name;
     * subject (if not empty) must match exactly.
     */
    public List<AttendanceAlert> filter(List<AttendanceAlert> alerts, String text, String subject) {
        final String q = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        Predicate<AttendanceAlert> matchesText = a -> q.isEmpty()
                || a.studentName().toLowerCase(Locale.ROOT).contains(q)
                || a.rollNo().toLowerCase(Locale.ROOT).contains(q)
                || (a.parent() != null && (a.parent().getFatherName().toLowerCase(Locale.ROOT).contains(q)
                        || a.parent().getMotherName().toLowerCase(Locale.ROOT).contains(q)));
        Predicate<AttendanceAlert> matchesSubject = a -> subject == null || subject.isBlank()
                || a.subject().equalsIgnoreCase(subject.trim());
        return alerts.stream().filter(matchesText.and(matchesSubject)).collect(Collectors.toList());
    }

    /** How many different students have at least one alert. */
    public long countStudents(List<AttendanceAlert> alerts) {
        return alerts.stream().map(AttendanceAlert::rollNo).distinct().count();
    }
}
