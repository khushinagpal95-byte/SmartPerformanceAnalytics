# Smart Performance Analytics Tool

**Course:** Programming in Java (25CSE0202) | **Evaluation:** CE3 – Project Milestone | **Project No.:** 16
**Team:** _<Group number>_ — _<Member 1 (roll no.)>, <Member 2>, <Member 3>, <Member 4>_

A Java application with a **web dashboard for teachers**. It stores student marks, assignment scores and
attendance, then calculates totals, averages, percentages and grades, ranks students, shows subject-wise
summaries and exports reports. Data is saved in **MySQL through JDBC** (or in CSV files when MySQL is not available).

| Home page | Dashboard overview |
|---|---|
| ![Home](docs/screenshots/home.png) | ![Overview](docs/screenshots/overview.png) |

| Enter marks | Mobile menu |
|---|---|
| ![Enter marks](docs/screenshots/enter-marks.png) | ![Mobile menu](docs/screenshots/mobile-menu.png) |

More screenshots: `docs/screenshots/` (home page, students, attendance, ranking, reports, and tablet / mobile views).

---

## 1. Problem Statement

Teachers usually keep student marks, assignment scores and attendance in separate registers or spreadsheets.
Totalling, grading, ranking and comparing subjects by hand is slow and error-prone, and mistakes such as a mark
above the maximum go unnoticed.

**Intended users:** class teachers / faculty coordinators who need a quick, reliable view of class performance.
**Need addressed:** one tool that validates entered data, computes results consistently, highlights students who
need attention and produces ready-to-share reports.

## 2. Objectives and Scope

| # | Measurable objective | Status |
|---|----------------------|--------|
| O1 | Register students (unique roll number + name) and manage subjects | Done |
| O2 | Record assessment marks, assignment scores and attendance per student per subject | Done |
| O3 | Reject invalid input (non-numeric, out of range, duplicate roll number) with clear messages | Done |
| O4 | Calculate subject total (out of 100), student total, average and percentage automatically | Done |
| O5 | Assign a letter grade (O, A+, A, B+, B, C, F) through a replaceable grading policy | Done |
| O6 | Rank students (equal percentages share a rank) | Done |
| O7 | Subject-wise summary: average, highest, lowest, pass %, topper | Done |
| O8 | Export reports: class report (.txt), student report (.txt), ranking (.csv) | Done |
| O9 | Teacher dashboard in HTML/CSS/JavaScript connected to the Java backend | Done |
| O10 | Persist data in MySQL using JDBC (CSV fallback) | Code written; **see "Testing status" – not yet run against a real MySQL server** |

**Marks model (per subject, total = 100):** assessment 70 + assignment 20 + attendance 10
(attendance marks = attendance % ÷ 10).
**Overall percentage** = average of the student's subject totals.
**Grades:** O ≥ 90, A+ ≥ 80, A ≥ 70, B+ ≥ 60, B ≥ 50, C ≥ 40, F < 40.
**Needs attention:** average attendance below 75% or a failed subject (grade F).

**Out of scope:** user login, several classes/semesters, editing the weightage of marks from the screen.

## 3. How the Parts Fit Together

```
 Browser (web/index.html = home page, web/dashboard.html + app.js = dashboard, style.css + site.js shared)
        |   fetch()  -> /api/students, /api/marks/save, ...   (JSON over HTTP)
        v
 Java web server  (com.analytics.web: WebServer, ApiHandler, StaticFileHandler)
        |
        v
 StudentManager  +  AnalyticsService  +  ReportExporter       (the same classes the console menu uses)
        |
        v
 DataStore interface  ->  JdbcDataStore (MySQL)   or   CsvDataStore (files in data/)
```

The web server is the `com.sun.net.httpserver` package that comes with the JDK, so no extra libraries are needed
except the MySQL driver. The browser never calculates anything: totals, grades and ranks all come from Java.

### Package structure
```
src/com/analytics
├── Main.java                 entry point: reads config, picks MySQL or CSV, starts dashboard or console
├── model/                    Person (abstract) → Student, SubjectRecord, Grade (enum), Reportable (interface)
├── exception/                InvalidMarksException, StudentNotFoundException,
│                             DuplicateStudentException, DataStorageException
├── service/                  StudentManager, AnalyticsService, GradingPolicy (interface),
│                             StandardGradingPolicy, RankEntry, SubjectStats
├── storage/                  DataStore (interface), JdbcDataStore (MySQL), CsvDataStore (files)
├── util/                     Validator, ReportExporter, SampleData
├── web/                      WebServer, ApiHandler, StaticFileHandler, JsonUtil
└── ui/                       ConsoleMenu (optional text interface)
web/                          index.html (home page), dashboard.html + app.js (dashboard),
                              style.css and site.js (shared by both), home.js, favicon.svg
config/app.properties         database and port settings
database/schema.sql           MySQL tables (the program also creates them automatically)
tests/                        AnalyticsTests (unit), IntegrationTest (whole application over HTTP)
```

### Database tables (MySQL)
| Table | Columns |
|-------|---------|
| `students` | `roll_no` (primary key), `name` |
| `subjects` | `subject_name` (primary key) |
| `marks` | `roll_no`, `subject_name`, `assessment`, `assignment`, `attendance` — primary key (`roll_no`, `subject_name`), foreign keys to the two tables above |

**Design choice:** every change saves the complete data in **one JDBC transaction** (delete all rows, insert all rows;
if anything fails the transaction is rolled back). This keeps the code short and always consistent, and is fast
enough for a class-sized amount of data. See "Pending work" for the alternative.

## 4. Course Concepts Used

| Syllabus topic | Where it is used |
|----------------|------------------|
| Classes, objects, constructors, `this` | `Student`, `SubjectRecord`, all service classes |
| `static` | `Student.studentCount`, `SubjectRecord.MAX_*` constants, `AnalyticsService.ATTENDANCE_LIMIT`, `Validator`, `SampleData` |
| Inheritance & polymorphism | `Student extends Person` (overrides `getRole()`); `GradingPolicy` and `DataStore` have interchangeable implementations |
| Abstraction / interfaces | `Person` (abstract), `Reportable`, `GradingPolicy`, `DataStore` |
| Enums | `Grade` |
| Collections | `TreeMap`, `TreeSet`, `LinkedHashMap`, `HashMap`, `ArrayList`, `EnumMap`, `Comparator` sorting |
| Multi-dimensional arrays | `AnalyticsService.buildMarksMatrix()` builds a `double[][]` (student × subject) for the subject statistics; `SampleData` |
| Strings, `StringBuilder`, formatting | `ReportExporter`, `JsonUtil`, `Validator.normalizeSubject()`, regular-expression checks |
| Wrapper classes | `Double.valueOf` in `Validator`, `Integer::sum` in `AnalyticsService` |
| Exception handling | custom checked exceptions, `try / catch / finally`, multi-catch, `throws`, try-with-resources, transaction rollback |
| JDBC | `JdbcDataStore`: `DriverManager`, `PreparedStatement`, batch inserts, transactions (`commit` / `rollback`), `ResultSet` |
| File persistence | `CsvDataStore` (NIO `Files`, `BufferedReader` / `BufferedWriter`) |
| Networking / web | `WebServer`, `ApiHandler` (HTTP server, request parameters, JSON responses) |
| Testing & validation | `Validator`, `tests/AnalyticsTests.java`, `tests/IntegrationTest.java` |

## 5. Setup and Run

### Requirements
* **JDK 17 or newer** (`javac -version` should work in a terminal)
* A web browser
* **MySQL 8** and the MySQL connector jar — *optional*; without them the program uses CSV files automatically

### Option A – run with CSV files (no database, works immediately)
1. In `config/app.properties` set `db.enabled=false` (or just leave it: if MySQL is not reachable the program says so and uses CSV files).
2. Run `run.bat` (Windows) or `./run.sh` (Linux / Mac).
3. Open **http://localhost:8080** in your browser. The home page opens first; click **Get Started** to go to the dashboard.

### Option B – run with MySQL
1. Install **MySQL Community Server 8** and make sure it is running. Remember the password of the `root` user.
2. Download the **MySQL Connector/J** jar (see `lib/README.txt`) and copy `mysql-connector-j-<version>.jar` into the `lib` folder.
3. Open `config/app.properties` and set `db.enabled=true`, `db.user` and `db.password` (the `db.url` normally needs no change).
   The database `smart_analytics` and its three tables are created automatically.
   (Optional: you can create them yourself with `mysql -u root -p < database/schema.sql`.)
4. Run `run.bat` / `./run.sh`. The first lines of output must say **`Connected to MySQL.`** and the dashboard shows
   **Storage: MySQL database** at the top right of every dashboard section (and under the home page's live snapshot).
   If you see `MySQL is not available: ...`, read the reason that follows (wrong password, MySQL not running, jar missing) and fix it.
5. Open **http://localhost:8080**.

To check the data in MySQL: `mysql -u root -p smart_analytics` then `SELECT * FROM marks;`

### Commands
| Task | Windows | Linux / Mac |
|------|---------|-------------|
| Compile | `build.bat` | `./build.sh` |
| Run dashboard | `run.bat` | `./run.sh` |
| Run console menu | `run.bat console` | `./run.sh console` |
| Run all tests | `run_tests.bat` | `./run_tests.sh` |

Stop the program with **Ctrl+C**. Do not run the console menu and the dashboard at the same time (they would overwrite each other's saved data).
To use another port, change `server.port` in `config/app.properties`.

## 6. Using the Website

**Home page** (`/`) – introduces the project, shows a live snapshot of the real saved data, describes the six main features
(each card opens the matching dashboard page) and has a **Get Started** button that opens the dashboard.

**Menu (same on every page).** On phones and tablets it becomes a hamburger button.

| Menu item | Opens |
|-----------|-------|
| Home | the home page |
| Dashboard | Class Overview (`dashboard.html#overview`) |
| Students | register, search, rename, delete, view a student (`#students`) |
| Subjects | add or delete subjects (`#subjects`) |
| Assessments | enter assessment marks, assignment scores and attendance (`#marks`) |
| Attendance | average attendance of every student, students below the limit highlighted (`#attendance`) |
| Rankings | class ranking (`#ranking`); the **Subject-wise summary** is opened with a button on that page (`#summary`) |
| Reports | preview or download class report, student report, ranking CSV (`#reports`) |

1. **Overview** – numbers for the whole class, top performers, grade distribution, subject averages and students who need attention. A button on an empty system loads sample data for a quick demo.
2. **Students** – register students (roll number + name), search, view a student's popup, rename or delete.
3. **Subjects** – add or delete subjects (deleting a subject removes its marks).
4. **Assessments** – pick a student and a subject, enter assessment (0–70), assignment (0–20) and attendance (0–100). If marks already exist the form is filled so they can be corrected. The total and grade are calculated and shown immediately.
5. **Attendance** – a view of the attendance already entered with the marks: class average, how many students are below the 75% limit, and a per-student table. *Update* opens the Assessments page for that student.
6. **Rankings** and **Subject Summary** – always up to date.
7. **Reports** – preview or download the class report, a student report, or the ranking as CSV (opens in Excel).

### Design notes (front end)
* **Colour palette (only these four colours are used):** Creme `#EEE4DA`, Sand `#D8C4AC`, Dusty Pink `#CBA49F`, Burgendy `#4D0E13`. They are defined once at the top of `web/style.css`; borders, shadows and hover tints are these same colours with transparency.
* Plain HTML, CSS and JavaScript only – no framework and no external files (works offline). Header and footer are written out in both `index.html` and `dashboard.html`; if you change the menu, change it in both files.
* Responsive: full menu on desktop (wider than 1100 px), hamburger menu on laptop-small/tablet/phone, two-column layouts become one column below 900 px, and below 640 px every table row is shown as a small labelled card so nothing scrolls sideways.

## 7. API Reference (used by the dashboard)

| Method | Address | Purpose |
|--------|---------|---------|
| GET | `/api/dashboard` | overview numbers, top 3, grade distribution, attention list |
| GET | `/api/students` | all students with totals, percentage, grade, rank |
| GET | `/api/student?roll=` | one student with every subject record |
| POST | `/api/student/add` · `/rename` · `/delete` | `roll`, `name` |
| GET | `/api/subjects` | subjects with number of students |
| POST | `/api/subject/add` · `/delete` | `name` |
| POST | `/api/marks/save` | `roll`, `subject`, `assessment`, `assignment`, `attendance` |
| POST | `/api/marks/delete` | `roll`, `subject` |
| GET | `/api/ranking` · `/api/summary` | rank list · subject-wise summary |
| GET | `/api/report/class` · `/api/report/student?roll=` | text reports (`&download=1` downloads) |
| GET | `/api/export/ranking.csv` | ranking as CSV |
| POST | `/api/sample/load` | replace all data with sample data |

Errors come back as `{"error": "..."}` with status 400 (invalid input), 404 (not found), 409 (duplicate) or 500 (storage problem).
The server only listens on `localhost`, and it rejects POST requests that come from another website.

## 8. Testing Status

Run `run_tests.bat` / `./run_tests.sh` to repeat the first two items.

| Test | What it covers | Result when last run |
|------|----------------|----------------------|
| `AnalyticsTests` (35 checks) | marks calculation, grade boundaries, ranking with ties, subject statistics, validation, subject/marks management, CSV save and reload | all passed |
| `IntegrationTest` (57 checks) | starts the real web server and uses it over HTTP: home page and dashboard files, registration, subjects, marks, automatic calculations, ranking, summary, reports, CSV export, edit/delete, error codes, blocked cross-site request, **data still present after a server restart** | all passed |
| Browser tests of the website (headless Chromium, 222 checks) | every menu link and section, Get Started, hamburger menu, existing features (add/rename/delete, popup, marks, reports), no horizontal overflow on desktop / laptop / tablet / phone, only the four palette colours used, no JavaScript errors | all passed (these scripts are not part of the project folder) |
| MySQL / JDBC | `JdbcDataStore` compiles. The exact SQL statements were run in SQLite (same standard SQL) and worked. | **Not run against a real MySQL server** — it was developed on a computer without MySQL. Please run Option B once and check that the first output line says `Connected to MySQL.`; report any error text you see. |
| *Upgrade tests* | see section 13 (`FeatureTests`, `JdbcMockTests`, `FeatureIntegrationTest`, optional `JdbcLiveTest`) | see `docs/test_results.txt` |

## 9. Known Limitations and Pending Work

- [ ] **MySQL not yet verified on a real server** (see above).
- [x] *(done in the upgrade)* `JdbcDataStore.save()` now compares with the database and runs only the needed `INSERT` / `UPDATE` / `DELETE` statements in one transaction.
- [ ] If saving fails (for example MySQL stops), the change is already in memory and the screen shows an error; restarting reloads the last saved state.
- [x] *(partly done in the upgrade)* Teacher/admin login now protects parent contact details, alerts, exports, imports and task start. The ORIGINAL pages (students, marks, reports) are still open to anybody on this computer, exactly as before.
- [ ] Subject weightage (70/20/10) is fixed in code. *(The 75% attendance limit is now configurable on the Low Attendance Alerts page.)*
- [ ] Students are compared by the average of the subjects entered for them, so a student with fewer subjects entered is ranked on those only.
- [ ] Idea for later: import marks from an Excel/CSV file, charts per student, semester-wise results.

## 10. Rubric Mapping (CE3 – 25 marks)

| Rubric component | Marks | Where to look |
|------------------|-------|---------------|
| Problem Statement | 3 | Section 1 |
| Objectives and Scope | 2 | Section 2 |
| Design & Prototype | 9 | Sections 3 and 6, the running dashboard, `docs/screenshots/` |
| Integration of Course Concepts | 6 | Section 4 |
| Code Quality, Progress & Documentation | 5 | Clean packages, tests (Section 8), this README, Git history, Sections 5, 8, 9 |

## 11. Milestone History

| Milestone | Work done |
|-----------|-----------|
| 1 | Console prototype: model classes, validation, calculations, ranking, summaries, CSV persistence, report export, unit tests |
| 2 | Subject management, edit/delete, automatic saving inside `StudentManager`, `DataStore` interface with `JdbcDataStore` (MySQL), web server and API, HTML/CSS/JS teacher dashboard, integration test, setup guide |
| 3 | Front-end redesign: home page, header + menu on every page, footer, Attendance page, responsive layout (hamburger menu, mobile tables), single four-colour palette. Java back end and API unchanged |

## 12. Team Contributions

| Member | Roll no. | Contribution |
|--------|----------|--------------|
| | | |

## 13. Upgrade: Second Half of the Syllabus (inter-thread communication to file handling)

The project was extended **in place**. All earlier features, URLs, packages and tests are unchanged; the original project is
kept as `SmartPerformanceAnalytics_ORIGINAL_BACKUP.zip`. The explanations for the viva are in **`docs/JAVA_VIVA_GUIDE.md`**.

### What was added

| Area | Where in the project | What it does |
|------|----------------------|--------------|
| Parent / guardian details | `model/ParentDetails`, `Student.getParentDetails()`, table `parent_details`, `io/StudentCsvService.buildParentDetails` | father, mother, phone, optional alternate phone; add while registering, view, edit, search by student name / roll number, shown in the student popup |
| Login (teacher / admin) | `security/AuthService`, `web/FeatureApi` | parent data, alerts, exports, imports and task start need a login (HttpOnly cookie, salted PBKDF2 hashes, lock after 5 wrong passwords) |
| Low Attendance Alerts | `service/AttendanceAlertService`, `AttendanceSettings`, dashboard page *Low Attendance Alerts* | every student-subject whose **stored attendance percentage** is below the threshold (default 75%, configurable); warning banner + sidebar badge; search / filter; profile link; *Contact Parent* opens `tel:` (nothing is dialled or sent automatically) |
| Inter-thread communication | `concurrent/BoundedBuffer`, `ReportQueueService` | `wait()` / `notifyAll()` guarded blocks; web thread = producer, two consumer threads build report files |
| Executors | `concurrent/AnalyticsTaskService` | fixed thread pool, `Runnable`, `Callable`, `Future.get()`, `ScheduledExecutorService`, `shutdown()` + `awaitTermination()` |
| Task monitoring | dashboard page *Background Tasks*, `concurrent/TaskMonitor`, `TaskInfo` | status (QUEUED / RUNNING / COMPLETED / FAILED), thread name, duration, download of the generated file |
| JDBC | `dao/*`, `storage/JdbcDataStore` | DAO classes, PreparedStatement everywhere, transaction with commit / rollback, migrations, `DatabaseMetaData` / `ResultSetMetaData` page |
| Lambdas / Streams / Collectors | `service/StudentQueryService`, `PerformanceReportService`, *Performance Analytics* page | filtering, sorting, paging, grouping, pass/fail partition, statistics |
| Generics | `generic/Repository`, `GenericUtils`, `dao/Dao<K,T>` | reusable repository, bounded types, wildcards |
| File handling | `io/TextFiles`, `StudentCsvService`, `MarksTokenImporter` | byte and character streams, `StreamTokenizer`, CSV import (validated line by line) and export, backup |
| Dashboard | `web/dashboard.html`, `app.js`, `style.css` | sidebar with 11 sections, login window, confirmation window before deleting, loading indicators; same colour palette |

### Login
User names: `teacher` and `admin`. Default passwords are **teacher123** / **admin123** (set your own in `config/app.properties`;
the console warns while the defaults are in use). Click **Teacher login** in the header (on a phone: the menu button, or the
*Log in* button on a locked page).

### Database upgrade (safe)
On start, `DatabaseMigrator` creates `schema_version` and applies only the missing steps: **V1** (original tables, `IF NOT EXISTS`) and
**V2** (`parent_details`). Nothing is dropped or deleted; existing student, subject and marks rows stay. The same SQL is in
`database/migrations/` and `database/schema.sql`. Students saved in CSV mode keep working: parent data goes to a new file `data/parents.csv`
(old `students.csv` / `subjects.csv` are read exactly as before).

### New API addresses
Public (like the old ones): `GET /api/session`, `GET /api/settings`, `GET /api/tasks`, `GET /api/analytics/performance`, `GET /api/analytics/students`.
`GET /api/dashboard` has three extra numbers (`attendanceThreshold`, `lowAttendanceCount`, `lowAttendanceAlerts`) - counts only.
**Login needed:** `POST /api/login`/`logout`, `GET /api/parents`, `/api/parents/search?q=`, `/api/parent?roll=`, `POST /api/parent/save`,
`POST /api/student/add` *with* `father`/`mother`/`phone`/`alternate`, `GET /api/alerts?q=&subject=`, `POST /api/settings/attendance`,
`POST /api/tasks/attendance-analysis|performance-calc|report|report-direct|schedule`, `GET /api/tasks/file?id=`,
`GET /api/export/students.csv|attendance.csv|lowattendance.csv|performance.txt`, `POST /api/import/students|marks`, `POST /api/backup`, `GET /api/db/info`.

### Running the new tests
`./run_tests.sh` (or `run_tests.bat`) builds and runs everything. Optional real-MySQL test:
`java -cp "out:out-tests:lib/*" -Ddb.url="jdbc:mysql://localhost:3306/smart_analytics_test?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true" -Ddb.user=root -Ddb.password=... JdbcLiveTest`
(the URL must contain `test`; the test overwrites that database).

### Honest status of the upgrade
- **Verified by running:** compilation, 359 automated checks (see `docs/test_results.txt`), the real application started in CSV mode, and the dashboard driven in a headless browser (all sections, login, parent edit, alerts, tasks, import/export, no JavaScript errors).
- **NOT verified against a real MySQL server** (none was available while building this). The JDBC code was tested with a fake driver (`tests/MockJdbc`) that checks the SQL text, parameter binding, commit / rollback and ResultSet mapping, but it cannot prove that MySQL accepts the SQL. Please run `JdbcLiveTest` once on your computer and tell me if anything fails.
- Cross-thread behaviour (`wait` / `notifyAll`) is tested with real threads; the "Contact Parent" button only builds a `tel:` link, so whether a dialer opens depends on the device (phones: yes; most desktops: only if a calling app is installed).
- The report queue has an artificial 300 ms delay per report (`tasks.demoDelayMs`) so the queue is visible during a demo; set it to 0 to remove it.
- The login protects the new private features only. The original pages and API addresses remain open on `localhost`, as before.
