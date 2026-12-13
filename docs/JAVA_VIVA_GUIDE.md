# Smart Performance Analytics – Java Viva Guide
Course: Programming in Java (25CSE0202), Chitkara University. Topics: lecture 32 onward (after CE-2) plus the project.

---
## 1. Existing project architecture (before the upgrade)

```
Browser (web/*.html, app.js)  --HTTP/JSON-->  WebServer + ApiHandler (com.analytics.web)
                                                   |
                                    StudentManager (service)  +  AnalyticsService (marks, grades, ranking)
                                                   |
                                         DataStore interface (storage)
                                          /                  \
                                JdbcDataStore (MySQL)      CsvDataStore (files)
```
| Package | Role |
|---|---|
| `model` | `Person` (abstract), `Student` extends `Person`, `SubjectRecord`, `Grade` enum |
| `service` | `StudentManager` (all students/subjects in memory, saves after each change), `AnalyticsService`, grading policy |
| `storage` | `DataStore` interface, `CsvDataStore`, `JdbcDataStore` – the program works with either (polymorphism) |
| `web` | `WebServer` (com.sun.net.httpserver), `ApiHandler` (the original addresses), `JsonUtil` |
| `util` | `Validator`, `ReportExporter`, `SampleData` |
| `exception` | custom exceptions (`InvalidMarksException`, `StudentNotFoundException`, ...) |
| `ui` | console menu |

## 2. New architecture (after the upgrade)

```
Browser (sidebar dashboard)  --HTTP-->  WebServer
                                          |-- ApiHandler  (ORIGINAL addresses, unchanged)
                                          '-- FeatureApi  (NEW addresses; asks AuthService for login)
                                                  |
        AppServices  (creates and connects everything - "wiring")
          |-- StudentManager (now synchronized + snapshotStudents())
          |-- AttendanceAlertService + AttendanceSettings         (streams, lambdas)
          |-- StudentQueryService / PerformanceReportService      (lambdas, streams, collectors)
          |-- ReportQueueService + BoundedBuffer                  (wait / notifyAll: producer-consumer)
          |-- AnalyticsTaskService                                (ExecutorService, Callable, Future, Scheduled...)
          |-- StudentCsvService / MarksTokenImporter / TextFiles  (file handling)
          |-- AuthService                                         (login)
          '-- DataStore -> JdbcDataStore -> StudentDao, SubjectDao, MarksDao, ParentDetailsDao (JDBC)
```
New packages: `concurrent`, `dao`, `generic`, `io`, `security`. Old packages and class names are unchanged.
Classes that were **modified** (small, backward-compatible changes): `Student` (+parent details, `copy()`), `SubjectRecord` (+`copy()`),
`StudentManager` (+`synchronized`, snapshot, parent update, bulk import), `AnalyticsService` (configurable attendance limit),
`CsvDataStore` (+`parents.csv`), `JdbcDataStore` (now uses DAOs, safe sync save), `ApiHandler` (asks `FeatureApi` first, 3 extra dashboard numbers),
`WebServer`/`Main` (wiring), `Validator` (phone checks), `SampleData` (parent details).

## 3. Which class demonstrates which concept

| Concept | Class / method |
|---|---|
| `wait()`, `notifyAll()`, guarded block | `concurrent/BoundedBuffer.put/take/offer` |
| Producer–consumer | `ReportQueueService.submit` (producer), `consumeLoop` (consumers) |
| synchronized methods, intrinsic lock | `BoundedBuffer`, `StudentManager` (all public methods), `TaskMonitor` |
| volatile, AtomicLong/AtomicInteger | `TaskInfo` fields, `AttendanceSettings.threshold`, `TaskMonitor.counter` |
| ExecutorService / `newFixedThreadPool` | `AnalyticsTaskService` constructor |
| Runnable | `AnalyticsTaskService.submitReportGeneration` |
| Callable + Future + `Future.get()` | `attendanceAnalysisTask()`, `runParallelAnalytics()` |
| ScheduledExecutorService | `startScheduledScan` (`scheduleAtFixedRate`), `scheduleOneScan` (`schedule`) |
| `shutdown()` / `awaitTermination()` | `AnalyticsTaskService.shutdown()`, `ReportQueueService.shutdown()` |
| JDBC URL, DriverManager, Connection | `JdbcDataStore.connect()` |
| Statement | `DatabaseMigrator` (DDL), `DatabaseInspector` (table names from metadata) |
| PreparedStatement, parameter binding | all `*Dao` classes |
| executeQuery / executeUpdate | `StudentDao.findAll` / `StudentDao.insert` ... |
| ResultSet + object mapping | `StudentDao.map`, `MarksDao.findAll`, `ParentDetailsDao.map` |
| ResultSetMetaData, DatabaseMetaData | `DatabaseInspector.inspect` (page *Background Tasks → Database information*) |
| Transaction, commit/rollback | `JdbcDataStore.save`, `DatabaseMigrator.migrate` |
| SQLException handling | `JdbcErrors.describe` (SQLState, error code) |
| try-with-resources | every DAO, `TextFiles`, `StudentCsvService` |
| DAO pattern | `Dao<K,T>` interface + 4 DAO classes |
| Lambda, Predicate, Function, Consumer, Supplier, method reference | `StudentQueryService` |
| Stream ops filter/map/sorted/distinct/limit/skip/count/min/max/findFirst/anyMatch/reduce | `StudentQueryService`, `AttendanceAlertService` |
| Collectors toList/toSet/joining/groupingBy/partitioningBy/counting/summarizingDouble | `PerformanceReportService` |
| Generic class / methods / bounded types / wildcards / diamond | `generic/Repository`, `GenericUtils`, `Dao<K,T>` |
| FileInputStream / FileOutputStream | `TextFiles.writeBytes/readBytes/copyFile` |
| FileReader / FileWriter / BufferedReader / BufferedWriter | `TextFiles.readLines/writeLines`, `StudentCsvService` |
| StreamTokenizer | `MarksTokenImporter` |

## 4. Threading and synchronization (lectures 32–33)
**Why threads here?** Building a report must not freeze the web server. The web request thread hands the work to other threads.

**Shared data problem.** The web thread edits students while background threads read them. Two protections:
1. `StudentManager` methods are `synchronized` – only one thread at a time may use the manager (the lock is the manager object).
2. Background tasks never use the live objects: they call `snapshotStudents()` which makes a **deep copy while holding the lock**, then work on the copy.

**Visibility.** Fields written by one thread and read by another (`TaskInfo.status`, `AttendanceSettings.threshold`) are `volatile`, so the new value is seen immediately. `AtomicLong.incrementAndGet()` gives a thread-safe counter without `synchronized`.

**Deadlock avoidance.** `BoundedBuffer` uses ONE lock only; a deadlock needs a circle of threads each holding one lock and wanting another. `StudentManager` never calls another locked object while holding its lock (it only calls `DataStore.save`, which takes no Java locks). `close()` + `notifyAll()` let waiting consumers finish when the program stops.

## 5. Producer–consumer (`BoundedBuffer`, `ReportQueueService`)
```java
public synchronized boolean put(T item) throws InterruptedException {
    while (items.size() == capacity && !closed) { wait(); }   // buffer full: sleep, lock is released
    items.add(item);
    notifyAll();                                               // wake consumers
}
public synchronized T take() throws InterruptedException {
    while (items.isEmpty() && !closed) { wait(); }             // buffer empty: sleep
    T item = items.remove();
    notifyAll();                                               // wake producers
    return item;
}
```
* **Producer** = the HTTP request thread → `ReportQueueService.submit()`. It uses `offer(item, 2000 ms)` so a web request never waits forever; if the queue stays full it answers "503 queue full".
* **Consumers** = 2 daemon threads `report-consumer-1/2` running `consumeLoop()`.
* Flow: dashboard → *Add to queue* → `TaskInfo` QUEUED → consumer takes it (RUNNING, thread name stored) → snapshot → `ReportGenerator` → file in `reports/` → COMPLETED.
* The test `FeatureTests.testBoundedBufferProducerConsumer` runs 3 producers and 2 consumers (600 items) and checks that every item is consumed exactly once and no thread is stuck. `testBufferBlocksWhenFullAndEmpty` checks with `Thread.getState()` that threads really are `WAITING`.

## 6. ExecutorService, Callable and Future (`AnalyticsTaskService`)
* `Executors.newFixedThreadPool(3, factory)` – 3 worker threads created once and reused for all tasks (cheaper than a new `Thread` per task). Names `analytics-worker-1..3` appear on the Tasks page.
* **Runnable** (no result): `submitReportGeneration`. **Callable<V>** (returns a value, may throw): `attendanceAnalysisTask()` returns `AttendanceSummary`.
* `pool.submit(callable)` returns a **Future** immediately. `future.get(5, SECONDS)` blocks until the result is ready (or throws `TimeoutException`). The *Performance Analytics* page uses `runParallelAnalytics()`: three Callables run at the same time, then three `get()` calls collect the results.
* **ScheduledExecutorService**: `scheduleAtFixedRate` repeats the attendance scan; `schedule` runs one scan after a delay. The scheduled Runnable catches every exception – an uncaught exception would silently cancel all later runs.
* **Shutdown**: `shutdown()` (no new tasks) → `awaitTermination(5, SECONDS)` → `shutdownNow()` (interrupt the rest). Called from a JVM shutdown hook in `Main`.

## 7. JDBC and PreparedStatement
**Architecture:** Java code → JDBC API (`java.sql`) → `DriverManager` → driver (MySQL Connector/J) → MySQL. The **JDBC URL** `jdbc:mysql://localhost:3306/smart_analytics` = protocol : subprotocol : host : port : database. `Class.forName(...)` loads the driver class, which registers itself with `DriverManager`.

**Why PreparedStatement?** `"... WHERE roll_no = ?"` – the SQL is compiled first and values are bound afterwards with `setString(1, roll)`. A value such as `x'); DROP TABLE students; --` is only data and can never become SQL (SQL injection protection). `JdbcMockTests.testParametersAreBoundNotConcatenated` proves that. A plain `Statement` is used only for fixed SQL without user data (`CREATE TABLE`, metadata queries).

**DAO pattern.** One DAO per table: `StudentDao`, `SubjectDao`, `MarksDao`, `ParentDetailsDao`. They contain all SQL; `JdbcDataStore` contains no SQL text, it only decides what to call. All DAO methods receive the `Connection`, so the caller controls the transaction.

**ResultSet mapping.** `while (rs.next())` moves the cursor; typed getters (`getString("roll_no")`, `getDouble("attendance")`) read the columns; one row becomes one Java object. SQL `NULL` in `alternate_phone` becomes Java `null`.

**Transaction (`JdbcDataStore.save`).**
```java
con.setAutoCommit(false);                 // start transaction
try { syncSubjects(); syncStudents(); syncMarks(); syncParentDetails(); con.commit(); }
catch (SQLException e) { con.rollback(); throw e; }   // undo everything
```
Saving a student with marks and parent details changes 3 tables – it must be **all or nothing** (ACID: atomicity). The exception message includes `SQLState` and `ErrorCode`. Test: `JdbcMockTests.testRollbackOnFailure`.

**Why the save was changed.** The old `save()` deleted all rows and re-inserted them. That would have destroyed the new `parent_details` rows (foreign key with `ON DELETE CASCADE`) and is unsafe. The new `save()` loads the keys that exist, then runs `INSERT` for new rows, `UPDATE` for existing rows and `DELETE` only for rows the teacher removed.

**Relationship.** `parent_details.roll_no` is PRIMARY KEY and FOREIGN KEY to `students.roll_no` → one-to-one; deleting a student deletes its parent row (`ON DELETE CASCADE`).

**Migrations.** `schema_version` remembers applied steps; `CREATE TABLE IF NOT EXISTS` means existing tables and data are never touched.

**Metadata.** `DatabaseMetaData` = information about the database/driver (product name, version, driver name, tables). `ResultSetMetaData` = information about one query result (column count, names, types). Shown on the Tasks page when MySQL is in use.

## 8. Lambda expressions and functional interfaces (`StudentQueryService`)
A **functional interface** has exactly one abstract method; a **lambda** is a short way to write an object of it: `s -> s.getPercentage() >= min`.

| Interface | Method | Used for |
|---|---|---|
| `Predicate<Student>` | `boolean test(T)` | `nameOrRollContains`, `minPercentage`, `hasGrade` – combined with `.and()` |
| `Function<Student,String>` | `R apply(T)` | `summaryLine` |
| `Consumer<Student>` | `void accept(T)` | `forEachMatching` |
| `Supplier<String>` | `T get()` | `topperName(students, () -> "-")` – fallback created only when needed |
| `Comparator<Student>` | `int compare(a,b)` | lambda `(a,b) -> Double.compare(...)` and method reference `Student::getName` |

Method reference = lambda that only calls one method: `Student::getName` ≡ `s -> s.getName()`. Test `testLambdasAndStreams` compares an anonymous `Comparator` with a lambda.

## 9. Stream API
A pipeline = **source → intermediate operations (lazy) → terminal operation**. Nothing runs until the terminal operation.
```java
students.stream()
    .filter(filter)        // keep matching          (intermediate)
    .sorted(order)         // sort                   (intermediate)
    .skip(skip).limit(n)   // paging                 (intermediate)
    .collect(toList());    // build the result       (terminal)
```
`map` (transform), `distinct` (`distinctGrades`), `count` (`countAtLeast` – compare with `countAtLeastWithLoop`), `max/min` (return `Optional`: `topper`, `lowest`), `findFirst` (`firstFailing`), `anyMatch` (`anyoneFailing`), `reduce(0.0, Double::sum)` (`sumOfPercentages`). `flatMap` turns "students with many records" into one flat stream of records (`AttendanceAlertService.findAlerts`).

## 10. Collectors (`PerformanceReportService`)
| Collector | Where / result |
|---|---|
| `toList()` | `flatten` – all (student, subject) scores |
| `toSet()` | `subjectsInUse` – distinct subjects |
| `joining(", ")` | `studentNamesBySubject`, `rankedNames` |
| `groupingBy(subject)` | per-subject reports |
| `partitioningBy(pass?)` | `passFailCount` – exactly two groups: true / false |
| `counting()` | downstream collector: size of each group |
| `summarizingDouble(total)` | count, sum, min, average, max per subject in one pass |
Also `mapping`, `maxBy`, `minBy`. Shown on the *Performance Analytics* page and in the *Performance summary* report.

## 11. Generics
* `Repository<ID extends Comparable<ID>, T>`: **generic class** with two type parameters; `ID extends Comparable<ID>` is a **bounded type** (needed for the sorted `TreeMap`). `new TreeMap<>()` uses the **diamond operator**.
* **Type safety:** `Repository<String, Student>` rejects a `ParentDetails` at compile time and `get()` needs no cast. Used for real in `TaskMonitor` (`Repository<String, TaskInfo>`); tests use `Student`, `Integer`/`String`.
* **Generic methods:** `GenericUtils.maxOf(Collection<? extends E>)` with `E extends Comparable<? super E>`.
* **Wildcards:** `? extends T` = read only (`storeAll`), `? super T` = write only (`copyInto`) – "PECS: producer extends, consumer super". `Collection<?>` = any type.
* `Dao<K,T>` is a generic interface implemented with different types by each DAO.

## 12. File handling
| Task | Classes |
|---|---|
| Write/read a file as raw **bytes** | `FileOutputStream`, `FileInputStream` (`TextFiles.writeBytes/readBytes`, reports are written this way) |
| Copy any file | 4 KB buffer loop until `read()` returns -1 (`TextFiles.copyFile`) |
| Write/read **text** | `FileWriter` + `BufferedWriter` (`newLine()`), `FileReader` + `BufferedReader` (`readLine()`) |
| Split text into words and numbers | `StreamTokenizer` (`MarksTokenImporter`) – quotes keep `"Data Structures"` together, `#` starts a comment |
| CSV import | `StudentCsvService`: every line is validated, a bad line is reported with its number and skipped |
Everything uses **try-with-resources**, so files are closed even when an exception occurs. Import safety: the uploaded text is stored in `reports/imports/`, a backup of the current students is written first, an existing student keeps its name and marks (only parent details change).

## 13. Parent contact management
* Model: `ParentDetails` (immutable) held by `Student` (`has-a`). Validation (`StudentCsvService.buildParentDetails` + `Validator`): names letters/space/`.'-`, phone 10–13 digits with optional `+`, alternate phone optional.
* Storage: MySQL table `parent_details`, or `data/parents.csv` in CSV mode. Registering a student with parents is one `save()` = one transaction.
* Privacy: parent data is **never** returned by the old (public) addresses. Only addresses that call `requireLogin()` return it; without a cookie they answer 401. Test `FeatureIntegrationTest` checks that no phone number or parent name appears in any public answer.
* Login: `AuthService` stores salted PBKDF2 hashes (never plain passwords), compares with `MessageDigest.isEqual` (constant time), issues a 256-bit random token in an `HttpOnly; SameSite=Strict` cookie, locks a user for 60 s after 5 wrong passwords.

## 14. Attendance alert system
* `AttendanceAlertService.findAlerts` – stream over every student's subject records, `filter(r -> r.getAttendancePercent() < threshold)`. **It uses the stored percentage (0–100), not the "attendance marks out of 10".** Tests: 60% → alert showing 60 (not 6); 80% → no alert.
* Exactly 75% is *not* an alert (strictly below).
* Threshold: `AttendanceSettings` (default 75, range 1–100, saved in `data/settings.properties`, `volatile`).
* UI: banner on Overview + sidebar badge (count only, public), full list with parent contacts only after login; search by student/roll/parent, subject filter, *Profile* button, *Contact Parent* = `<a href="tel:...">` – it only opens the phone dialer; the program never calls or sends anything.

## 15. Viva questions and simple answers

**Threads**
1. *Why `wait()` inside a `while` and not `if`?* The thread must re-check the condition after waking (another thread may have changed it; spurious wake-ups exist).
2. *Why must `wait()`/`notify()` be inside `synchronized`?* The thread must own the object's monitor; otherwise `IllegalMonitorStateException`.
3. *What does `wait()` do with the lock?* It releases the lock and sleeps; it takes the lock again before continuing.
4. *`notify()` vs `notifyAll()`?* `notify` wakes one random waiting thread, `notifyAll` wakes all. With producers and consumers on one monitor, `notify` may wake the wrong kind, so we use `notifyAll`.
5. *`sleep()` vs `wait()`?* `sleep` keeps the lock and is time based; `wait` releases the lock and needs a notify (or timeout).
6. *What is a guarded block?* A loop that waits until a condition is true before continuing.
7. *What is producer–consumer?* Producers create work, consumers process it, a shared bounded buffer connects them; producer waits when full, consumer waits when empty.
8. *What is a deadlock and how did you avoid it?* Threads wait for each other's locks in a circle. We use one lock per object, never hold two locks, and `close()` releases waiting consumers.
9. *What is a race condition?* Result depends on thread timing when threads change shared data without synchronization. Fixed with `synchronized`.
10. *What does `volatile` do?* Guarantees visibility of a variable between threads; it does not make `x++` atomic (use `AtomicInteger`).
11. *Why daemon threads for consumers?* They do not keep the JVM alive when the main program ends.
12. *Why snapshot instead of using live objects?* Threads would see half-changed data; a copy taken under the lock is consistent.
13. *Thread states you can show?* `Thread.getState()`: NEW, RUNNABLE, BLOCKED, WAITING, TIMED_WAITING, TERMINATED – the test shows `WAITING` for a blocked producer.

**Executors**
14. *Why a thread pool?* Creating threads is expensive; a pool reuses a fixed number and queues extra tasks.
15. *Runnable vs Callable?* Runnable returns nothing and cannot throw checked exceptions; Callable returns a value and may throw.
16. *What is a Future?* A handle to a result that is not ready yet; `get()` waits for it; `isDone()`, `cancel()`.
17. *What if the task throws?* `get()` throws `ExecutionException` wrapping it.
18. *`shutdown()` vs `shutdownNow()`?* `shutdown` finishes queued tasks; `shutdownNow` interrupts running tasks. `awaitTermination` waits for the finish.
19. *`scheduleAtFixedRate` vs `schedule`?* Repeating vs one time after a delay.

**JDBC**
20. *Steps of a JDBC program?* Load driver → get Connection → create (Prepared)Statement → execute → process ResultSet → close (try-with-resources).
21. *Statement vs PreparedStatement?* Prepared uses `?` placeholders, is precompiled and prevents SQL injection.
22. *`executeQuery` vs `executeUpdate`?* Query returns a `ResultSet` (SELECT); update returns the number of changed rows (INSERT/UPDATE/DELETE/DDL).
23. *Why `setAutoCommit(false)`?* To group several statements into one transaction; then `commit()` or `rollback()`.
24. *What does `rollback()` do?* Undoes all changes since the last commit.
25. *What is DAO?* A class that hides all SQL of one table behind simple methods.
26. *Difference between `DatabaseMetaData` and `ResultSetMetaData`?* Database-level vs query-result-level information.
27. *Why do JDBC column indexes start at 1?* Convention of the JDBC API.
28. *What is `ON DELETE CASCADE`?* Deleting the parent row automatically deletes dependent rows.
29. *How is the database upgraded safely?* Migrations with `IF NOT EXISTS` and a `schema_version` table.
30. *What is SQL injection?* Input that changes the meaning of an SQL command; prevented by parameter binding.
31. *What if MySQL is not running?* `Main` catches `DataStorageException` and falls back to CSV storage.

**Lambda / Streams / Collectors**
32. *What is a functional interface?* An interface with one abstract method (`@FunctionalInterface`).
33. *Predicate, Function, Consumer, Supplier?* boolean test; transform; use without result; produce without input.
34. *What is a method reference?* Short form of a lambda that calls an existing method, `Student::getName`.
35. *Are streams lazy?* Yes, intermediate operations run only when a terminal operation is called.
36. *`map` vs `flatMap`?* `map` one-to-one; `flatMap` one-to-many and flattens.
37. *Why does `max()` return `Optional`?* The stream may be empty.
38. *`groupingBy` vs `partitioningBy`?* Any number of groups by key vs exactly two (true/false).
39. *Can a stream be reused?* No, it is consumed by the terminal operation.
40. *Stream vs loop?* Same result (see `countAtLeast` vs `countAtLeastWithLoop`); streams read like a description of the task.

**Generics / Files**
41. *Why generics?* Compile-time type safety and no casts, one class for many types.
42. *`? extends T` vs `? super T`?* Read from vs write into a collection.
43. *Why `ID extends Comparable<ID>`?* So IDs can be sorted by the `TreeMap`.
44. *Byte stream vs character stream?* Bytes (`InputStream/OutputStream`) for any data; characters (`Reader/Writer`) for text with encoding.
45. *Why `BufferedReader`?* Reads blocks and gives `readLine()`; far fewer disk operations.
46. *What does try-with-resources do?* Calls `close()` automatically, even after exceptions.
47. *What is `StreamTokenizer` good for?* Splitting text into words/numbers/quoted strings; we use it for the marks file.

**Project**
48. *How do you protect parent contact data?* Login required for every address that returns it; HttpOnly cookie; hashed passwords; public addresses never contain it (tested).
49. *Why use attendance percentage and not the 10 attendance marks?* The college rule is about percentage; marks are a derived score and would give wrong results (tested with 60% and 80%).
50. *How does "Contact Parent" work?* A `tel:` link; the browser/phone decides to open a dialer; nothing is dialled automatically.
51. *What did you change in the old code and why?* Small additions only; the one real change is `JdbcDataStore.save()` (safe sync instead of delete-all) because deleting all students would delete the new parent rows.
52. *What is NOT tested?* Real MySQL (tested with a fake driver instead) – be honest about this in the viva and demonstrate with `JdbcLiveTest` if MySQL is installed.

## 16. Demo script (5 minutes)
1. `./run.sh` → open `http://localhost:8080/dashboard.html` → *Students* → **Load sample data**.
2. Overview shows the red warning "2 students below 75%". Click it → login `teacher / teacher123`.
3. *Low Attendance Alerts*: search "Kabir", change the required % to 80 and back, click **Contact Parent**.
4. *Parent Contacts*: search "S105", **Edit**, save. Show the invalid phone error.
5. *Background Tasks*: queue 4 reports quickly → watch QUEUED → RUNNING → COMPLETED and the thread names; open a downloaded report.
6. Explain `BoundedBuffer` and `AnalyticsTaskService` using section 5–6 of this guide.
7. *Reports & Export*: export CSV, import `docs/sample_data/students_with_parents.csv`.
