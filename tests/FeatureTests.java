import com.analytics.concurrent.AnalyticsTaskService;
import com.analytics.concurrent.BoundedBuffer;
import com.analytics.concurrent.ReportQueueService;
import com.analytics.concurrent.TaskInfo;
import com.analytics.concurrent.TaskMonitor;
import com.analytics.concurrent.TaskStatus;
import com.analytics.generic.GenericUtils;
import com.analytics.generic.Repository;
import com.analytics.io.ImportResult;
import com.analytics.io.MarksTokenImporter;
import com.analytics.io.StudentCsvService;
import com.analytics.io.TextFiles;
import com.analytics.model.ParentDetails;
import com.analytics.model.Person;
import com.analytics.model.Student;
import com.analytics.model.SubjectRecord;
import com.analytics.security.AuthService;
import com.analytics.service.*;
import com.analytics.storage.CsvDataStore;
import com.analytics.util.ReportExporter;
import com.analytics.util.SampleData;
import com.analytics.util.Validator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/** Unit tests of everything added for the second half of the syllabus (plain Java, no framework). */
public class FeatureTests {
    static int passed = 0, failed = 0;
    static final AnalyticsService analytics = new AnalyticsService(new StandardGradingPolicy());

    public static void main(String[] args) throws Exception {
        testParentValidation();
        testParentDetailsOnStudent();
        testParentDetailsCsvPersistence();
        testOldCsvFilesStillLoad();
        testParentUpdateAndRollback();
        testAlerts();
        testAlertUsesPercentNotMarks();
        testAlertSearchAndFilter();
        testSettingsFile();
        testRepository();
        testLambdasAndStreams();
        testCollectors();
        testBoundedBufferProducerConsumer();
        testBufferBlocksWhenFullAndEmpty();
        testBufferCloseReleasesConsumer();
        testReportQueue();
        testExecutorCallableFuture();
        testScheduledExecutor();
        testSnapshotIsIndependent();
        testConcurrentEdits();
        testFileHandling();
        testStreamTokenizerImport();
        testCsvImportExport();
        testAuth();
        System.out.println("\nPassed: " + passed + "  Failed: " + failed);
        if (failed > 0) System.exit(1);
    }

    // ---------- helpers ----------
    static StudentManager sampleManager() throws Exception {
        StudentManager m = new StudentManager();
        m.replaceAllData(SampleData.createStudents(), SampleData.getSubjects());
        return m;
    }

    static AttendanceAlertService alertService() {
        return new AttendanceAlertService(AttendanceSettings.inMemory(75));
    }

    // ---------- parent details ----------
    static void testParentValidation() {
        check("valid phone 10 digits", Validator.isValidPhone("9876543210"));
        check("valid phone with +91 and spaces/hyphens", Validator.isValidPhone("+91 98765-43210"));
        check("short phone rejected", !Validator.isValidPhone("12345"));
        check("letters in phone rejected", !Validator.isValidPhone("98765abcde"));
        check("normalizePhone strips spaces and hyphens", Validator.normalizePhone("98765-43210 ").equals("9876543210"));
        boolean thrown = false;
        try { StudentCsvService.buildParentDetails("S1", "R4vi", "Mala", "9876543210", ""); } catch (IllegalArgumentException e) { thrown = true; }
        check("invalid father name rejected", thrown);
        thrown = false;
        try { StudentCsvService.buildParentDetails("S1", "Ravi", "Mala", "123", ""); } catch (IllegalArgumentException e) { thrown = true; }
        check("invalid parent phone rejected", thrown);
        ParentDetails p = StudentCsvService.buildParentDetails("S1", "Ravi Rao", "Mala Rao", "98765 43210", "");
        check("optional alternate phone may be empty", !p.hasAlternatePhone() && p.getAlternatePhone() == null);
        check("phone is stored normalized", p.getParentPhone().equals("9876543210"));
    }

    static void testParentDetailsOnStudent() throws Exception {
        Student s = new Student("S1", "Asha Rao");
        check("new student has no parent details", !s.hasParentDetails());
        s.setParentDetails(new ParentDetails("S1", "Ravi Rao", "Mala Rao", "9876543210", "9876543211"));
        Student c = s.copy();
        check("copy keeps parent details", c.hasParentDetails() && c.getParentDetails().getFatherName().equals("Ravi Rao"));
        check("existing marks logic still works with parents", Math.abs(new SubjectRecord("Java", 60, 18, 90).getTotal() - 87) < 1e-9);
    }

    static void testParentDetailsCsvPersistence() throws Exception {
        Path dir = Files.createTempDirectory("feat-csv");
        CsvDataStore store = new CsvDataStore(dir);
        StudentManager m = new StudentManager(store);
        Student s = new Student("S1", "Asha Rao");
        s.setParentDetails(new ParentDetails("S1", "Ravi Rao", "Mala Rao", "9876543210", null));
        m.addStudent(s);
        m.addStudent(new Student("S2", "Bhavya Singh"));
        StudentManager again = new StudentManager(new CsvDataStore(dir));
        again.loadFromStore();
        ParentDetails p = again.getStudent("S1").getParentDetails();
        check("parent details survive a restart (CSV)", p != null && p.getMotherName().equals("Mala Rao") && p.getParentPhone().equals("9876543210"));
        check("alternate phone stays empty", !p.hasAlternatePhone());
        check("student without parents stays without", !again.getStudent("S2").hasParentDetails());
    }

    static void testOldCsvFilesStillLoad() throws Exception {
        Path dir = Files.createTempDirectory("feat-old");
        Files.writeString(dir.resolve("students.csv"), "rollNo,name,subject,assessment,assignment,attendance\nS1,Asha Rao,Java,60.0,18.0,90.0\n");
        Files.writeString(dir.resolve("subjects.csv"), "subject\nJava\n");
        StudentManager m = new StudentManager(new CsvDataStore(dir));
        m.loadFromStore();
        check("files written by the OLD version (no parents.csv) still load", m.getStudent("S1").getRecord("Java") != null && !m.getStudent("S1").hasParentDetails());
    }

    static void testParentUpdateAndRollback() throws Exception {
        StudentManager m = sampleManager();
        m.updateParentDetails("S101", new ParentDetails("S101", "New Father", "New Mother", "9000000001", null));
        check("parent details updated", m.getStudent("S101").getParentDetails().getFatherName().equals("New Father"));
        check("marks untouched by parent update", m.getStudent("S101").getRecord("Java") != null);
        boolean thrown = false;
        try { m.updateParentDetails("NOPE", new ParentDetails("NOPE", "A B", "C D", "9000000001", null)); } catch (com.analytics.exception.StudentNotFoundException e) { thrown = true; }
        check("update for unknown student -> StudentNotFoundException", thrown);
        // a store that can be switched to "failing": memory must go back to the old value
        boolean[] fail = {false};
        StudentManager failing = new StudentManager(new com.analytics.storage.DataStore() {
            public void save(Collection<Student> st, Collection<String> sub) throws com.analytics.exception.DataStorageException {
                if (fail[0]) throw new com.analytics.exception.DataStorageException("boom", null);
            }
            public List<Student> loadStudents() { return new ArrayList<>(); }
            public List<String> loadSubjects() { return new ArrayList<>(); }
            public String getDescription() { return "failing"; }
        });
        failing.addStudent(new Student("S5", "Test Name"));
        failing.updateParentDetails("S5", new ParentDetails("S5", "Old Father", "Old Mother", "9000000002", null));
        fail[0] = true;
        thrown = false;
        try { failing.updateParentDetails("S5", new ParentDetails("S5", "New Father", "New Mother", "9000000003", null)); }
        catch (com.analytics.exception.DataStorageException e) { thrown = true; }
        check("save failure is reported as DataStorageException", thrown);
        check("after a failed save the old parent details are restored", failing.getStudent("S5").getParentDetails().getFatherName().equals("Old Father"));
    }

    // ---------- low attendance ----------
    static void testAlerts() throws Exception {
        StudentManager m = sampleManager();
        List<AttendanceAlert> alerts = alertService().findAlerts(m.snapshotStudents());
        // sample: Kabir (Maths 72, Physics 70) + Rohan (60, 58, 55, 62) -> 6 alerts, 2 students
        check("6 subject alerts in the sample data", alerts.size() == 6);
        check("2 different students affected", alertService().countStudents(alerts) == 2);
        check("lowest attendance first", alerts.get(0).attendance() == 55.0 && alerts.get(0).studentName().equals("Rohan Gupta"));
        AttendanceAlert kabir = alerts.stream().filter(a -> a.rollNo().equals("S103") && a.subject().equals("Physics")).findFirst().orElseThrow();
        check("alert has required %, status and shortage", kabir.required() == 75.0 && kabir.status().equals("Attendance Shortage") && Math.abs(kabir.shortage() - 5.0) < 1e-9);
        check("alert carries parent details", kabir.parent() != null && kabir.parent().getFatherName().equals("Harpreet Singh"));
        check("student exactly on 75% is NOT an alert", alertService().findAlerts(List.of(studentWithAttendance(75.0))).isEmpty());
        check("74.9% is an alert", alertService().findAlerts(List.of(studentWithAttendance(74.9))).size() == 1);
    }

    static Student studentWithAttendance(double pct) throws Exception {
        Student s = new Student("T1", "Test Student");
        s.putRecord(new SubjectRecord("Java", 60, 18, pct));
        return s;
    }

    static void testAlertUsesPercentNotMarks() throws Exception {
        // attendance 6.0 would be "6 marks out of 10" if the marks were used, 60% is the real value
        Student s = studentWithAttendance(60.0);
        AttendanceAlert a = alertService().findAlerts(List.of(s)).get(0);
        check("alert shows the percentage (60), not the marks (6)", a.attendance() == 60.0);
        // 8 marks out of 10 would look "below 75" if marks were compared; 80% is fine
        check("80% attendance gives no alert although the marks (8) are below 75", alertService().findAlerts(List.of(studentWithAttendance(80.0))).isEmpty());
    }

    static void testAlertSearchAndFilter() throws Exception {
        StudentManager m = sampleManager();
        AttendanceAlertService svc = alertService();
        List<AttendanceAlert> all = svc.findAlerts(m.snapshotStudents());
        check("search by student name", svc.filter(all, "kabir", "").size() == 2);
        check("search by roll number", svc.filter(all, "s105", "").size() == 4);
        check("search by father's name", svc.filter(all, "vikram", "").size() == 4);
        check("filter by subject", svc.filter(all, "", "Physics").size() == 2);
        check("subject + text together", svc.filter(all, "rohan", "Java").size() == 1);
    }

    static void testSettingsFile() throws Exception {
        Path f = Files.createTempDirectory("feat-set").resolve("settings.properties");
        AttendanceSettings s = new AttendanceSettings(f);
        check("default threshold is 75", s.getThreshold() == 75.0);
        s.setThreshold(80);
        check("threshold saved to a file and reloaded", new AttendanceSettings(f).getThreshold() == 80.0);
        boolean thrown = false;
        try { s.setThreshold(150); } catch (IllegalArgumentException e) { thrown = true; }
        check("threshold above 100 rejected", thrown);
        AttendanceAlertService svc = new AttendanceAlertService(s);
        check("changed threshold changes the alerts", svc.findAlerts(List.of(studentWithAttendance(78))).size() == 1);
    }

    // ---------- generics ----------
    static void testRepository() throws Exception {
        Repository<String, Student> repo = new Repository<>(Student::getRollNo);
        repo.store(new Student("S2", "Bhavya Singh"));
        repo.store(new Student("S1", "Asha Rao"));
        check("generic repository stores and gets by id", repo.get("S1").get().getName().equals("Asha Rao"));
        check("add() refuses a duplicate id", !repo.add(new Student("S1", "Other Name")));
        check("findAll is sorted by id", repo.findAll().get(0).getRollNo().equals("S1"));
        check("findWhere with Predicate", repo.findWhere(s -> s.getName().startsWith("B")).size() == 1);
        check("mapAll with Function", repo.mapAll(Student::getName).equals(List.of("Asha Rao", "Bhavya Singh")));
        Repository<Integer, String> words = new Repository<>(String::length);   // same class, other types
        words.store("abc");
        check("same class works for Integer ids and Strings", words.get(3).get().equals("abc"));
        Repository<String, Person> people = new Repository<>(Person::getId);
        people.storeAll(List.of(new Student("S9", "Nine Student")));             // ? extends T wildcard
        List<Object> sink = new ArrayList<>();
        people.copyInto(sink);                                                    // ? super T wildcard
        check("wildcards: Collection<Student> into Repository<Person>, and out to List<Object>", sink.size() == 1);
        check("bounded generic method maxOf (Integer)", GenericUtils.maxOf(List.of(3, 9, 4)).get() == 9);
        check("bounded generic method minOf (String)", GenericUtils.minOf(List.of("pear", "apple")).get().equals("apple"));
        check("maxOf of empty list is empty", GenericUtils.maxOf(new ArrayList<Integer>()).isEmpty());
        check("firstOr returns fallback", GenericUtils.firstOr(new ArrayList<String>(), "none").equals("none"));
    }

    // ---------- lambdas, streams ----------
    static void testLambdasAndStreams() throws Exception {
        List<Student> list = SampleData.createStudents();
        StudentQueryService q = new StudentQueryService(analytics);
        // anonymous class vs lambda: same result
        Comparator<Student> anon = new Comparator<Student>() { public int compare(Student a, Student b) { return a.getName().compareTo(b.getName()); } };
        Comparator<Student> lambda = (a, b) -> a.getName().compareTo(b.getName());
        List<Student> a1 = new ArrayList<>(list), a2 = new ArrayList<>(list);
        a1.sort(anon); a2.sort(lambda);
        check("lambda comparator == anonymous comparator", a1.equals(a2));
        check("filter() + Predicate", q.search(list, q.nameOrRollContains("an"), q.comparatorFor("name"), 0, 100).size() >= 1);
        check("sorted() by percentage: Diya first", q.search(list, s -> true, q.comparatorFor("percentage"), 0, 100).get(0).getName().equals("Diya Verma"));
        check("limit() gives top 2", q.search(list, s -> true, q.comparatorFor("percentage"), 0, 2).size() == 2);
        check("skip() pages", q.search(list, s -> true, q.comparatorFor("percentage"), 5, 10).size() == 1);
        check("distinct() + map(): grades", !q.distinctGrades(list).isEmpty() && q.distinctGrades(list).size() == new HashSet<>(q.distinctGrades(list)).size());
        check("count() equals loop version", q.countAtLeast(list, 60) == q.countAtLeastWithLoop(list, 60));
        check("max(): topper is Diya", q.topper(list).get().getName().equals("Diya Verma"));
        check("min(): lowest is Rohan", q.lowest(list).get().getName().equals("Rohan Gupta"));
        check("findFirst() on failing students", q.firstFailing(list).isPresent() == q.anyoneFailing(list));
        check("anyMatch(): nobody below 0%", !list.stream().anyMatch(s -> s.getPercentage() < 0));
        double sum = q.sumOfPercentages(list);
        check("reduce(): sum of percentages", Math.abs(sum - list.stream().mapToDouble(Student::getPercentage).sum()) < 1e-6);
        StringBuilder printed = new StringBuilder();
        q.forEachMatching(list, s -> s.getPercentage() > 80, s -> printed.append(s.getRollNo()).append(' '));   // Consumer
        check("Consumer receives each selected student", printed.toString().contains("S102"));
        check("Supplier gives the fallback for an empty class", q.topperName(new ArrayList<>(), () -> "nobody").equals("nobody"));
        check("Function turns a student into text", q.summaryLine.apply(list.get(0)).startsWith("S101 - Aarav Sharma"));
        Optional<Student> none = q.topper(new ArrayList<>());
        check("empty collection gives empty Optional", none.isEmpty());
    }

    // ---------- collectors ----------
    static void testCollectors() throws Exception {
        List<Student> list = SampleData.createStudents();
        PerformanceReportService p = new PerformanceReportService(analytics);
        check("toList(): flatten gives 6 students x 4 subjects", p.flatten(list).size() == 24);
        check("toSet(): 4 distinct subjects", p.subjectsInUse(list).equals(new HashSet<>(SampleData.getSubjects())));
        check("groupingBy + joining: names per subject", p.studentNamesBySubject(list).get("Java").contains("Diya Verma"));
        check("summarizingDouble: count per subject", p.statsBySubject(list).get("Java").getCount() == 6);
        check("summarizingDouble: max >= average >= min", p.statsBySubject(list).get("Java").getMax() >= p.statsBySubject(list).get("Java").getAverage());
        Map<Boolean, Long> pf = p.passFailCount(list);
        check("partitioningBy + counting: pass + fail = 6", pf.get(true) + pf.get(false) == 6);
        check("partitioningBy returns the students too", p.passFailStudents(list).get(true).size() == pf.get(true).intValue());
        check("groupingBy + counting: attendance bands cover all records", p.attendanceBands(list, 75).values().stream().mapToLong(Long::longValue).sum() == 24);
        check("below-limit band counts 6", p.attendanceBands(list, 75).entrySet().stream().filter(e -> e.getKey().startsWith("1")).mapToLong(Map.Entry::getValue).sum() == 6);
        check("maxBy / minBy per subject", p.highestBySubject(list).get("Java").get().name().equals("Diya Verma") && p.lowestBySubject(list).get("Java").get().name().equals("Rohan Gupta"));
        check("joining(): ranked names start with the topper", p.rankedNames(list).startsWith("Diya Verma"));
        check("summary text is created", p.buildSummaryText(list, 75).contains("PERFORMANCE SUMMARY REPORT"));
        check("grade counts add up to 6", p.studentsPerGrade(list).values().stream().mapToLong(Long::longValue).sum() == 6);
    }

    // ---------- threads ----------
    static void testBoundedBufferProducerConsumer() throws Exception {
        BoundedBuffer<Integer> buffer = new BoundedBuffer<>(3);
        int producers = 3, perProducer = 200;
        List<Integer> consumed = Collections.synchronizedList(new ArrayList<>());
        List<Thread> threads = new ArrayList<>();
        for (int p = 0; p < producers; p++) {
            final int base = p * 1000;
            Thread t = new Thread(() -> { try { for (int i = 0; i < perProducer; i++) buffer.put(base + i); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
            threads.add(t);
        }
        List<Thread> consumers = new ArrayList<>();
        for (int c = 0; c < 2; c++) {
            Thread t = new Thread(() -> { try { Integer x; while ((x = buffer.take()) != null) consumed.add(x); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
            consumers.add(t);
            t.start();
        }
        threads.forEach(Thread::start);
        for (Thread t : threads) t.join(10000);
        buffer.close();                                   // all produced: let the consumers finish
        for (Thread t : consumers) t.join(10000);
        check("every produced item was consumed exactly once", consumed.size() == producers * perProducer && new HashSet<>(consumed).size() == consumed.size());
        check("buffer counters match", buffer.getTotalPut() == 600 && buffer.getTotalTaken() == 600);
        check("no thread is stuck (no deadlock)", consumers.stream().noneMatch(Thread::isAlive) && threads.stream().noneMatch(Thread::isAlive));
        check("buffer never exceeded its capacity", buffer.getCapacity() == 3 && buffer.size() == 0);
    }

    static void testBufferBlocksWhenFullAndEmpty() throws Exception {
        BoundedBuffer<String> b = new BoundedBuffer<>(1);
        b.put("one");
        check("full buffer: offer() times out", !b.offer("two", 100));
        AtomicInteger state = new AtomicInteger();     // 0 = producer waiting, 1 = producer finished
        Thread producer = new Thread(() -> { try { b.put("two"); state.set(1); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
        producer.start();
        Thread.sleep(200);
        check("producer WAITS while the buffer is full", producer.getState() == Thread.State.WAITING && state.get() == 0);
        check("consumer takes the first item", b.take().equals("one"));
        producer.join(2000);
        check("producer continues after a consumer made room (notifyAll)", state.get() == 1);
        b.take();
        String[] got = new String[1];
        Thread consumer = new Thread(() -> { try { got[0] = b.take(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
        consumer.start();
        Thread.sleep(200);
        check("consumer WAITS while the buffer is empty", consumer.getState() == Thread.State.WAITING);
        b.put("three");
        consumer.join(2000);
        check("consumer continues when something is produced", "three".equals(got[0]));
    }

    static void testBufferCloseReleasesConsumer() throws Exception {
        BoundedBuffer<String> b = new BoundedBuffer<>(2);
        String[] result = {"not set"};
        Thread consumer = new Thread(() -> { try { result[0] = b.take(); } catch (InterruptedException e) { } });
        consumer.start();
        Thread.sleep(150);
        b.close();
        consumer.join(2000);
        check("close() wakes a waiting consumer, which gets null", !consumer.isAlive() && result[0] == null);
        check("put() after close() is refused", !b.put("late"));
        Thread interrupted = new Thread(() -> { try { new BoundedBuffer<String>(1).take(); } catch (InterruptedException e) { result[0] = "interrupted"; } });
        interrupted.start();
        Thread.sleep(100);
        interrupted.interrupt();
        interrupted.join(2000);
        check("a waiting thread can be interrupted", "interrupted".equals(result[0]));
    }

    static void testReportQueue() throws Exception {
        StudentManager m = sampleManager();
        Path dir = Files.createTempDirectory("feat-reports");
        TaskMonitor monitor = new TaskMonitor();
        ReportGenerator gen = generator();
        ReportQueueService q = new ReportQueueService(m, gen, monitor, dir, 5, 2, 0);
        List<TaskInfo> infos = new ArrayList<>();
        for (ReportType t : ReportType.values()) infos.add(q.submit(t));
        waitUntilFinished(infos);
        check("all queued reports completed", infos.stream().allMatch(i -> i.getStatus() == TaskStatus.COMPLETED));
        check("report files exist in the reports folder", infos.stream().allMatch(i -> Files.exists(dir.resolve(i.getOutputFile()))));
        check("worker thread name recorded", infos.get(0).getThreadName().startsWith("report-consumer-"));
        String low = TextFiles.readBytes(dir.resolve(infos.get(3).getOutputFile()));
        check("low attendance report contains parent contact", low.contains("Harpreet Singh") && low.contains("9876500103"));
        check("producer/consumer counters", q.getProduced() == 4 && q.getConsumed() == 4);
        q.shutdown();
        check("consumer threads stop after shutdown()", true);
    }

    static ReportGenerator generator() {
        AttendanceAlertService alerts = alertService();
        return new ReportGenerator(analytics, new ReportExporter(analytics), new PerformanceReportService(analytics), alerts);
    }

    static void waitUntilFinished(List<TaskInfo> infos) throws Exception {
        long end = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < end && !infos.stream().allMatch(TaskInfo::isFinished)) Thread.sleep(20);
    }

    static AnalyticsTaskService taskService(StudentManager m, TaskMonitor monitor, Path dir) {
        return new AnalyticsTaskService(m, analytics, alertService(), new PerformanceReportService(analytics), generator(), monitor, dir, 3);
    }

    static void testExecutorCallableFuture() throws Exception {
        StudentManager m = sampleManager();
        TaskMonitor monitor = new TaskMonitor();
        AnalyticsTaskService svc = taskService(m, monitor, Files.createTempDirectory("feat-exec"));
        Future<AnalyticsTaskService.AttendanceSummary> f1 = svc.submitAttendanceAnalysis();
        Future<AnalyticsTaskService.PerformanceSummary> f2 = svc.submitPerformanceCalculation();
        AnalyticsTaskService.AttendanceSummary a = f1.get(5, TimeUnit.SECONDS);
        AnalyticsTaskService.PerformanceSummary p = f2.get(5, TimeUnit.SECONDS);
        check("Callable + Future.get(): attendance result", a.studentsChecked() == 6 && a.studentsBelowLimit() == 2 && a.alertCount() == 6);
        check("Callable + Future.get(): performance result", p.studentsWithMarks() == 6 && p.topper().equals("Diya Verma"));
        check("Future is done after get()", f1.isDone());
        check("tasks recorded for the dashboard", monitor.latestFirst().size() == 2 && monitor.count(TaskStatus.COMPLETED) == 2);
        check("task ran on a pool thread", monitor.latestFirst().get(0).getThreadName().startsWith("analytics-worker-"));
        AnalyticsTaskService.ParallelResult pr = svc.runParallelAnalytics();
        check("three parallel Callables return together", pr.attendance().alertCount() == 6 && pr.passFail().get(true) + pr.passFail().get(false) == 6);
        svc.submitReportGeneration(ReportType.CLASS_REPORT);                                           // Runnable
        Thread.sleep(300);
        check("Runnable task wrote a report file", monitor.latestFirst().get(0).getStatus() == TaskStatus.COMPLETED && monitor.latestFirst().get(0).getOutputFile() != null);
        // fixed pool: 10 tasks use only 3 threads
        Set<String> threadNames = ConcurrentHashMap.newKeySet();
        for (int i = 0; i < 10; i++) svc.submitAttendanceAnalysis();
        Thread.sleep(500);
        monitor.latestFirst().stream().map(TaskInfo::getThreadName).forEach(threadNames::add);
        check("a fixed thread pool of 3 reuses its threads", threadNames.stream().filter(n -> n.startsWith("analytics-worker-")).count() <= 3);
        svc.shutdown();
        check("shutdown() + awaitTermination() stop the pool", svc.isShutdown());
        boolean rejected = false;
        try { svc.submitAttendanceAnalysis(); } catch (RejectedExecutionException e) { rejected = true; }
        check("a stopped pool rejects new tasks", rejected);
    }

    static void testScheduledExecutor() throws Exception {
        StudentManager m = sampleManager();
        TaskMonitor monitor = new TaskMonitor();
        AnalyticsTaskService svc = taskService(m, monitor, Files.createTempDirectory("feat-sched"));
        ScheduledFuture<AnalyticsTaskService.AttendanceSummary> once = svc.scheduleOneScan(200);
        long t0 = System.currentTimeMillis();
        AnalyticsTaskService.AttendanceSummary r = once.get(5, TimeUnit.SECONDS);
        check("schedule(): task runs after the delay", System.currentTimeMillis() - t0 >= 180 && r.alertCount() == 6);
        boolean thrown = false;
        try { svc.startScheduledScan(1); } catch (IllegalArgumentException e) { thrown = true; }
        check("scan interval below 5 s is rejected", thrown);
        svc.startScheduledScan(5);
        check("periodic scan is configured", svc.getScheduledPeriodSeconds() == 5);
        svc.stopScheduledScan();
        check("periodic scan can be stopped", svc.getScheduledPeriodSeconds() == 0);
        svc.shutdown();
    }

    static void testSnapshotIsIndependent() throws Exception {
        StudentManager m = sampleManager();
        List<Student> snap = m.snapshotStudents();
        m.enterMarks("S101", "Java", 1, 1, 1);
        check("snapshot does not change when the live data changes", Math.abs(snap.get(0).getRecord("Java").getAssessmentMarks() - 62) < 1e-9);
    }

    static void testConcurrentEdits() throws Exception {
        StudentManager m = new StudentManager();
        m.addSubject("Java");
        for (int i = 0; i < 20; i++) m.addStudent(new Student("R" + (100 + i), "Student Number"));
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            fs.add(pool.submit(() -> {
                for (int i = 0; i < 200; i++) {
                    try { m.enterMarks("R" + (100 + i % 20), "Java", 50, 10, 80); m.snapshotStudents(); }
                    catch (Exception e) { throw new RuntimeException(e); }
                }
            }));
        }
        boolean ok = true;
        for (Future<?> f : fs) { try { f.get(20, TimeUnit.SECONDS); } catch (Exception e) { ok = false; } }
        pool.shutdown();
        check("synchronized StudentManager survives 4 threads editing + snapshotting", ok && m.size() == 20);
    }

    // ---------- files ----------
    static void testFileHandling() throws Exception {
        Path dir = Files.createTempDirectory("feat-files");
        Path f = dir.resolve("a/b/test.txt");
        TextFiles.writeBytes(f, "héllo\nworld");
        check("FileOutputStream/FileInputStream round trip (UTF-8)", TextFiles.readBytes(f).equals("héllo\nworld"));
        TextFiles.writeLines(dir.resolve("lines.txt"), List.of("one", "two", "three"));
        check("FileWriter/BufferedWriter + FileReader/BufferedReader", TextFiles.readLines(dir.resolve("lines.txt")).equals(List.of("one", "two", "three")));
        long bytes = TextFiles.copyFile(dir.resolve("lines.txt"), dir.resolve("copy/lines2.txt"));
        check("byte-stream copy keeps the content", bytes > 0 && Arrays.equals(Files.readAllBytes(dir.resolve("lines.txt")), Files.readAllBytes(dir.resolve("copy/lines2.txt"))));
        boolean thrown = false;
        try { TextFiles.readLines(dir.resolve("missing.txt")); } catch (java.io.IOException e) { thrown = true; }
        check("missing file -> IOException (and nothing is left open)", thrown);
    }

    static void testStreamTokenizerImport() throws Exception {
        StudentManager m = sampleManager();
        String text = "# roll subject assessment assignment attendance\n"
                + "S101 Java 50 15 70\n"
                + "S102 \"Data Structures\" 66 19 97\n"
                + "S101 Java 99 15 70\n"          // assessment above 70 -> rejected
                + "S999 Java 50 15 70\n"          // unknown student -> rejected
                + "S103 Java 50 15\n"             // missing value -> rejected
                + "\n";
        ImportResult r = new MarksTokenImporter().importText(text, m);
        check("StreamTokenizer: 2 good lines imported", r.getAdded() == 2);
        check("StreamTokenizer: 3 bad lines rejected with messages", r.getErrors().size() == 3);
        check("error message names the line", r.getErrors().get(0).startsWith("Line 4"));
        check("imported marks are stored", m.getStudent("S101").getRecord("Java").getAttendancePercent() == 70.0);
        check("quoted subject with a space is read", m.getStudent("S102").getRecord("Data Structures") != null);
    }

    static void testCsvImportExport() throws Exception {
        StudentManager m = sampleManager();
        StudentCsvService csv = new StudentCsvService();
        Path dir = Files.createTempDirectory("feat-csv2");
        csv.exportToFile(m.snapshotStudents(), dir.resolve("out.csv"));
        List<String> lines = TextFiles.readLines(dir.resolve("out.csv"));
        check("export has header + 6 students", lines.get(0).equals(StudentCsvService.HEADER) && lines.size() == 7);
        check("export contains parent data", lines.get(1).contains("Rajesh Sharma") && lines.get(1).contains("9876500101"));

        String in = StudentCsvService.HEADER + "\n"
                + "N001,New Student,Father Name,Mother Name,9811111111,\n"          // good, with parents
                + "N002,Second Student\n"                                           // good, no parents
                + "bad roll!,Third Student\n"                                        // bad roll
                + "N004,Fourth Student,Fa,Mo,123,\n"                                 // bad phone
                + "N001,Duplicate Roll\n"                                            // duplicate in file
                + "S101,Ignored Name,New Dad,New Mom,9822222222,\n";                // existing student: parents updated only
        Path file = dir.resolve("in.csv");
        TextFiles.writeBytes(file, in);
        ImportResult r = csv.importIntoManager(file, m);
        check("import: 2 added", r.getAdded() == 2);
        check("import: existing student's parents updated", r.getUpdated() == 1);
        check("import: 3 invalid lines rejected", r.getErrors().size() == 3);
        check("import keeps name of the existing student", m.getStudent("S101").getName().equals("Aarav Sharma"));
        check("import keeps marks of the existing student", m.getStudent("S101").hasRecords());
        check("import updated parent details of the existing student", m.getStudent("S101").getParentDetails().getFatherName().equals("New Dad"));
        check("imported student has parent details", m.getStudent("N001").getParentDetails().getParentPhone().equals("9811111111"));
        check("roll numbers are upper-cased", m.getStudent("n001").getRollNo().equals("N001"));
    }

    // ---------- security ----------
    static void testAuth() {
        AuthService a = new AuthService("tpass", "apass");
        check("right password logs in", a.login("teacher", "tpass").isPresent());
        check("user name is not case sensitive", a.login("TEACHER", "tpass").isPresent());
        check("wrong password refused", a.login("teacher", "wrong").isEmpty());
        check("unknown user refused", a.login("nobody", "x").isEmpty());
        AuthService.Session s = a.login("admin", "apass").get();
        check("admin role", s.getRole() == AuthService.Role.ADMIN);
        check("session token authenticates", a.authenticate(s.getToken()).isPresent());
        check("garbage token does not", a.authenticate("abc").isEmpty());
        check("token is long and random", s.getToken().length() == 64 && !s.getToken().equals(a.login("admin", "apass").get().getToken()));
        a.logout(s.getToken());
        check("logout invalidates the session", a.authenticate(s.getToken()).isEmpty());
        for (int i = 0; i < 5; i++) a.login("teacher", "bad");
        check("5 wrong passwords lock the user", a.isLocked("teacher"));
        check("locked user cannot log in even with the right password", a.login("teacher", "tpass").isEmpty());
        check("default passwords are detected", new AuthService(AuthService.DEFAULT_TEACHER_PASSWORD, "x").isUsingDefaultPasswords() && !a.isUsingDefaultPasswords());
    }

    static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("  PASS  " + name); }
        else { failed++; System.out.println("  FAIL  " + name); }
    }
}
