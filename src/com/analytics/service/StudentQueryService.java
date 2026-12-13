package com.analytics.service;

import com.analytics.model.Grade;
import com.analytics.model.Student;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Filtering, sorting and analysing students with LAMBDAS, FUNCTIONAL INTERFACES and the STREAM API.
 *
 *   Predicate<T>  : T -> boolean       (is this student selected?)
 *   Function<T,R> : T -> R             (turn a student into text, a number ...)
 *   Consumer<T>   : T -> nothing       (do something with every student)
 *   Supplier<T>   : nothing -> T       (produce a value when it is needed)
 */
public class StudentQueryService {
    private final AnalyticsService analytics;

    public StudentQueryService(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    // ---------- Predicate: building filters ----------

    public Predicate<Student> nameOrRollContains(String text) {
        final String q = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        return s -> q.isEmpty() || s.getName().toLowerCase(Locale.ROOT).contains(q)
                || s.getRollNo().toLowerCase(Locale.ROOT).contains(q);
    }

    public Predicate<Student> minPercentage(double min) {
        return s -> s.hasRecords() && s.getPercentage() >= min;
    }

    public Predicate<Student> hasGrade(String label) {
        if (label == null || label.isBlank()) {
            return s -> true;
        }
        return s -> s.hasRecords() && analytics.gradeOf(s).getLabel().equalsIgnoreCase(label.trim());
    }

    // ---------- Comparator written as lambdas / method references ----------

    private final Map<String, Comparator<Student>> comparators = Map.of(
            "name", Comparator.comparing(Student::getName, String.CASE_INSENSITIVE_ORDER),   // method reference
            "roll", Comparator.comparing(Student::getRollNo),
            "attendance", (a, b) -> Double.compare(b.getAverageAttendance(), a.getAverageAttendance()), // lambda
            "percentage", (a, b) -> Double.compare(b.getPercentage(), a.getPercentage()));

    public Comparator<Student> comparatorFor(String key) {
        return comparators.getOrDefault(key == null ? "percentage" : key, comparators.get("percentage"));
    }

    // ---------- Stream pipeline: filter -> sorted -> skip -> limit -> collect ----------

    public List<Student> search(Collection<Student> students, Predicate<Student> filter,
                                Comparator<Student> order, int skip, int limit) {
        return students.stream()
                .filter(filter)
                .sorted(order)
                .skip(skip)                                   // used for paging
                .limit(limit)                                 // at most "limit" students
                .collect(Collectors.toList());
    }

    // ---------- the other stream operations, each in a tiny method ----------

    /** map + distinct + sorted: the different grades that appear in the class. */
    public List<String> distinctGrades(Collection<Student> students) {
        return students.stream()
                .filter(Student::hasRecords)
                .map(s -> analytics.gradeOf(s))               // Function<Student, Grade>
                .distinct()
                .sorted()                                      // enum order: O, A+, A, ...
                .map(Grade::getLabel)
                .collect(Collectors.toList());
    }

    /** count */
    public long countAtLeast(Collection<Student> students, double percentage) {
        return students.stream().filter(minPercentage(percentage)).count();
    }

    /** The same task with an old-style loop, to compare with the stream version above. */
    public long countAtLeastWithLoop(Collection<Student> students, double percentage) {
        long count = 0;
        for (Student s : students) {
            if (s.hasRecords() && s.getPercentage() >= percentage) {
                count++;
            }
        }
        return count;
    }

    /** max / min return Optional because the collection may be empty. */
    public Optional<Student> topper(Collection<Student> students) {
        return students.stream().filter(Student::hasRecords).max(Comparator.comparingDouble(Student::getPercentage));
    }

    public Optional<Student> lowest(Collection<Student> students) {
        return students.stream().filter(Student::hasRecords).min(Comparator.comparingDouble(Student::getPercentage));
    }

    /** findFirst */
    public Optional<Student> firstFailing(Collection<Student> students) {
        return students.stream().filter(Student::hasRecords).filter(s -> !analytics.gradeOf(s).isPass()).findFirst();
    }

    /** anyMatch */
    public boolean anyoneFailing(Collection<Student> students) {
        return students.stream().anyMatch(s -> s.hasRecords() && !analytics.gradeOf(s).isPass());
    }

    /** reduce: adds all percentages together starting from 0.0. */
    public double sumOfPercentages(Collection<Student> students) {
        return students.stream().filter(Student::hasRecords).map(Student::getPercentage).reduce(0.0, Double::sum);
    }

    // ---------- Consumer and Supplier ----------

    /** Consumer: do something with every selected student (print, add to a report ...). */
    public void forEachMatching(Collection<Student> students, Predicate<Student> filter, Consumer<Student> action) {
        students.stream().filter(filter).forEach(action);
    }

    /** Supplier: the fallback text is only created if the class is empty (lazy). */
    public String topperName(Collection<Student> students, Supplier<String> fallback) {
        return topper(students).map(Student::getName).orElseGet(fallback);
    }

    /** Function: one line of text per student. */
    public final Function<Student, String> summaryLine =
            s -> String.format(Locale.US, "%s - %s (%.1f%%)", s.getRollNo(), s.getName(), s.getPercentage());
}
