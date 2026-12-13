package com.analytics.service;

import com.analytics.model.Student;

import java.util.Collection;
import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Group-wise reports using Collectors:
 * toList, toSet, joining, groupingBy, partitioningBy, counting, summarizingDouble (and mapping, maxBy, minBy).
 */
public class PerformanceReportService {
    private final AnalyticsService analytics;

    public PerformanceReportService(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    /** One student's result in one subject (a record = a tiny immutable data class). */
    public record SubjectScore(String rollNo, String name, String subject, double total, double attendance) {
    }

    /** flatMap: every student has many subject records; we want one flat list of all of them. */
    public List<SubjectScore> flatten(Collection<Student> students) {
        return students.stream()
                .flatMap(s -> s.getRecords().stream()
                        .map(r -> new SubjectScore(s.getRollNo(), s.getName(), r.getSubject(),
                                r.getTotal(), r.getAttendancePercent())))
                .collect(Collectors.toList());                                  // Collectors.toList()
    }

    public Set<String> subjectsInUse(Collection<Student> students) {
        return flatten(students).stream().map(SubjectScore::subject)
                .collect(Collectors.toSet());                                   // Collectors.toSet()
    }

    /** Subject -> "Asha Rao, Bhavya Singh" (groupingBy + mapping + joining). */
    public Map<String, String> studentNamesBySubject(Collection<Student> students) {
        return flatten(students).stream().collect(Collectors.groupingBy(
                SubjectScore::subject, TreeMap::new,
                Collectors.mapping(SubjectScore::name, Collectors.joining(", "))));  // Collectors.joining()
    }

    /** Subject -> count, average, min, max of the totals (groupingBy + summarizingDouble). */
    public Map<String, DoubleSummaryStatistics> statsBySubject(Collection<Student> students) {
        return flatten(students).stream().collect(Collectors.groupingBy(
                SubjectScore::subject, TreeMap::new, Collectors.summarizingDouble(SubjectScore::total)));
    }

    /** true -> number of students who passed, false -> number who failed (partitioningBy + counting). */
    public Map<Boolean, Long> passFailCount(Collection<Student> students) {
        return students.stream().filter(Student::hasRecords).collect(
                Collectors.partitioningBy(s -> analytics.gradeOf(s).isPass(), Collectors.counting()));
    }

    /** The students themselves, split into passed / failed (partitioningBy without a downstream collector). */
    public Map<Boolean, List<Student>> passFailStudents(Collection<Student> students) {
        return students.stream().filter(Student::hasRecords)
                .collect(Collectors.partitioningBy(s -> analytics.gradeOf(s).isPass()));
    }

    /** Attendance group -> number of (student, subject) records in that group. */
    public Map<String, Long> attendanceBands(Collection<Student> students, double required) {
        return flatten(students).stream().collect(Collectors.groupingBy(
                score -> bandOf(score.attendance(), required), TreeMap::new, Collectors.counting()));
    }

    private String bandOf(double attendance, double required) {
        if (attendance < required) {
            return "1 Below " + trim(required) + "%";
        }
        return attendance < 90 ? "2 " + trim(required) + "% - 89%" : "3 90% and above";
    }

    /** Subject -> best score (groupingBy + maxBy). */
    public Map<String, Optional<SubjectScore>> highestBySubject(Collection<Student> students) {
        return flatten(students).stream().collect(Collectors.groupingBy(SubjectScore::subject, TreeMap::new,
                Collectors.maxBy(java.util.Comparator.comparingDouble(SubjectScore::total))));
    }

    /** Subject -> lowest score (groupingBy + minBy). */
    public Map<String, Optional<SubjectScore>> lowestBySubject(Collection<Student> students) {
        return flatten(students).stream().collect(Collectors.groupingBy(SubjectScore::subject, TreeMap::new,
                Collectors.minBy(java.util.Comparator.comparingDouble(SubjectScore::total))));
    }

    /** Grade label -> how many students (groupingBy + counting). */
    public Map<String, Long> studentsPerGrade(Collection<Student> students) {
        return students.stream().filter(Student::hasRecords).collect(Collectors.groupingBy(
                s -> analytics.gradeOf(s).getLabel(), TreeMap::new, Collectors.counting()));
    }

    /** Names of the students sorted by percentage, as one comma separated text (joining). */
    public String rankedNames(Collection<Student> students) {
        return students.stream().filter(Student::hasRecords)
                .sorted((a, b) -> Double.compare(b.getPercentage(), a.getPercentage()))
                .map(Student::getName).collect(Collectors.joining(", "));
    }

    /** The complete text of the "Performance summary" report. */
    public String buildSummaryText(Collection<Student> students, double required) {
        StringBuilder sb = new StringBuilder();
        String line = "-".repeat(72);
        sb.append("PERFORMANCE SUMMARY REPORT\n").append(line).append('\n');

        Map<Boolean, Long> pf = passFailCount(students);
        sb.append(String.format("Passed: %d   Failed: %d%n%n", pf.get(true), pf.get(false)));

        sb.append("Subject-wise statistics (total out of 100)\n");
        sb.append(String.format("%-20s %5s %8s %8s %8s%n", "Subject", "N", "Average", "Highest", "Lowest"));
        statsBySubject(students).forEach((subject, st) -> sb.append(String.format(Locale.US,
                "%-20s %5d %8.2f %8.2f %8.2f%n", subject, st.getCount(), st.getAverage(), st.getMax(), st.getMin())));

        sb.append("\nStudents in each subject\n");
        studentNamesBySubject(students).forEach((subject, names) ->
                sb.append(String.format("%-20s %s%n", subject, names)));

        sb.append("\nStudents per grade\n");
        studentsPerGrade(students).forEach((grade, n) -> sb.append(String.format("%-4s %d%n", grade, n)));

        sb.append("\nAttendance groups (student-subject records)\n");
        attendanceBands(students, required).forEach((band, n) ->
                sb.append(String.format("%-22s %d%n", band.substring(2), n)));

        sb.append("\nHighest / lowest score per subject\n");
        highestBySubject(students).forEach((subject, best) -> {
            SubjectScore low = lowestBySubject(students).get(subject).orElse(null);
            sb.append(String.format(Locale.US, "%-20s high: %s (%.2f)   low: %s (%.2f)%n", subject,
                    best.map(SubjectScore::name).orElse("-"), best.map(SubjectScore::total).orElse(0.0),
                    low == null ? "-" : low.name(), low == null ? 0.0 : low.total()));
        });
        sb.append("\nRanking: ").append(rankedNames(students)).append('\n');
        return sb.toString();
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
