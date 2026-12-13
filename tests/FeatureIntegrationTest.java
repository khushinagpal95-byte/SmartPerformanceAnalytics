import com.analytics.AppServices;
import com.analytics.security.AuthService;
import com.analytics.service.AnalyticsService;
import com.analytics.service.AttendanceSettings;
import com.analytics.service.StandardGradingPolicy;
import com.analytics.service.StudentManager;
import com.analytics.storage.CsvDataStore;
import com.analytics.util.ReportExporter;
import com.analytics.web.WebServer;
import com.sun.net.httpserver.HttpServer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Tests the NEW features over HTTP: login, private parent data, alerts, analytics, background tasks, import/export. */
public class FeatureIntegrationTest {
    static final HttpClient anonymous = HttpClient.newHttpClient();
    static final HttpClient teacher = HttpClient.newHttpClient();   // same client class; the test adds the Cookie header itself
    static String teacherCookie = null;
    static int passed = 0, failed = 0;
    static String base;
    static AppServices app;

    public static void main(String[] args) throws Exception {
        Path data = Files.createTempDirectory("feat-int-data");
        Path reports = Files.createTempDirectory("feat-int-reports");
        HttpServer server = start(data, reports);

        // ---------- everything that existed before still answers without login ----------
        post(anonymous, "/api/sample/load", "");
        check("existing: students list is public", get(anonymous, "/api/students").statusCode() == 200);
        check("existing: ranking is public", get(anonymous, "/api/ranking").statusCode() == 200);
        check("existing: add student without parents is public", post(anonymous, "/api/student/add", "roll=pub1&name=Public+Student").statusCode() == 200);
        String dashboard = get(anonymous, "/api/dashboard").body();
        check("dashboard shows the number of low-attendance students (count only)", dashboard.contains("\"lowAttendanceCount\":2") && dashboard.contains("\"lowAttendanceAlerts\":6"));

        // ---------- parent data is NOT public ----------
        String publicText = get(anonymous, "/api/students").body() + get(anonymous, "/api/student?roll=S103").body()
                + get(anonymous, "/api/ranking").body() + dashboard + get(anonymous, "/api/summary").body()
                + get(anonymous, "/api/report/class").body() + get(anonymous, "/api/report/student?roll=S103").body()
                + get(anonymous, "/api/analytics/performance").body() + get(anonymous, "/api/analytics/students").body()
                + get(anonymous, "/api/tasks").body();
        check("no phone number or parent name in any public answer", !publicText.contains("9876500103") && !publicText.contains("Harpreet") && !publicText.contains("Manjit"));
        for (String path : new String[]{"/api/parents", "/api/parents/search?q=a", "/api/parent?roll=S101", "/api/alerts", "/api/db/info",
                "/api/export/students.csv", "/api/export/attendance.csv", "/api/export/lowattendance.csv", "/api/export/performance.txt", "/api/tasks/file?id=T0001"}) {
            check("GET " + path + " needs login (401)", get(anonymous, path).statusCode() == 401);
        }
        for (String path : new String[]{"/api/parent/save", "/api/tasks/attendance-analysis", "/api/tasks/performance-calc", "/api/tasks/report",
                "/api/tasks/schedule", "/api/import/students", "/api/import/marks", "/api/backup", "/api/settings/attendance"}) {
            check("POST " + path + " needs login (401)", post(anonymous, path, "x=1").statusCode() == 401);
        }
        check("registering with parent fields needs login", post(anonymous, "/api/student/add", "roll=nol1&name=No+Login&father=Some+Dad&mother=Some+Mom&phone=9811111111").statusCode() == 401);
        check("...and the student was not created", get(anonymous, "/api/student?roll=NOL1").statusCode() == 404);

        // ---------- login ----------
        check("session: not logged in", get(anonymous, "/api/session").body().contains("\"loggedIn\":false"));
        check("wrong password -> 401", post(teacher, "/api/login", "username=teacher&password=nope").statusCode() == 401);
        HttpResponse<String> login = post(teacher, "/api/login", "username=teacher&password=tpass");
        check("login ok", login.statusCode() == 200 && login.body().contains("\"role\":\"TEACHER\""));
        String cookie = login.headers().firstValue("Set-Cookie").orElse("");
        teacherCookie = cookie.split(";")[0];                         // SPA_SESSION=<token>
        check("cookie is HttpOnly and SameSite=Strict", cookie.contains("HttpOnly") && cookie.contains("SameSite=Strict"));
        check("session: logged in", get(teacher, "/api/session").body().contains("\"loggedIn\":true"));
        check("login from another website is blocked (403)", postWithOrigin(anonymous, "/api/login", "username=teacher&password=tpass", "http://evil.example").statusCode() == 403);

        // ---------- parent details ----------
        String parents = get(teacher, "/api/parents").body();
        check("logged in: parent list has names and phones", parents.contains("Harpreet Singh") && parents.contains("9876500103"));
        check("search by student name", get(teacher, "/api/parents/search?q=kabir").body().contains("S103") && !get(teacher, "/api/parents/search?q=kabir").body().contains("S101"));
        check("search by roll number", get(teacher, "/api/parents/search?q=S105").body().contains("Vikram Gupta"));
        check("search finds nobody for nonsense", get(teacher, "/api/parents/search?q=zzzz").body().equals("[]"));
        check("single parent record", get(teacher, "/api/parent?roll=s102").body().contains("Anil Verma"));
        check("unknown student -> 404", get(teacher, "/api/parent?roll=NOPE").statusCode() == 404);
        check("update parent details", post(teacher, "/api/parent/save", "roll=S102&father=Anil+K+Verma&mother=Pooja+Verma&phone=%2B91+98765-00102&alternate=").statusCode() == 200);
        String updated = get(teacher, "/api/parent?roll=S102").body();
        check("update stored (phone normalized, alternate empty)", updated.contains("Anil K Verma") && updated.contains("+919876500102") && updated.contains("\"alternatePhone\":null"));
        check("invalid phone -> 400", post(teacher, "/api/parent/save", "roll=S102&father=Anil&mother=Pooja&phone=123").statusCode() == 400);
        check("invalid father name -> 400", post(teacher, "/api/parent/save", "roll=S102&father=A1&mother=Pooja&phone=9876500102").statusCode() == 400);
        check("invalid update did not change the data", get(teacher, "/api/parent?roll=S102").body().contains("Anil K Verma"));
        check("add parents to a student that had none", post(teacher, "/api/parent/save", "roll=PUB1&father=Pub+Dad&mother=Pub+Mom&phone=9800000001&alternate=9800000002").statusCode() == 200);
        check("register student + parents in one request", post(teacher, "/api/student/add", "roll=n77&name=New+Seventy&father=Dad+Seven&mother=Mom+Seven&phone=9833333333").statusCode() == 200);
        check("registered with parents", get(teacher, "/api/parent?roll=N77").body().contains("Dad Seven"));
        check("duplicate roll with parents -> 409", post(teacher, "/api/student/add", "roll=N77&name=Again+Name&father=Dad+Seven&mother=Mom+Seven&phone=9833333333").statusCode() == 409);
        check("invalid parent data at registration -> 400 and no student", post(teacher, "/api/student/add", "roll=bad77&name=Bad+Seven&father=Dad&mother=Mom&phone=1").statusCode() == 400
                && get(teacher, "/api/student?roll=BAD77").statusCode() == 404);

        // ---------- persistence ----------
        StudentManager again = new StudentManager(new CsvDataStore(data));
        again.loadFromStore();
        check("parent details were stored permanently", again.getStudent("S102").getParentDetails().getFatherName().equals("Anil K Verma")
                && again.getStudent("N77").hasParentDetails());
        check("existing marks survived all the parent updates", again.getStudent("S102").getRecord("Java") != null);

        // ---------- low attendance alerts ----------
        String alerts = get(teacher, "/api/alerts").body();
        check("alerts: 6 alerts, 2 students, threshold 75", alerts.contains("\"totalAlerts\":6") && alerts.contains("\"totalStudents\":2") && alerts.contains("\"threshold\":75.00"));
        check("alert has student, roll, subject, %, required, status", alerts.contains("\"name\":\"Kabir Singh\"") && alerts.contains("\"rollNo\":\"S103\"")
                && alerts.contains("\"subject\":\"Physics\"") && alerts.contains("\"attendance\":70.00") && alerts.contains("\"required\":75.00") && alerts.contains("Attendance Shortage"));
        check("alert has father, mother and phone", alerts.contains("\"fatherName\":\"Harpreet Singh\"") && alerts.contains("\"motherName\":\"Manjit Kaur\"") && alerts.contains("\"parentPhone\":\"9876500103\""));
        check("alerts: filter by subject", get(teacher, "/api/alerts?subject=Physics").body().contains("\"shownAlerts\":2"));
        check("alerts: search by parent name", get(teacher, "/api/alerts?q=vikram").body().contains("\"shownAlerts\":4"));
        check("threshold can be changed", post(teacher, "/api/settings/attendance", "threshold=85").statusCode() == 200);
        check("changed threshold -> more alerts", get(teacher, "/api/alerts").body().contains("\"threshold\":85.00") && !get(teacher, "/api/alerts").body().contains("\"totalAlerts\":6"));
        check("public settings show the threshold", get(anonymous, "/api/settings").body().contains("85.00"));
        check("invalid threshold -> 400", post(teacher, "/api/settings/attendance", "threshold=500").statusCode() == 400 && post(teacher, "/api/settings/attendance", "threshold=abc").statusCode() == 400);
        post(teacher, "/api/settings/attendance", "threshold=75");
        check("deleting a student removes its alerts and parent data", post(teacher, "/api/student/delete", "roll=S105").statusCode() == 200
                && !get(teacher, "/api/alerts").body().contains("S105") && !get(teacher, "/api/parents").body().contains("Vikram Gupta"));

        // ---------- analytics ----------
        String perf = get(anonymous, "/api/analytics/performance").body();
        check("analytics: collectors report", perf.contains("\"subjects\":[{") && perf.contains("\"passed\":") && perf.contains("\"attendanceBands\":[{") && perf.contains("\"ranking\":\"Diya Verma"));
        String q = get(anonymous, "/api/analytics/students?sort=name&limit=2").body();
        check("analytics: stream query with limit", q.contains("\"matches\":") && q.split("\"rollNo\"").length - 1 == 2);
        check("analytics: filter by grade and minimum %", get(anonymous, "/api/analytics/students?minPct=90").body().contains("S102") && !get(anonymous, "/api/analytics/students?minPct=90").body().contains("S101"));

        // ---------- background tasks ----------
        check("start attendance analysis", post(teacher, "/api/tasks/attendance-analysis", "").statusCode() == 200);
        check("start performance calculation", post(teacher, "/api/tasks/performance-calc", "").statusCode() == 200);
        check("queue a low attendance report", post(teacher, "/api/tasks/report", "type=LOW_ATTENDANCE_REPORT").statusCode() == 200);
        check("queue a class report", post(teacher, "/api/tasks/report", "type=class_report").statusCode() == 200);
        check("thread pool report", post(teacher, "/api/tasks/report-direct", "type=ATTENDANCE_REPORT").statusCode() == 200);
        check("unknown report type -> 400", post(teacher, "/api/tasks/report", "type=NOPE").statusCode() == 400);
        String tasks = waitForTasks();
        check("all tasks COMPLETED", !tasks.contains("QUEUED") && !tasks.contains("RUNNING") && !tasks.contains("FAILED") && tasks.contains("\"completed\":5"));
        check("task list shows mechanism and thread", tasks.contains("Producer-Consumer queue") && tasks.contains("ExecutorService") && tasks.contains("report-consumer-") && tasks.contains("analytics-worker-"));
        check("queue counters", tasks.contains("\"produced\":2") && tasks.contains("\"consumed\":2"));
        String id = tasks.substring(tasks.indexOf("\"id\":\"") + 6);
        String lowTaskId = findTaskId(tasks, "Low attendance report");
        HttpResponse<String> file = get(teacher, "/api/tasks/file?id=" + lowTaskId);
        check("generated report can be downloaded (logged in)", file.statusCode() == 200 && file.body().contains("LOW ATTENDANCE ALERTS") && file.body().contains("Harpreet Singh"));
        check("report file lies inside the reports folder", Files.list(reports).anyMatch(p -> p.getFileName().toString().startsWith("low_attendance_report_")));
        check("path traversal through the task id is impossible", get(teacher, "/api/tasks/file?id=../../etc/passwd").statusCode() == 404);
        check("start the scheduler", post(teacher, "/api/tasks/schedule", "seconds=60").statusCode() == 200 && get(anonymous, "/api/tasks").body().contains("\"periodSeconds\":60"));
        check("scheduler interval below 5 s -> 400", post(teacher, "/api/tasks/schedule", "seconds=1").statusCode() == 400);
        check("stop the scheduler", post(teacher, "/api/tasks/schedule", "enable=0").statusCode() == 200 && get(anonymous, "/api/tasks").body().contains("\"periodSeconds\":0"));

        // ---------- export / import ----------
        HttpResponse<String> studentsCsv = get(teacher, "/api/export/students.csv?download=1");
        check("students.csv download", studentsCsv.statusCode() == 200 && studentsCsv.body().startsWith("rollNo,name,fatherName") && studentsCsv.headers().firstValue("Content-Disposition").orElse("").contains("students.csv"));
        check("attendance.csv has every student-subject", get(teacher, "/api/export/attendance.csv").body().contains("S103,Kabir Singh,Physics,70.0,75.0,Attendance Shortage"));
        check("lowattendance.csv has parent columns", get(teacher, "/api/export/lowattendance.csv").body().contains("Harpreet Singh,Manjit Kaur,9876500103,9876500113"));
        check("performance report export", get(teacher, "/api/export/performance.txt").body().contains("PERFORMANCE SUMMARY REPORT"));
        String csv = "rollNo,name,fatherName,motherName,parentPhone,alternatePhone\nimp1,Import One,Dad One,Mom One,9844444444,\nbad,X\nimp2,Import Two\n";
        HttpResponse<String> imp = post(teacher, "/api/import/students", "content=" + enc(csv));
        check("student import: 2 added, 1 rejected", imp.statusCode() == 200 && imp.body().contains("\"added\":2") && imp.body().contains("\"rejected\":1") && imp.body().contains("Line 3"));
        check("imported parent details readable", get(teacher, "/api/parent?roll=IMP1").body().contains("Dad One"));
        check("a backup was made before the import", Files.exists(reports.resolve("backups/latest_backup.csv")));
        check("import of an empty file -> 400", post(teacher, "/api/import/students", "content=").statusCode() == 400);
        HttpResponse<String> marks = post(teacher, "/api/import/marks", "content=" + enc("IMP1 Java 50 15 60\nIMP1 \"Data Structures\" 40 10 90\nNOPE Java 1 1 1\n"));
        check("marks import via StreamTokenizer", marks.body().contains("\"added\":2") && marks.body().contains("\"rejected\":1"));
        check("imported marks appear in alerts (60% < 75%)", get(teacher, "/api/alerts?q=imp1").body().contains("\"shownAlerts\":1"));
        check("manual backup", post(teacher, "/api/backup", "").body().contains("Backup created"));
        check("db info in CSV mode", get(teacher, "/api/db/info").body().contains("\"connected\":false"));

        // ---------- logout ----------
        check("logout", post(teacher, "/api/logout", "").statusCode() == 200);
        check("after logout parent data is locked again", get(teacher, "/api/parents").statusCode() == 401);

        server.stop(0);
        app.shutdown();
        System.out.println("\nPassed: " + passed + "  Failed: " + failed);
        if (failed > 0) System.exit(1);
    }

    static HttpServer start(Path data, Path reports) throws Exception {
        AnalyticsService analytics = new AnalyticsService(new StandardGradingPolicy());
        CsvDataStore store = new CsvDataStore(data);
        StudentManager manager = new StudentManager(store);
        manager.loadFromStore();
        app = new AppServices(manager, analytics, new ReportExporter(analytics), store,
                new AuthService("tpass", "apass"), AttendanceSettings.inMemory(75), reports, 0);
        HttpServer server = WebServer.start(0, Paths.get("web"), app);
        base = "http://localhost:" + server.getAddress().getPort();
        return server;
    }

    static String waitForTasks() throws Exception {
        String body = "";
        long end = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < end) {
            body = get(anonymous, "/api/tasks").body();
            if (body.contains("\"completed\":5")) break;
            Thread.sleep(50);
        }
        return body;
    }

    static String findTaskId(String tasksJson, String type) {
        int at = tasksJson.indexOf("\"type\":\"" + type + "\"");
        int idAt = tasksJson.lastIndexOf("\"id\":\"", at);
        return tasksJson.substring(idAt + 6, tasksJson.indexOf('"', idAt + 6));
    }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    static HttpResponse<String> get(HttpClient c, String path) throws Exception {
        return c.send(withCookie(c, HttpRequest.newBuilder(URI.create(base + path))).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpRequest.Builder withCookie(HttpClient c, HttpRequest.Builder b) {
        return (c == teacher && teacherCookie != null) ? b.header("Cookie", teacherCookie) : b;
    }

    static HttpResponse<String> post(HttpClient c, String path, String body) throws Exception {
        return c.send(withCookie(c, HttpRequest.newBuilder(URI.create(base + path))).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> postWithOrigin(HttpClient c, String path, String body, String origin) throws Exception {
        return c.send(HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/x-www-form-urlencoded")
                .header("Origin", origin).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("  PASS  " + name); }
        else { failed++; System.out.println("  FAIL  " + name); }
    }
}
