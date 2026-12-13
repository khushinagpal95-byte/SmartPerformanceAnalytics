package com.analytics.web;

import com.analytics.AppServices;
import com.analytics.concurrent.AnalyticsTaskService;
import com.analytics.concurrent.TaskInfo;
import com.analytics.concurrent.TaskStatus;
import com.analytics.dao.DatabaseInspector;
import com.analytics.exception.DataStorageException;
import com.analytics.exception.DuplicateStudentException;
import com.analytics.exception.StudentNotFoundException;
import com.analytics.io.ImportResult;
import com.analytics.io.StudentCsvService;
import com.analytics.io.TextFiles;
import com.analytics.model.ParentDetails;
import com.analytics.model.Student;
import com.analytics.model.SubjectRecord;
import com.analytics.security.AuthService;
import com.analytics.service.AttendanceAlert;
import com.analytics.service.PerformanceReportService;
import com.analytics.service.ReportType;
import com.analytics.storage.JdbcDataStore;
import com.analytics.util.Validator;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * The API of the new features (login, parent details, low attendance alerts, analytics, background tasks,
 * import / export). ApiHandler asks this class first; if the address is not one of ours it returns false and
 * ApiHandler continues with the original addresses, which are unchanged.
 *
 * SECURITY RULE: everything that shows or changes parent contact details, creates files or imports data
 * needs a logged-in teacher/admin (cookie SPA_SESSION). Without it the answer is 401.
 */
public class FeatureApi {
    static final String COOKIE = "SPA_SESSION";
    private static final long MAX_IMPORT_CHARS = 1_000_000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final AppServices app;

    public FeatureApi(AppServices app) {
        this.app = app;
    }

    // ================= routing =================

    /** Returns true if the request was answered here. */
    public boolean route(HttpExchange ex, String route, Map<String, String> p)
            throws IOException, StudentNotFoundException, DuplicateStudentException, DataStorageException {
        switch (route) {
            // ---- login ----
            case "POST /api/login":                 login(ex, p); return true;
            case "POST /api/logout":                logout(ex); return true;
            case "GET /api/session":                session(ex); return true;
            // ---- settings ----
            case "GET /api/settings":               HttpUtil.sendJson(ex, 200, settingsJson()); return true;
            case "POST /api/settings/attendance":   saveThreshold(ex, p); return true;
            // ---- parent details (login needed) ----
            case "GET /api/parents":                parents(ex, p, false); return true;
            case "GET /api/parents/search":         parents(ex, p, true); return true;
            case "GET /api/parent":                 parent(ex, p); return true;
            case "POST /api/parent/save":           saveParent(ex, p); return true;
            case "POST /api/student/add":           return registerWithParents(ex, p);
            // ---- low attendance (login needed) ----
            case "GET /api/alerts":                 alerts(ex, p); return true;
            // ---- analytics ----
            case "GET /api/analytics/performance":  performance(ex); return true;
            case "GET /api/analytics/students":     studentQuery(ex, p); return true;
            // ---- background tasks ----
            case "GET /api/tasks":                  HttpUtil.sendJson(ex, 200, tasksJson()); return true;
            case "POST /api/tasks/attendance-analysis": runAttendanceAnalysis(ex); return true;
            case "POST /api/tasks/performance-calc":    runPerformanceCalc(ex); return true;
            case "POST /api/tasks/report":          queueReport(ex, p); return true;
            case "POST /api/tasks/report-direct":   directReport(ex, p); return true;
            case "POST /api/tasks/schedule":        schedule(ex, p); return true;
            case "GET /api/tasks/file":             taskFile(ex, p); return true;
            // ---- export / import (login needed) ----
            case "GET /api/export/students.csv":    export(ex, p, "students"); return true;
            case "GET /api/export/attendance.csv":  export(ex, p, "attendance"); return true;
            case "GET /api/export/lowattendance.csv": export(ex, p, "lowattendance"); return true;
            case "GET /api/export/performance.txt": export(ex, p, "performance"); return true;
            case "POST /api/import/students":       importStudents(ex, p); return true;
            case "POST /api/import/marks":          importMarks(ex, p); return true;
            case "POST /api/backup":                backup(ex); return true;
            // ---- database information (login needed) ----
            case "GET /api/db/info":                dbInfo(ex); return true;
            default:
                return false;
        }
    }

    /** Extra numbers added to the existing /api/dashboard answer (public: counts only, no names or phones). */
    public String dashboardExtras() {
        List<AttendanceAlert> list = app.alerts.findAlerts(app.manager.snapshotStudents());
        return ",\"attendanceThreshold\":" + JsonUtil.num(app.settings.getThreshold())
                + ",\"lowAttendanceCount\":" + app.alerts.countStudents(list)
                + ",\"lowAttendanceAlerts\":" + list.size();
    }

    // ================= login =================

    private Optional<AuthService.Session> currentSession(HttpExchange ex) {
        return app.auth.authenticate(HttpUtil.cookie(ex, COOKIE));
    }

    /** Sends 401 and returns null when nobody is logged in. */
    private AuthService.Session requireLogin(HttpExchange ex) throws IOException {
        Optional<AuthService.Session> s = currentSession(ex);
        if (s.isEmpty()) {
            HttpUtil.sendError(ex, 401, "Please log in as a teacher or admin to use this feature.");
            return null;
        }
        return s.get();
    }

    private void login(HttpExchange ex, Map<String, String> p) throws IOException {
        String user = p.getOrDefault("username", "");
        if (app.auth.isLocked(user)) {
            HttpUtil.sendError(ex, 429, "Too many wrong attempts. Please wait a minute and try again.");
            return;
        }
        Optional<AuthService.Session> s = app.auth.login(user, p.get("password"));
        if (s.isEmpty()) {
            HttpUtil.sendError(ex, 401, "Wrong user name or password.");
            return;
        }
        // HttpOnly: JavaScript cannot read the cookie. SameSite=Strict: other websites cannot send it.
        ex.getResponseHeaders().add("Set-Cookie",
                COOKIE + "=" + s.get().getToken() + "; Path=/; HttpOnly; SameSite=Strict; Max-Age=1800");
        HttpUtil.sendJson(ex, 200, Json.obj().str("message", "Logged in as " + s.get().getUsername() + ".")
                .str("user", s.get().getUsername()).str("role", s.get().getRole().name()));
    }

    private void logout(HttpExchange ex) throws IOException {
        app.auth.logout(HttpUtil.cookie(ex, COOKIE));
        ex.getResponseHeaders().add("Set-Cookie", COOKIE + "=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0");
        HttpUtil.sendMessage(ex, "Logged out.");
    }

    private void session(HttpExchange ex) throws IOException {
        Optional<AuthService.Session> s = currentSession(ex);
        HttpUtil.sendJson(ex, 200, Json.obj().bool("loggedIn", s.isPresent())
                .str("user", s.map(AuthService.Session::getUsername).orElse(null))
                .str("role", s.map(x -> x.getRole().name()).orElse(null)));
    }

    // ================= settings =================

    private Json.Obj settingsJson() {
        return Json.obj().num("attendanceThreshold", app.settings.getThreshold())
                .num("defaultThreshold", com.analytics.service.AttendanceSettings.DEFAULT_THRESHOLD);
    }

    private void saveThreshold(HttpExchange ex, Map<String, String> p) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        double value = Validator.parseInRangeUnchecked(p.get("threshold"), "Attendance threshold", 1, 100);
        app.settings.setThreshold(value);
        app.analytics.setAttendanceLimit(value);
        HttpUtil.sendMessage(ex, "Required attendance is now " + JsonUtil.num(value) + "%.");
    }

    // ================= parent details =================

    private Json.Obj parentJson(Student s) {
        ParentDetails d = s.getParentDetails();
        return Json.obj().str("rollNo", s.getRollNo()).str("name", s.getName())
                .bool("hasDetails", d != null)
                .str("fatherName", d == null ? null : d.getFatherName())
                .str("motherName", d == null ? null : d.getMotherName())
                .str("parentPhone", d == null ? null : d.getParentPhone())
                .str("alternatePhone", d == null ? null : d.getAlternatePhone());
    }

    private void parents(HttpExchange ex, Map<String, String> p, boolean fromDatabase)
            throws IOException, DataStorageException {
        if (requireLogin(ex) == null) {
            return;
        }
        String q = p.getOrDefault("q", "").trim();
        List<Student> students = app.manager.snapshotStudents();
        List<Student> shown;
        if (fromDatabase && !q.isEmpty() && app.store instanceof JdbcDataStore) {
            // SQL JOIN + LIKE with PreparedStatement: search the parent_details table by student name / roll number
            java.util.Set<String> rolls = ((JdbcDataStore) app.store).searchParentDetails(q).stream()
                    .map(ParentDetails::getRollNo).collect(Collectors.toSet());
            shown = students.stream().filter(s -> rolls.contains(s.getRollNo())).collect(Collectors.toList());
        } else {
            shown = students.stream().filter(app.query.nameOrRollContains(q)).collect(Collectors.toList());
        }
        Json.Arr list = Json.arr();
        shown.forEach(s -> list.add(parentJson(s)));
        HttpUtil.sendJson(ex, 200, list);
    }

    private void parent(HttpExchange ex, Map<String, String> p) throws IOException, StudentNotFoundException {
        if (requireLogin(ex) == null) {
            return;
        }
        HttpUtil.sendJson(ex, 200, parentJson(app.manager.getStudent(p.get("roll"))));
    }

    private void saveParent(HttpExchange ex, Map<String, String> p)
            throws IOException, StudentNotFoundException, DataStorageException {
        if (requireLogin(ex) == null) {
            return;
        }
        Student s = app.manager.getStudent(p.get("roll"));
        ParentDetails details = StudentCsvService.buildParentDetails(s.getRollNo(), p.get("father"), p.get("mother"),
                p.get("phone"), p.get("alternate"));
        app.manager.updateParentDetails(s.getRollNo(), details);
        HttpUtil.sendMessage(ex, "Parent details of " + s.getName() + " saved.");
    }

    /** POST /api/student/add with father/mother/phone: register student AND parents in one save. */
    private boolean registerWithParents(HttpExchange ex, Map<String, String> p)
            throws IOException, DuplicateStudentException, DataStorageException {
        boolean hasParentFields = p.entrySet().stream().anyMatch(e ->
                List.of("father", "mother", "phone", "alternate").contains(e.getKey())
                        && e.getValue() != null && !e.getValue().isBlank());
        if (!hasParentFields) {
            return false;                       // normal registration: handled by the original code
        }
        if (requireLogin(ex) == null) {
            return true;
        }
        String roll = p.getOrDefault("roll", "").trim().toUpperCase();
        String name = p.getOrDefault("name", "").trim();
        if (!Validator.isValidRollNo(roll)) {
            throw new IllegalArgumentException("Roll number must be 3-15 letters or digits.");
        }
        if (!Validator.isValidName(name)) {
            throw new IllegalArgumentException("Name must be 2-40 characters: letters, spaces, . ' - only.");
        }
        Student student = new Student(roll, name);
        student.setParentDetails(StudentCsvService.buildParentDetails(roll, p.get("father"), p.get("mother"),
                p.get("phone"), p.get("alternate")));
        app.manager.addStudent(student);        // one save = student and parent details together
        HttpUtil.sendMessage(ex, "Student " + name + " added with parent details.");
        return true;
    }

    // ================= low attendance alerts =================

    private Json.Obj alertJson(AttendanceAlert a) {
        ParentDetails d = a.parent();
        return Json.obj().str("rollNo", a.rollNo()).str("name", a.studentName()).str("subject", a.subject())
                .num("attendance", a.attendance()).num("required", a.required()).num("shortage", a.shortage())
                .str("status", a.status()).bool("hasParent", d != null)
                .str("fatherName", d == null ? null : d.getFatherName())
                .str("motherName", d == null ? null : d.getMotherName())
                .str("parentPhone", d == null ? null : d.getParentPhone())
                .str("alternatePhone", d == null ? null : d.getAlternatePhone());
    }

    private void alerts(HttpExchange ex, Map<String, String> p) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        List<AttendanceAlert> all = app.alerts.findAlerts(app.manager.snapshotStudents());
        List<AttendanceAlert> shown = app.alerts.filter(all, p.get("q"), p.get("subject"));
        Json.Arr list = Json.arr();
        shown.forEach(a -> list.add(alertJson(a)));
        HttpUtil.sendJson(ex, 200, Json.obj().num("threshold", app.settings.getThreshold())
                .num("totalAlerts", all.size()).num("totalStudents", app.alerts.countStudents(all))
                .num("shownAlerts", shown.size()).raw("alerts", list));
    }

    // ================= analytics (public, like the other analytics addresses) =================

    private void performance(HttpExchange ex) throws IOException {
        List<Student> students = app.manager.snapshotStudents().stream()
                .filter(Student::hasRecords).collect(Collectors.toList());
        AnalyticsTaskService.ParallelResult pr;
        try {
            pr = app.tasks.runParallelAnalytics();     // three Callables run in the thread pool; we wait with Future.get()
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            HttpUtil.sendError(ex, 500, "The analysis was interrupted.");
            return;
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            HttpUtil.sendError(ex, 500, "The analysis failed: " + e);
            return;
        }
        PerformanceReportService perf = app.performance;
        Map<String, DoubleSummaryStatistics> stats = perf.statsBySubject(students);
        Map<String, String> names = perf.studentNamesBySubject(students);
        Map<String, Optional<PerformanceReportService.SubjectScore>> high = perf.highestBySubject(students);
        Map<String, Optional<PerformanceReportService.SubjectScore>> low = perf.lowestBySubject(students);

        Json.Arr subjects = Json.arr();
        stats.forEach((subject, st) -> {
            PerformanceReportService.SubjectScore best = high.get(subject).orElse(null);
            PerformanceReportService.SubjectScore worst = low.get(subject).orElse(null);
            subjects.add(Json.obj().str("subject", subject).num("students", st.getCount())
                    .num("average", st.getAverage()).num("highest", st.getMax()).num("lowest", st.getMin())
                    .str("topper", best == null ? "-" : best.name()).str("lowestName", worst == null ? "-" : worst.name())
                    .str("students_list", names.get(subject)));
        });
        Json.Arr grades = Json.arr();
        perf.studentsPerGrade(students).forEach((g, n) -> grades.add(Json.obj().str("grade", g).num("count", n)));
        Json.Arr bands = Json.arr();
        perf.attendanceBands(students, app.settings.getThreshold())
                .forEach((b, n) -> bands.add(Json.obj().str("band", b.substring(2)).bool("low", b.startsWith("1")).num("count", n)));

        AnalyticsTaskService.AttendanceSummary a = pr.attendance();
        AnalyticsTaskService.PerformanceSummary f = pr.performance();
        HttpUtil.sendJson(ex, 200, Json.obj()
                .num("studentsWithMarks", f.studentsWithMarks()).num("classAverage", f.classAverage())
                .num("passPercentage", f.passPercentage()).str("topper", f.topper())
                .num("highest", f.highest()).num("lowest", f.lowest())
                .num("passed", pr.passFail().getOrDefault(true, 0L)).num("failed", pr.passFail().getOrDefault(false, 0L))
                .num("averageAttendance", a.averageAttendance()).num("studentsBelowLimit", a.studentsBelowLimit())
                .num("alertCount", a.alertCount()).num("threshold", app.settings.getThreshold())
                .raw("subjects", subjects).raw("grades", grades).raw("attendanceBands", bands)
                .str("ranking", perf.rankedNames(students)));
    }

    /** Filter / sort / page the students with lambdas and streams (StudentQueryService). */
    private void studentQuery(HttpExchange ex, Map<String, String> p) throws IOException {
        List<Student> students = app.manager.snapshotStudents();
        double minPct = p.get("minPct") == null || p.get("minPct").isBlank() ? 0 : Double.parseDouble(p.get("minPct"));
        int skip = Math.max(0, p.get("skip") == null || p.get("skip").isBlank() ? 0 : Integer.parseInt(p.get("skip")));
        int limit = p.get("limit") == null || p.get("limit").isBlank() ? 100 : Math.min(500, Integer.parseInt(p.get("limit")));

        var filter = app.query.nameOrRollContains(p.get("q"))
                .and(app.query.hasGrade(p.get("grade")))
                .and(minPct > 0 ? app.query.minPercentage(minPct) : s -> true);
        Comparator<Student> order = app.query.comparatorFor(p.get("sort"));

        long matches = students.stream().filter(filter).count();
        List<Student> page = app.query.search(students, filter, order, skip, limit);
        Json.Arr list = Json.arr();
        for (Student s : page) {
            list.add(Json.obj().str("rollNo", s.getRollNo()).str("name", s.getName())
                    .num("percentage", s.getPercentage()).num("attendance", s.getAverageAttendance())
                    .str("grade", s.hasRecords() ? app.analytics.gradeOf(s).getLabel() : "-"));
        }
        HttpUtil.sendJson(ex, 200, Json.obj().num("matches", matches).raw("students", list)
                .raw("grades", stringArray(app.query.distinctGrades(students)))
                .str("topper", app.query.topperName(students, () -> "-"))
                .bool("anyoneFailing", app.query.anyoneFailing(students)));
    }

    private Json.Arr stringArray(List<String> items) {
        Json.Arr arr = Json.arr();
        items.forEach(i -> arr.add(JsonUtil.quote(i)));
        return arr;
    }

    // ================= background tasks =================

    private Json.Obj taskJson(TaskInfo t) {
        return Json.obj().str("id", t.getId()).str("type", t.getType()).str("mechanism", t.getMechanism())
                .str("status", t.getStatus().name()).str("thread", t.getThreadName())
                .str("submitted", t.getSubmittedAt().format(TIME))
                .str("started", t.getStartedAt() == null ? null : t.getStartedAt().format(TIME))
                .str("finished", t.getFinishedAt() == null ? null : t.getFinishedAt().format(TIME))
                .num("durationMs", t.getDurationMillis()).str("result", t.getResult()).str("file", t.getOutputFile());
    }

    private Json.Obj tasksJson() {
        Json.Arr list = Json.arr();
        app.monitor.latestFirst().forEach(t -> list.add(taskJson(t)));
        return Json.obj().raw("tasks", list)
                .raw("counts", Json.obj().num("queued", app.monitor.count(TaskStatus.QUEUED))
                        .num("running", app.monitor.count(TaskStatus.RUNNING))
                        .num("completed", app.monitor.count(TaskStatus.COMPLETED))
                        .num("failed", app.monitor.count(TaskStatus.FAILED)))
                .raw("queue", Json.obj().num("size", app.reportQueue.getQueueSize())
                        .num("capacity", app.reportQueue.getCapacity()).num("produced", app.reportQueue.getProduced())
                        .num("consumed", app.reportQueue.getConsumed()).num("consumers", app.reportQueue.getConsumerCount()))
                .raw("pool", Json.obj().num("size", app.tasks.getPoolSize()).num("active", app.tasks.getActiveThreads())
                        .num("completed", app.tasks.getCompletedTasks()))
                .raw("scheduler", Json.obj().num("periodSeconds", app.tasks.getScheduledPeriodSeconds())
                        .num("runs", app.tasks.getScheduledRuns()));
    }

    private void runAttendanceAnalysis(HttpExchange ex) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        app.tasks.submitAttendanceAnalysis();           // returns a Future at once; the dashboard polls the status
        HttpUtil.sendMessage(ex, "Attendance analysis started in the background.");
    }

    private void runPerformanceCalc(HttpExchange ex) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        app.tasks.submitPerformanceCalculation();
        HttpUtil.sendMessage(ex, "Performance calculation started in the background.");
    }

    /** Producer: puts a report request into the shared buffer. A consumer thread builds the file later. */
    private void queueReport(HttpExchange ex, Map<String, String> p) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        ReportType type = ReportType.parse(p.get("type"));
        try {
            TaskInfo info = app.reportQueue.submit(type);
            if (info == null) {
                HttpUtil.sendError(ex, 503, "The report queue is full. Please try again in a moment.");
                return;
            }
            HttpUtil.sendMessage(ex, type.getLabel() + " added to the queue (task " + info.getId() + ").");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            HttpUtil.sendError(ex, 500, "Interrupted while queueing the report.");
        }
    }

    /** The same report built by the executor pool (Runnable) instead of the queue. */
    private void directReport(HttpExchange ex, Map<String, String> p) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        ReportType type = ReportType.parse(p.get("type"));
        app.tasks.submitReportGeneration(type);
        HttpUtil.sendMessage(ex, type.getLabel() + " is being generated by the thread pool.");
    }

    private void schedule(HttpExchange ex, Map<String, String> p) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        if ("0".equals(p.get("enable"))) {
            app.tasks.stopScheduledScan();
            HttpUtil.sendMessage(ex, "Automatic attendance scan stopped.");
            return;
        }
        int seconds;
        try {
            seconds = Integer.parseInt(p.getOrDefault("seconds", "").trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Scan interval must be a whole number of seconds.");
        }
        app.tasks.startScheduledScan(seconds);
        HttpUtil.sendMessage(ex, "Attendance will be scanned automatically every " + seconds + " seconds.");
    }

    /** Download a report file that a task created. The name comes from the TaskInfo, never from the user. */
    private void taskFile(HttpExchange ex, Map<String, String> p) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        Optional<TaskInfo> task = app.monitor.find(p.getOrDefault("id", ""));
        if (task.isEmpty() || task.get().getOutputFile() == null) {
            HttpUtil.sendError(ex, 404, "That task has no report file.");
            return;
        }
        Path file = app.reportFolder.resolve(task.get().getOutputFile()).normalize();
        if (!file.startsWith(app.reportFolder.normalize()) || !Files.exists(file)) {
            HttpUtil.sendError(ex, 404, "The report file no longer exists.");
            return;
        }
        HttpUtil.sendFile(ex, TextFiles.readBytes(file), "text/plain", file.getFileName().toString(), Map.of("download", "1"));
    }

    // ================= export / import / backup =================

    private void export(HttpExchange ex, Map<String, String> p, String kind) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        List<Student> students = app.manager.snapshotStudents();
        switch (kind) {
            case "students":
                HttpUtil.sendFile(ex, app.csv.toCsv(students), "text/csv", "students.csv", p);
                break;
            case "attendance":
                HttpUtil.sendFile(ex, attendanceCsv(students), "text/csv", "attendance.csv", p);
                break;
            case "lowattendance":
                HttpUtil.sendFile(ex, lowAttendanceCsv(students), "text/csv", "low_attendance.csv", p);
                break;
            default:
                HttpUtil.sendFile(ex, app.generator.generate(ReportType.PERFORMANCE_SUMMARY, students,
                        app.manager.getAllSubjects()), "text/plain", "performance_summary.txt", p);
        }
    }

    private String attendanceCsv(List<Student> students) {
        double required = app.settings.getThreshold();
        StringBuilder sb = new StringBuilder("RollNo,Name,Subject,AttendancePercent,RequiredPercent,Status\n");
        for (Student s : students) {
            for (SubjectRecord r : s.getRecords()) {
                sb.append(String.format(Locale.US, "%s,%s,%s,%.1f,%.1f,%s%n", s.getRollNo(), s.getName(), r.getSubject(),
                        r.getAttendancePercent(), required, r.getAttendancePercent() < required ? "Attendance Shortage" : "OK"));
            }
        }
        return sb.toString();
    }

    private String lowAttendanceCsv(List<Student> students) {
        StringBuilder sb = new StringBuilder(
                "RollNo,Name,Subject,AttendancePercent,RequiredPercent,Status,Father,Mother,ParentPhone,AlternatePhone\n");
        for (AttendanceAlert a : app.alerts.findAlerts(students)) {
            ParentDetails d = a.parent();
            sb.append(String.format(Locale.US, "%s,%s,%s,%.1f,%.1f,%s,%s,%s,%s,%s%n", a.rollNo(), a.studentName(),
                    a.subject(), a.attendance(), a.required(), a.status(),
                    d == null ? "" : d.getFatherName(), d == null ? "" : d.getMotherName(),
                    d == null ? "" : d.getParentPhone(), d == null || !d.hasAlternatePhone() ? "" : d.getAlternatePhone()));
        }
        return sb.toString();
    }

    private String contentOf(Map<String, String> p) {
        String content = p.get("content");
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("The file is empty. Choose a CSV / text file first.");
        }
        if (content.length() > MAX_IMPORT_CHARS) {
            throw new IllegalArgumentException("The file is too large (limit is 1,000,000 characters).");
        }
        return content;
    }

    private Json.Obj importJson(String message, ImportResult r) {
        Json.Arr errors = Json.arr();
        r.getErrors().stream().limit(20).forEach(e -> errors.add(JsonUtil.quote(e)));
        return Json.obj().str("message", message + " " + r.summary() + ".")
                .num("added", r.getAdded()).num("updated", r.getUpdated()).num("skipped", r.getSkipped())
                .num("rejected", r.getErrors().size()).raw("errors", errors);
    }

    private void importStudents(HttpExchange ex, Map<String, String> p) throws IOException, DataStorageException {
        if (requireLogin(ex) == null) {
            return;
        }
        String content = contentOf(p);
        backupInternal();                                           // safety copy of the current students first
        // the uploaded text is saved as a file (byte stream), then read back and validated (character stream)
        Path upload = app.reportFolder.resolve("imports").resolve("students_" + stamp() + ".csv");
        TextFiles.writeBytes(upload, content);
        ImportResult r = app.csv.importIntoManager(upload, app.manager);
        HttpUtil.sendJson(ex, 200, importJson("Student import finished:", r));
    }

    private void importMarks(HttpExchange ex, Map<String, String> p) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        ImportResult r = app.marksImporter.importText(contentOf(p), app.manager);
        HttpUtil.sendJson(ex, 200, importJson("Marks import finished:", r));
    }

    private String stamp() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
    }

    /** Export to a timestamped file (FileWriter), then copy it to latest.csv with byte streams. Returns the file name. */
    private String backupInternal() throws IOException {
        Path folder = app.reportFolder.resolve("backups");
        Path stamped = folder.resolve("students_" + stamp() + ".csv");
        app.csv.exportToFile(app.manager.snapshotStudents(), stamped);
        TextFiles.copyFile(stamped, folder.resolve("latest_backup.csv"));
        return stamped.getFileName().toString();
    }

    private void backup(HttpExchange ex) throws IOException {
        if (requireLogin(ex) == null) {
            return;
        }
        HttpUtil.sendMessage(ex, "Backup created: " + backupInternal() + " (copy: latest_backup.csv).");
    }

    // ================= database information =================

    private void dbInfo(HttpExchange ex) throws IOException, DataStorageException {
        if (requireLogin(ex) == null) {
            return;
        }
        if (!(app.store instanceof JdbcDataStore)) {
            HttpUtil.sendJson(ex, 200, Json.obj().bool("connected", false)
                    .str("message", "Data is stored in CSV files, so there is no database to inspect."));
            return;
        }
        DatabaseInspector.DatabaseInfo info = ((JdbcDataStore) app.store).inspect();
        Json.Arr tables = Json.arr();
        for (DatabaseInspector.TableInfo t : info.tables()) {
            List<String> cols = new ArrayList<>();
            t.columns().forEach(c -> cols.add(c.name() + " (" + c.type() + ")"));
            tables.add(Json.obj().str("name", t.name()).num("rows", t.rowCount()).str("columns", String.join(", ", cols)));
        }
        HttpUtil.sendJson(ex, 200, Json.obj().bool("connected", true)
                .str("product", info.productName()).str("productVersion", info.productVersion())
                .str("driver", info.driverName()).str("driverVersion", info.driverVersion())
                .num("jdbcMajor", info.jdbcMajorVersion()).raw("tables", tables));
    }
}
