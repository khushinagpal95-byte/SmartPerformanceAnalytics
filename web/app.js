// Smart Performance Analytics - teacher dashboard
// This script talks to the Java program through the /api/... addresses (see ApiHandler.java).

const $ = (id) => document.getElementById(id);

let currentPage = 'overview';
let allStudents = [];          // last list of students received from Java (used by the search box)
let attendanceLimit = 75;      // replaced by the value sent from Java
let pendingMarksRoll = null;
let pendingParentSearch = null; // roll number to search for when the Parents page opens
let session = { loggedIn: false };   // set when "Enter marks" is clicked inside the student popup

// ======================= small helper functions =======================

// Makes text safe to put inside HTML
function esc(text) {
  return String(text).replace(/[&<>"']/g, (c) =>
    ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

function gradeBadge(grade) {
  return `<span class="badge g-${esc(grade.replace('+', 'p'))}">${esc(grade)}</span>`;
}

// Shows a small message in the top-right corner
let toastTimer;
function toast(message, isError) {
  const box = $('toast');
  box.textContent = message;
  box.className = isError ? 'toast error' : 'toast';
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => box.classList.add('hidden'), 4000);
}

// GET request, returns the JSON sent by Java
async function getJson(url) {
  const res = await fetch(url);
  const data = await res.json();
  if (!res.ok) throw httpError(res, data);
  return data;
}

// Error object that remembers the HTTP status (401 = login needed)
function httpError(res, data) {
  const e = new Error(data.error || 'Request failed');
  e.status = res.status;
  return e;
}

// POST request with form fields, returns the JSON sent by Java
async function postJson(url, fields) {
  const res = await fetch(url, { method: 'POST', body: new URLSearchParams(fields) });
  const data = await res.json();
  if (!res.ok) throw httpError(res, data);
  return data;
}

// Runs an action and shows any error as a message instead of breaking the page
async function safely(action) {
  try {
    await action();
  } catch (e) {
    if (e.status === 401) {                 // not logged in: show the login window
      await refreshSession();
      openLogin();
      toast(e.message, true);
      return;
    }
    const offline = e instanceof TypeError;
    toast(offline ? 'Cannot reach the server. Is the Java program running?' : e.message, true);
  }
}

function fillSelect(select, items, valueOf, labelOf, selected) {
  select.innerHTML = items
    .map((item) => `<option value="${esc(valueOf(item))}">${esc(labelOf(item))}</option>`)
    .join('');
  if (selected && items.some((item) => valueOf(item) === selected)) {
    select.value = selected;
  }
}

// ======================= page switching =======================

const loaders = {
  overview: loadOverview,
  students: loadStudents,
  subjects: loadSubjects,
  marks: loadMarksPage,
  attendance: loadAttendance,
  ranking: loadRanking,
  summary: loadSummary,
  reports: loadReports,
  analytics: loadAnalytics,
  parents: loadParents,
  alerts: loadAlerts,
  tasks: loadTasks,
};

// Which menu link is highlighted for each section ("summary" belongs to Rankings)
const navKeyOf = {
  overview: 'dashboard', students: 'students', subjects: 'subjects', marks: 'assessments',
  attendance: 'attendance', ranking: 'rankings', summary: 'rankings', reports: 'reports',
  analytics: 'dashboard', parents: 'dashboard', alerts: 'dashboard', tasks: 'dashboard',
};
const pageTitles = {
  overview: 'Class Overview', students: 'Students', subjects: 'Subjects', marks: 'Assessments',
  attendance: 'Attendance', ranking: 'Rankings', summary: 'Subject Summary', reports: 'Reports',
  analytics: 'Performance Analytics', parents: 'Parent Contacts', alerts: 'Low Attendance Alerts', tasks: 'Background Tasks',
};

function showPage(name) {
  currentPage = name;
  document.querySelectorAll('.page').forEach((p) => p.classList.remove('active'));
  $('page-' + name).classList.add('active');
  setActiveNav(navKeyOf[name]);                       // function from site.js
  document.querySelectorAll('.side-link').forEach((a) =>
    a.classList.toggle('active', a.dataset.side === (name === 'summary' ? 'ranking' : name)));
  if (name !== 'tasks') stopTaskPolling();
  document.title = pageTitles[name] + ' - Smart Performance Analytics';
  window.scrollTo(0, 0);
  safely(loaders[name]);
}

// Section name from the address, e.g. dashboard.html#students -> "students" (unknown name -> overview)
function pageFromHash() {
  const name = location.hash.slice(1);
  return loaders[name] ? name : 'overview';
}

// Opens a section from code: changing the #part also keeps the browser Back button working
function goTo(name) {
  if (location.hash === '#' + name) showPage(name);
  else location.hash = name;
}

window.addEventListener('hashchange', () => showPage(pageFromHash()));

// On a phone every table row becomes a small card; each cell needs its column name for that.
// This copies the column names from the table header into the cells whenever a table is redrawn.
function labelTables(root) {
  root.querySelectorAll('table').forEach((table) => {
    const heads = Array.from(table.querySelectorAll('thead th')).map((th) => th.textContent.trim());
    table.querySelectorAll('tbody tr').forEach((row) => {
      Array.from(row.children).forEach((cell, i) => {
        if (cell.colSpan === 1) cell.setAttribute('data-label', heads[i] || '');
      });
    });
  });
}
let labelTimer;
new MutationObserver(() => {
  cancelAnimationFrame(labelTimer);
  labelTimer = requestAnimationFrame(() => labelTables(document.body));
}).observe(document.body, { childList: true, subtree: true });

// ======================= overview =======================

async function loadOverview() {
  const d = await getJson('/api/dashboard');
  attendanceLimit = d.attendanceLimit;
  $('storage-label').textContent = d.storage;
  $('empty-banner').classList.toggle('hidden', d.students > 0);

  $('stat-students').textContent = d.students;
  $('stat-subjects').textContent = d.subjects;
  $('stat-average').textContent = d.studentsWithMarks ? d.classAverage.toFixed(1) + '%' : '-';
  $('stat-pass').textContent = d.studentsWithMarks ? d.passPercentage.toFixed(1) + '%' : '-';
  $('stat-lowatt').textContent = d.lowAttendanceCount || 0;
  showAlertIndicators(d.lowAttendanceCount || 0, d.attendanceThreshold || d.attendanceLimit);

  // top performers
  $('top-list').innerHTML = d.top.length
    ? d.top.map((t) => `
        <div class="top-item">
          <span class="rank-${t.rank}">#${t.rank}</span>
          <span class="top-name">${esc(t.name)}</span>
          <span>${t.percentage.toFixed(1)}%</span>
          ${gradeBadge(t.grade)}
        </div>`).join('')
    : '<div class="empty">No marks entered yet.</div>';

  // grade distribution (bar length = number of students)
  const maxCount = Math.max(1, ...d.gradeDistribution.map((g) => g.count));
  $('grade-bars').innerHTML = d.gradeDistribution.map((g) => `
    <div class="bar-row">
      <span class="bar-label">${gradeBadge(g.grade)}</span>
      <div class="bar-track"><div class="bar-fill" style="width:${g.count / maxCount * 100}%"></div></div>
      <span class="bar-value">${g.count}</span>
    </div>`).join('');

  // subject averages (bar length = average out of 100)
  $('subject-bars').innerHTML = d.subjectAverages.length
    ? d.subjectAverages.map((s) => `
        <div class="bar-row">
          <span class="bar-label" title="${esc(s.subject)}">${esc(s.subject)}</span>
          <div class="bar-track"><div class="bar-fill" style="width:${s.average}%"></div></div>
          <span class="bar-value">${s.average.toFixed(1)}</span>
        </div>`).join('')
    : '<div class="empty">No subjects yet.</div>';

  // students who need attention
  $('attention-hint').textContent =
    `Average attendance below ${d.attendanceLimit}% or a failed subject (grade F).`;
  $('attention-list').innerHTML = d.attention.length
    ? d.attention.map((a) => `
        <div class="attention-item">${esc(a.name)} (${esc(a.rollNo)})<small>${esc(a.reason)}</small></div>`).join('')
    : '<div class="empty">Nobody needs attention right now.</div>';
}

async function loadSample() {
  const result = await postJson('/api/sample/load', {});
  toast(result.message);
  showPage(currentPage);
}

$('load-sample-overview').addEventListener('click', () => safely(loadSample));
$('load-sample').addEventListener('click', () => safely(async () => {
  if (!(await confirmDialog('Load sample data', 'This replaces ALL current students, subjects, marks and parent details with the sample data. Continue?', 'Yes, replace'))) return;
  await loadSample();
}));

// ======================= students =======================

async function loadStudents() {
  allStudents = await getJson('/api/students');
  renderStudents();
}

function renderStudents() {
  const filter = $('student-search').value.trim().toLowerCase();
  const rows = allStudents.filter((s) =>
    s.rollNo.toLowerCase().includes(filter) || s.name.toLowerCase().includes(filter));

  if (rows.length === 0) {
    $('student-rows').innerHTML =
      `<tr><td colspan="9" class="empty">${allStudents.length ? 'No student matches your search.' : 'No students yet. Register one above.'}</td></tr>`;
    return;
  }
  $('student-rows').innerHTML = rows.map((s) => {
    const hasMarks = s.subjectCount > 0;
    return `
      <tr>
        <td>${esc(s.rollNo)}</td>
        <td>${esc(s.name)}</td>
        <td>${s.subjectCount}</td>
        <td>${hasMarks ? s.total.toFixed(2) : '-'}</td>
        <td>${hasMarks ? s.percentage.toFixed(2) + '%' : '-'}</td>
        <td class="${hasMarks && s.attendance < attendanceLimit ? 'low' : ''}">${hasMarks ? s.attendance.toFixed(1) + '%' : '-'}</td>
        <td>${gradeBadge(s.grade)}</td>
        <td>${hasMarks ? '#' + s.rank : '-'}</td>
        <td class="actions">
          <button class="link-btn" data-action="view" data-roll="${esc(s.rollNo)}">View</button>
          <button class="link-btn" data-action="parents" data-roll="${esc(s.rollNo)}">Parents</button>
          <button class="link-btn" data-action="rename" data-roll="${esc(s.rollNo)}">Rename</button>
          <button class="link-btn danger" data-action="delete" data-roll="${esc(s.rollNo)}">Delete</button>
        </td>
      </tr>`;
  }).join('');
}

$('student-search').addEventListener('input', renderStudents);

$('student-form').addEventListener('submit', (event) => {
  event.preventDefault();
  safely(async () => {
    const fields = { roll: $('new-roll').value, name: $('new-name').value };
    const parentValues = { father: $('new-father').value, mother: $('new-mother').value,
                           phone: $('new-phone').value, alternate: $('new-alt').value };
    if (Object.values(parentValues).some((v) => v.trim())) Object.assign(fields, parentValues);
    const result = await postJson('/api/student/add', fields);   // with parent fields the server needs a login
    toast(result.message);
    $('student-form').reset();
    await loadStudents();
  });
});

$('student-rows').addEventListener('click', (event) => {
  const button = event.target.closest('button');
  if (!button) return;
  const roll = button.dataset.roll;
  const student = allStudents.find((s) => s.rollNo === roll);

  safely(async () => {
    if (button.dataset.action === 'view') {
      await openStudent(roll);
    } else if (button.dataset.action === 'parents') {
      pendingParentSearch = roll;
      goTo('parents');
    } else if (button.dataset.action === 'rename') {
      const name = prompt('New name for ' + roll + ':', student.name);
      if (name === null) return;
      toast((await postJson('/api/student/rename', { roll, name })).message);
      await loadStudents();
    } else if (button.dataset.action === 'delete') {
      if (!(await confirmDialog('Delete student', 'Delete ' + student.name + ' (' + roll + '), all of their marks and their parent details? This cannot be undone.', 'Yes, delete'))) return;
      toast((await postJson('/api/student/delete', { roll })).message);
      await loadStudents();
    }
  });
});

// ---------- student popup ----------

async function openStudent(roll) {
  const s = await getJson('/api/student?roll=' + encodeURIComponent(roll));
  const hasMarks = s.records.length > 0;

  const rows = s.records.map((r) => `
    <tr>
      <td>${esc(r.subject)}</td>
      <td>${r.assessment.toFixed(1)}</td>
      <td>${r.assignment.toFixed(1)}</td>
      <td>${r.attendance.toFixed(1)}% (${r.attendanceMarks.toFixed(1)} marks)</td>
      <td><strong>${r.total.toFixed(2)}</strong></td>
      <td>${gradeBadge(r.grade)}</td>
      <td><button class="link-btn danger" data-delete-subject="${esc(r.subject)}">Remove</button></td>
    </tr>`).join('');

  $('modal-content').innerHTML = `
    <h2>${esc(s.name)}</h2>
    <div class="modal-meta">Roll number ${esc(s.rollNo)}</div>
    ${hasMarks ? `
      <div class="modal-summary">
        <div>Rank<strong>#${s.rank}</strong></div>
        <div>Total<strong>${s.total.toFixed(2)}</strong></div>
        <div>Average<strong>${s.average.toFixed(2)}</strong></div>
        <div>Percentage<strong>${s.percentage.toFixed(2)}%</strong></div>
        <div>Attendance<strong>${s.attendance.toFixed(1)}%</strong></div>
        <div>Grade<strong>${gradeBadge(s.grade)}</strong></div>
      </div>
      ${s.attention ? `<p class="low">Needs attention: ${esc(s.attention)}</p>` : ''}
      <div class="table-wrap"><table>
        <thead><tr><th>Subject</th><th>Assessment /70</th><th>Assignment /20</th><th>Attendance</th><th>Total /100</th><th>Grade</th><th></th></tr></thead>
        <tbody>${rows}</tbody>
      </table></div>`
    : '<p class="empty">No marks entered for this student yet.</p>'}
    <div id="popup-parents"></div>
    <div class="button-row" style="margin-top:16px">
      <button class="btn" id="popup-enter-marks">Enter / edit marks</button>
      ${hasMarks ? `<a class="btn btn-outline" href="/api/report/student?roll=${encodeURIComponent(s.rollNo)}&download=1">Download report</a>` : ''}
    </div>`;

  $('modal').classList.remove('hidden');
  fillPopupParents(s.rollNo);

  $('popup-enter-marks').onclick = () => {
    pendingMarksRoll = s.rollNo;
    closeModal();
    goTo('marks');
  };
  $('modal-content').querySelectorAll('[data-delete-subject]').forEach((button) => {
    button.onclick = () => safely(async () => {
      const subject = button.dataset.deleteSubject;
      if (!(await confirmDialog('Remove marks', 'Remove ' + s.name + "'s marks in " + subject + '?', 'Yes, remove'))) return;
      toast((await postJson('/api/marks/delete', { roll: s.rollNo, subject })).message);
      await openStudent(s.rollNo);
      if (currentPage === 'students') await loadStudents();
    });
  });
}

function closeModal() {
  $('modal').classList.add('hidden');
}
$('modal-close').addEventListener('click', closeModal);
$('modal').addEventListener('click', (event) => { if (event.target === $('modal')) closeModal(); });
document.addEventListener('keydown', (event) => { if (event.key === 'Escape') closeModal(); });

// ======================= subjects =======================

async function loadSubjects() {
  const subjects = await getJson('/api/subjects');
  $('subject-rows').innerHTML = subjects.length
    ? subjects.map((s) => `
        <tr>
          <td>${esc(s.name)}</td>
          <td>${s.students}</td>
          <td class="actions"><button class="link-btn danger" data-subject="${esc(s.name)}">Delete</button></td>
        </tr>`).join('')
    : '<tr><td colspan="3" class="empty">No subjects yet. Add one above.</td></tr>';
}

$('subject-form').addEventListener('submit', (event) => {
  event.preventDefault();
  safely(async () => {
    toast((await postJson('/api/subject/add', { name: $('new-subject').value })).message);
    $('subject-form').reset();
    await loadSubjects();
  });
});

$('subject-rows').addEventListener('click', async (event) => {
  const button = event.target.closest('button');
  if (!button) return;
  const name = button.dataset.subject;
  if (!(await confirmDialog('Delete subject', 'Delete the subject ' + name + '? All marks entered in it will be removed too.', 'Yes, delete'))) return;
  safely(async () => {
    toast((await postJson('/api/subject/delete', { name })).message);
    await loadSubjects();
  });
});

// ======================= enter marks =======================

async function loadMarksPage() {
  const [students, subjects] = await Promise.all([getJson('/api/students'), getJson('/api/subjects')]);

  fillSelect($('marks-student'), students, (s) => s.rollNo,
    (s) => s.rollNo + ' - ' + s.name, pendingMarksRoll || $('marks-student').value);
  pendingMarksRoll = null;
  fillSelect($('marks-subject'), subjects, (s) => s.name, (s) => s.name, $('marks-subject').value);

  $('marks-hint').textContent =
    !students.length ? 'Add a student first (Students page).'
    : !subjects.length ? 'Add a subject first (Subjects page).'
    : '';
  $('marks-result').classList.add('hidden');
  await refreshMarksForm();
}

// Shows the marks already saved for the selected student and fills the form if this subject has marks
async function refreshMarksForm() {
  const roll = $('marks-student').value;
  const subject = $('marks-subject').value;
  if (!roll) {
    $('marks-rows').innerHTML = '<tr><td colspan="6" class="empty">No student selected.</td></tr>';
    $('marks-table-title').textContent = 'Marks entered';
    return;
  }
  const s = await getJson('/api/student?roll=' + encodeURIComponent(roll));
  $('marks-table-title').textContent = 'Marks entered for ' + s.name;

  const record = s.records.find((r) => r.subject === subject);
  $('marks-assessment').value = record ? record.assessment : '';
  $('marks-assignment').value = record ? record.assignment : '';
  $('marks-attendance').value = record ? record.attendance : '';

  $('marks-rows').innerHTML = s.records.length
    ? s.records.map((r) => `
        <tr class="clickable" data-subject="${esc(r.subject)}">
          <td>${esc(r.subject)}</td>
          <td>${r.assessment.toFixed(1)}</td>
          <td>${r.assignment.toFixed(1)}</td>
          <td>${r.attendance.toFixed(1)}%</td>
          <td><strong>${r.total.toFixed(2)}</strong></td>
          <td>${gradeBadge(r.grade)}</td>
        </tr>`).join('')
    : '<tr><td colspan="6" class="empty">No marks entered for this student yet.</td></tr>';
}

$('marks-student').addEventListener('change', () => safely(refreshMarksForm));
$('marks-subject').addEventListener('change', () => safely(refreshMarksForm));

// clicking a row of the table selects that subject for editing
$('marks-rows').addEventListener('click', (event) => {
  const row = event.target.closest('tr[data-subject]');
  if (row) {
    $('marks-subject').value = row.dataset.subject;
    safely(refreshMarksForm);
  }
});

$('marks-form').addEventListener('submit', (event) => {
  event.preventDefault();
  $('marks-result').classList.add('hidden'); // do not leave an old "Saved" message on screen
  safely(async () => {
    const result = await postJson('/api/marks/save', {
      roll: $('marks-student').value,
      subject: $('marks-subject').value,
      assessment: $('marks-assessment').value,
      assignment: $('marks-assignment').value,
      attendance: $('marks-attendance').value,
    });
    $('marks-result').innerHTML =
      `${esc(result.message)} Subject total: <strong>${result.total.toFixed(2)} / 100</strong> &nbsp; Grade: ${gradeBadge(result.grade)}`;
    $('marks-result').classList.remove('hidden');
    await refreshMarksForm();
  });
});

// ======================= attendance =======================

async function loadAttendance() {
  const [students, dashboard] = await Promise.all([getJson('/api/students'), getJson('/api/dashboard')]);
  attendanceLimit = dashboard.attendanceLimit;

  const tracked = students.filter((s) => s.subjectCount > 0);
  const low = tracked.filter((s) => s.attendance < attendanceLimit);
  const average = tracked.reduce((sum, s) => sum + s.attendance, 0) / (tracked.length || 1);

  $('att-tracked').textContent = tracked.length;
  $('att-average').textContent = tracked.length ? average.toFixed(1) + '%' : '-';
  $('att-low').textContent = low.length;
  $('att-hint').textContent =
    `Average of the attendance entered for each subject. Students below ${attendanceLimit}% are highlighted.`;

  $('attendance-rows').innerHTML = students.length
    ? students.map((s) => {
        const hasMarks = s.subjectCount > 0;
        const isLow = hasMarks && s.attendance < attendanceLimit;
        return `
          <tr>
            <td>${esc(s.rollNo)}</td>
            <td>${esc(s.name)}</td>
            <td>${s.subjectCount}</td>
            <td class="${isLow ? 'low' : ''}">${hasMarks ? s.attendance.toFixed(1) + '%' : '-'}</td>
            <td>${!hasMarks ? 'Not entered' : isLow ? 'Below ' + attendanceLimit + '%' : 'OK'}</td>
            <td class="actions">
              <button class="link-btn" data-action="view" data-roll="${esc(s.rollNo)}">View</button>
              <button class="link-btn" data-action="update" data-roll="${esc(s.rollNo)}">Update</button>
            </td>
          </tr>`;
      }).join('')
    : '<tr><td colspan="6" class="empty">No students yet. Register one on the Students page.</td></tr>';
}

$('attendance-rows').addEventListener('click', (event) => {
  const button = event.target.closest('button');
  if (!button) return;
  const roll = button.dataset.roll;
  if (button.dataset.action === 'view') {
    safely(() => openStudent(roll));
  } else {
    pendingMarksRoll = roll;          // the Assessments page opens with this student selected
    goTo('marks');
  }
});

// ======================= ranking and summary =======================

async function loadRanking() {
  const ranks = await getJson('/api/ranking');
  $('ranking-rows').innerHTML = ranks.length
    ? ranks.map((r) => `
        <tr>
          <td class="rank-${r.rank}">#${r.rank}</td>
          <td>${esc(r.rollNo)}</td>
          <td>${esc(r.name)}</td>
          <td>${r.total.toFixed(2)}</td>
          <td>${r.percentage.toFixed(2)}%</td>
          <td>${gradeBadge(r.grade)}</td>
        </tr>`).join('')
    : '<tr><td colspan="6" class="empty">No marks entered yet.</td></tr>';
}

async function loadSummary() {
  const stats = await getJson('/api/summary');
  $('summary-rows').innerHTML = stats.length
    ? stats.map((s) => `
        <tr>
          <td><strong>${esc(s.subject)}</strong></td>
          <td>${s.students}</td>
          <td>${s.students ? s.average.toFixed(2) : '-'}</td>
          <td>${s.students ? s.highest.toFixed(2) : '-'}</td>
          <td>${s.students ? s.lowest.toFixed(2) : '-'}</td>
          <td>${s.students ? s.passPercentage.toFixed(1) + '%' : '-'}</td>
          <td>${esc(s.topper)}</td>
        </tr>`).join('')
    : '<tr><td colspan="7" class="empty">No subjects yet.</td></tr>';
}

// ======================= reports =======================

async function loadReports() {
  updateExportLock();
  const [students, dashboard] = await Promise.all([getJson('/api/students'), getJson('/api/dashboard')]);
  fillSelect($('report-student'), students, (s) => s.rollNo,
    (s) => s.rollNo + ' - ' + s.name, $('report-student').value);
  updateStudentDownload();

  // downloads only make sense once some marks exist
  const noData = dashboard.studentsWithMarks === 0;
  ['download-class', 'download-csv', 'download-student'].forEach((id) =>
    $(id).classList.toggle('disabled', noData));
  if (noData) {
    $('report-preview').textContent = 'No marks entered yet, so there is nothing to report.';
  }
}

function updateStudentDownload() {
  const roll = $('report-student').value;
  $('download-student').href = '/api/report/student?roll=' + encodeURIComponent(roll) + '&download=1';
}
$('report-student').addEventListener('change', updateStudentDownload);

// Shows a text report from Java inside the dark preview box
async function previewReport(url) {
  const res = await fetch(url);
  if (!res.ok) {
    const data = await res.json();
    throw new Error(data.error || 'Could not create the report');
  }
  $('report-preview').textContent = await res.text();
}

$('preview-class').addEventListener('click', () => safely(() => previewReport('/api/report/class')));
$('preview-student').addEventListener('click', () => safely(() => {
  const roll = $('report-student').value;
  if (!roll) throw new Error('Choose a student first.');
  return previewReport('/api/report/student?roll=' + encodeURIComponent(roll));
}));

// ======================= start =======================
// the storage name (MySQL / CSV) is shown on every section, so load it once here
safely(async () => { $('storage-label').textContent = (await getJson('/api/dashboard')).storage; });

// ======================= confirmation dialog =======================

// Shows our own "Are you sure?" window. Returns a Promise: true = confirmed, false = cancelled.
function confirmDialog(title, text, yesLabel) {
  return new Promise((resolve) => {
    $('confirm-title').textContent = title;
    $('confirm-text').textContent = text;
    $('confirm-yes').textContent = yesLabel || 'Yes';
    $('confirm-modal').classList.remove('hidden');
    $('confirm-no').focus();
    const done = (answer) => {
      $('confirm-modal').classList.add('hidden');
      $('confirm-yes').onclick = $('confirm-no').onclick = null;
      resolve(answer);
    };
    $('confirm-yes').onclick = () => done(true);
    $('confirm-no').onclick = () => done(false);
  });
}

// ======================= login / session =======================

async function refreshSession() {
  try {
    session = await getJson('/api/session');
  } catch (e) {
    session = { loggedIn: false };
  }
  $('login-btn').classList.toggle('hidden', session.loggedIn);
  $('logout-btn').classList.toggle('hidden', !session.loggedIn);
  $('auth-user').classList.toggle('hidden', !session.loggedIn);
  $('auth-user').textContent = session.loggedIn ? session.user + ' (' + session.role.toLowerCase() + ')' : '';
  updateExportLock();
}

function openLogin() {
  $('login-error').classList.add('hidden');
  $('login-modal').classList.remove('hidden');
  $('login-user').focus();
}
function closeLogin() { $('login-modal').classList.add('hidden'); }

$('login-btn').addEventListener('click', openLogin);
$('login-close').addEventListener('click', closeLogin);
document.querySelectorAll('[data-open-login]').forEach((b) => b.addEventListener('click', openLogin));

$('login-form').addEventListener('submit', async (event) => {
  event.preventDefault();
  try {
    await postJson('/api/login', { username: $('login-user').value, password: $('login-pass').value });
    $('login-form').reset();
    closeLogin();
    await refreshSession();
    toast('Logged in.');
    showPage(currentPage);
  } catch (e) {
    $('login-error').textContent = e.message;
    $('login-error').classList.remove('hidden');
  }
});

$('logout-btn').addEventListener('click', () => safely(async () => {
  await postJson('/api/logout', {});
  await refreshSession();
  toast('Logged out.');
  showPage(currentPage);
}));

function updateExportLock() {
  const el = $('export-locked');
  if (el) el.classList.toggle('hidden', session.loggedIn);
  document.querySelectorAll('#export-card a.btn, #export-card button, #export-card input').forEach((x) => {
    x.classList.toggle('disabled', !session.loggedIn);
  });
}

// ======================= low attendance indicators =======================

function showAlertIndicators(count, required) {
  $('alert-badge').textContent = count;
  $('alert-badge').classList.toggle('hidden', count === 0);
  $('alert-banner').classList.toggle('hidden', count === 0);
  $('alert-banner-text').textContent =
    `${count} student${count === 1 ? ' is' : 's are'} below the required ${required}% attendance.`;
}

// the sidebar badge should also be right on other pages
async function refreshAlertBadge() {
  try {
    const d = await getJson('/api/dashboard');
    showAlertIndicators(d.lowAttendanceCount || 0, d.attendanceThreshold || d.attendanceLimit);
  } catch (e) { /* the badge is optional */ }
}

// ======================= parent details =======================

function phoneLink(phone, label) {
  return phone ? `<a class="btn btn-small call" href="tel:${esc(phone)}">${esc(label || 'Contact Parent')}</a>` : '';
}

async function fillPopupParents(roll) {
  const box = $('popup-parents');
  if (!session.loggedIn) {
    box.innerHTML = '<p class="hint">Log in as a teacher to see parent contact details.</p>';
    return;
  }
  try {
    const p = await getJson('/api/parent?roll=' + encodeURIComponent(roll));
    box.innerHTML = p.hasDetails ? `
      <h3 style="margin-top:16px">Parent / guardian</h3>
      <div class="modal-summary">
        <div>Father<strong>${esc(p.fatherName)}</strong></div>
        <div>Mother<strong>${esc(p.motherName)}</strong></div>
        <div>Phone<strong>${esc(p.parentPhone)}</strong></div>
        <div>Alternate<strong>${esc(p.alternatePhone || '-')}</strong></div>
      </div>
      ${phoneLink(p.parentPhone)}`
      : '<p class="hint">No parent details entered yet. Add them on the Parent Contacts page.</p>';
  } catch (e) { box.innerHTML = ''; }
}

async function loadParents() {
  $('parents-locked').classList.toggle('hidden', session.loggedIn);
  $('parents-body').classList.toggle('hidden', !session.loggedIn);
  if (!session.loggedIn) return;
  if (pendingParentSearch) { $('parent-search').value = pendingParentSearch; pendingParentSearch = null; }
  await searchParents();
}

async function searchParents() {
  const q = $('parent-search').value.trim();
  const rows = await getJson('/api/parents/search?q=' + encodeURIComponent(q));
  $('parent-rows').innerHTML = rows.length ? rows.map((p) => `
    <tr>
      <td>${esc(p.rollNo)}</td><td>${esc(p.name)}</td>
      <td>${p.hasDetails ? esc(p.fatherName) : '<span class="hint">not entered</span>'}</td>
      <td>${p.hasDetails ? esc(p.motherName) : '-'}</td>
      <td>${p.hasDetails ? esc(p.parentPhone) : '-'}</td>
      <td>${p.alternatePhone ? esc(p.alternatePhone) : '-'}</td>
      <td class="actions">
        <button class="link-btn" data-edit-parent="${esc(p.rollNo)}">${p.hasDetails ? 'Edit' : 'Add'}</button>
        ${p.hasDetails ? phoneLink(p.parentPhone) : ''}
      </td>
    </tr>`).join('') : '<tr><td colspan="7" class="empty">No student found.</td></tr>';
}

let parentSearchTimer;
$('parent-search').addEventListener('input', () => {
  clearTimeout(parentSearchTimer);
  parentSearchTimer = setTimeout(() => safely(searchParents), 250);
});

$('parent-rows').addEventListener('click', (event) => {
  const b = event.target.closest('[data-edit-parent]');
  if (b) safely(() => openParentEditor(b.dataset.editParent));
});

async function openParentEditor(roll) {
  const p = await getJson('/api/parent?roll=' + encodeURIComponent(roll));
  $('modal-content').innerHTML = `
    <h2>Parent details &ndash; ${esc(p.name)}</h2>
    <div class="modal-meta">Roll number ${esc(p.rollNo)}</div>
    <form id="parent-form">
      <div class="form-row">
        <label>Father's name <input id="pf-father" required maxlength="40" value="${esc(p.fatherName || '')}"></label>
        <label>Mother's name <input id="pf-mother" required maxlength="40" value="${esc(p.motherName || '')}"></label>
      </div>
      <div class="form-row">
        <label>Parent / guardian phone <input id="pf-phone" required maxlength="15" inputmode="tel" value="${esc(p.parentPhone || '')}"></label>
        <label>Alternate phone (optional) <input id="pf-alt" maxlength="15" inputmode="tel" value="${esc(p.alternatePhone || '')}"></label>
      </div>
      <button class="btn" type="submit">Save parent details</button>
    </form>`;
  $('modal').classList.remove('hidden');
  $('parent-form').addEventListener('submit', (event) => {
    event.preventDefault();
    safely(async () => {
      const r = await postJson('/api/parent/save', { roll, father: $('pf-father').value, mother: $('pf-mother').value,
        phone: $('pf-phone').value, alternate: $('pf-alt').value });
      toast(r.message);
      closeModal();
      await searchParents();
    });
  });
}

// ======================= low attendance alerts =======================

async function loadAlerts() {
  $('alerts-locked').classList.toggle('hidden', session.loggedIn);
  $('alerts-body').classList.toggle('hidden', !session.loggedIn);
  if (!session.loggedIn) return;
  const subjects = await getJson('/api/subjects');
  const chosen = $('alert-subject').value;
  $('alert-subject').innerHTML = '<option value="">All subjects</option>' +
    subjects.map((s) => `<option>${esc(s.name)}</option>`).join('');
  $('alert-subject').value = chosen;
  await refreshAlerts();
}

async function refreshAlerts() {
  const q = encodeURIComponent($('alert-search').value.trim());
  const subject = encodeURIComponent($('alert-subject').value);
  const d = await getJson(`/api/alerts?q=${q}&subject=${subject}`);
  $('al-students').textContent = d.totalStudents;
  $('al-count').textContent = d.totalAlerts;
  $('al-required').textContent = d.threshold + '%';
  if (document.activeElement !== $('threshold-input')) $('threshold-input').value = d.threshold;
  $('alert-rows').innerHTML = d.alerts.length ? d.alerts.map((a) => `
    <tr>
      <td><strong>${esc(a.name)}</strong><br><small>Roll ${esc(a.rollNo)}</small></td>
      <td>${esc(a.subject)}</td>
      <td class="low">${a.attendance.toFixed(1)}%</td>
      <td>${a.required.toFixed(0)}%</td>
      <td><span class="shortage">&#9888; ${esc(a.status)}</span><br><small>short by ${a.shortage.toFixed(1)} points</small></td>
      <td>${a.hasParent ? esc(a.fatherName) + '<br><small>' + esc(a.motherName) + '</small>' : '-'}</td>
      <td>${a.hasParent ? esc(a.parentPhone) : '<small>not entered</small>'}</td>
      <td class="actions">
        <button class="link-btn" data-profile="${esc(a.rollNo)}">Profile</button>
        ${a.hasParent ? phoneLink(a.parentPhone) : `<button class="link-btn" data-add-parent="${esc(a.rollNo)}">Add parent</button>`}
      </td>
    </tr>`).join('')
    : `<tr><td colspan="8" class="empty">${d.totalAlerts ? 'No alert matches your search.' : 'Nobody is below the required attendance.'}</td></tr>`;
}

let alertTimer;
$('alert-search').addEventListener('input', () => {
  clearTimeout(alertTimer);
  alertTimer = setTimeout(() => safely(refreshAlerts), 250);
});
$('alert-subject').addEventListener('change', () => safely(refreshAlerts));
$('alert-rows').addEventListener('click', (event) => {
  const b = event.target.closest('button');
  if (!b) return;
  if (b.dataset.profile) safely(() => openStudent(b.dataset.profile));
  if (b.dataset.addParent) safely(() => openParentEditor(b.dataset.addParent));
});
$('threshold-form').addEventListener('submit', (event) => {
  event.preventDefault();
  safely(async () => {
    toast((await postJson('/api/settings/attendance', { threshold: $('threshold-input').value })).message);
    await refreshAlerts();
    refreshAlertBadge();
  });
});

// ======================= performance analytics =======================

async function loadAnalytics() {
  $('pa-subjects').innerHTML = '<tr><td colspan="7" class="loading"><span class="spinner"></span> Calculating...</td></tr>';
  const d = await getJson('/api/analytics/performance');
  const any = d.studentsWithMarks > 0;
  $('pa-average').textContent = any ? d.classAverage.toFixed(1) + '%' : '-';
  $('pa-passfail').textContent = any ? d.passed + ' / ' + d.failed : '-';
  $('pa-attendance').textContent = any ? d.averageAttendance.toFixed(1) + '%' : '-';
  $('pa-highlow').textContent = any ? d.highest.toFixed(1) + ' / ' + d.lowest.toFixed(1) : '-';
  const maxG = Math.max(1, ...d.grades.map((g) => g.count));
  $('pa-grades').innerHTML = d.grades.length ? d.grades.map((g) => `
    <div class="bar-row"><span class="bar-label">${gradeBadge(g.grade)}</span>
    <div class="bar-track"><div class="bar-fill" style="width:${g.count / maxG * 100}%"></div></div>
    <span class="bar-value">${g.count}</span></div>`).join('') : '<div class="empty">No marks yet.</div>';
  const maxB = Math.max(1, ...d.attendanceBands.map((b) => b.count));
  $('pa-bands').innerHTML = d.attendanceBands.length ? d.attendanceBands.map((b) => `
    <div class="bar-row"><span class="bar-label" title="${esc(b.band)}">${esc(b.band)}</span>
    <div class="bar-track"><div class="bar-fill" style="width:${b.count / maxB * 100}%"></div></div>
    <span class="bar-value">${b.count}</span></div>`).join('') : '<div class="empty">No attendance yet.</div>';
  $('pa-subjects').innerHTML = d.subjects.length ? d.subjects.map((s) => `
    <tr><td>${esc(s.subject)}</td><td>${s.students}</td><td>${s.average.toFixed(1)}</td><td>${s.highest.toFixed(1)}</td>
    <td>${s.lowest.toFixed(1)}</td><td>${esc(s.topper)}</td><td>${esc(s.students_list)}</td></tr>`).join('')
    : '<tr><td colspan="7" class="empty">No marks entered yet.</td></tr>';
  await runStudentQuery();
}

async function runStudentQuery() {
  const params = new URLSearchParams({ q: $('pq-text').value, grade: $('pq-grade').value,
    minPct: $('pq-min').value, sort: $('pq-sort').value, limit: $('pq-limit').value });
  const d = await getJson('/api/analytics/students?' + params);
  const keep = $('pq-grade').value;
  $('pq-grade').innerHTML = '<option value="">All</option>' + d.grades.map((g) => `<option>${esc(g)}</option>`).join('');
  $('pq-grade').value = keep;
  $('pq-hint').textContent = `${d.matches} student(s) match. Topper: ${d.topper}.`;
  $('pq-rows').innerHTML = d.students.length ? d.students.map((s) => `
    <tr><td>${esc(s.rollNo)}</td><td>${esc(s.name)}</td><td>${s.percentage.toFixed(2)}%</td>
    <td>${s.attendance.toFixed(1)}%</td><td>${gradeBadge(s.grade)}</td></tr>`).join('')
    : '<tr><td colspan="5" class="empty">No student matches.</td></tr>';
}
['pq-text', 'pq-min'].forEach((id) => $(id).addEventListener('input', () => safely(runStudentQuery)));
['pq-grade', 'pq-sort', 'pq-limit'].forEach((id) => $(id).addEventListener('change', () => safely(runStudentQuery)));

// ======================= background tasks =======================

let taskTimer = null;
function stopTaskPolling() { if (taskTimer) { clearInterval(taskTimer); taskTimer = null; } }

async function loadTasks() {
  $('tasks-locked').classList.toggle('hidden', session.loggedIn);
  await refreshTasks();
  stopTaskPolling();
  taskTimer = setInterval(() => safely(refreshTasks), 2000);   // the page keeps itself up to date
  loadDbInfo();
}

async function refreshTasks() {
  const d = await getJson('/api/tasks');
  $('tk-active').textContent = d.counts.queued + ' / ' + d.counts.running;
  $('tk-done').textContent = d.counts.completed;
  $('tk-failed').textContent = d.counts.failed;
  $('tk-queue').textContent = d.queue.size + '/' + d.queue.capacity;
  $('tk-pool').textContent = `Thread pool: ${d.pool.size} worker threads, ${d.pool.active} busy, ${d.pool.completed} tasks done.`;
  $('tk-queue-info').textContent = `Report queue: ${d.queue.produced} produced, ${d.queue.consumed} consumed by ${d.queue.consumers} consumer threads.`;
  $('tk-scheduler').textContent = d.scheduler.periodSeconds
    ? `Automatic scan every ${d.scheduler.periodSeconds} s (${d.scheduler.runs} run(s) so far).` : 'Automatic scan is off.';
  $('task-rows').innerHTML = d.tasks.length ? d.tasks.map((t) => `
    <tr>
      <td>${esc(t.id)}</td>
      <td>${esc(t.type)}<br><small>${esc(t.mechanism)}</small></td>
      <td>${esc(t.thread)}</td>
      <td><span class="pill ${esc(t.status)}">${t.status === 'RUNNING' ? '<span class="spinner"></span> ' : ''}${esc(t.status)}</span></td>
      <td>${esc(t.submitted)}${t.durationMs >= 0 ? '<br><small>' + t.durationMs + ' ms</small>' : ''}</td>
      <td>${esc(t.result || '')}</td>
      <td>${t.file ? `<a href="/api/tasks/file?id=${esc(t.id)}">Download</a>` : ''}</td>
    </tr>`).join('') : '<tr><td colspan="7" class="empty">No tasks yet. Start one above.</td></tr>';
  labelTables($('task-rows').closest('table').parentElement);
}

async function loadDbInfo() {
  if (!session.loggedIn) { $('db-info').textContent = 'Log in to see database details.'; return; }
  try {
    const d = await getJson('/api/db/info');
    $('db-info').innerHTML = d.connected ? `
      <p><strong>${esc(d.product)} ${esc(d.productVersion)}</strong> &middot; driver ${esc(d.driver)} ${esc(d.driverVersion)} &middot; JDBC ${d.jdbcMajor}</p>
      <div class="table-wrap"><table class="mini-table"><thead><tr><th>Table</th><th>Rows</th><th>Columns</th></tr></thead>
      <tbody>${d.tables.map((t) => `<tr><td>${esc(t.name)}</td><td>${t.rows}</td><td>${esc(t.columns)}</td></tr>`).join('')}</tbody></table></div>`
      : esc(d.message);
  } catch (e) { $('db-info').textContent = e.message; }
}

document.querySelectorAll('[data-task]').forEach((b) => b.addEventListener('click', () => safely(async () => {
  toast((await postJson('/api/tasks/' + b.dataset.task, {})).message);
  await refreshTasks();
})));
$('task-queue-report').addEventListener('click', () => safely(async () => {
  toast((await postJson('/api/tasks/report', { type: $('task-report-type').value })).message);
  await refreshTasks();
}));
$('task-direct-report').addEventListener('click', () => safely(async () => {
  toast((await postJson('/api/tasks/report-direct', { type: $('task-report-type').value })).message);
  await refreshTasks();
}));
$('task-schedule-on').addEventListener('click', () => safely(async () => {
  toast((await postJson('/api/tasks/schedule', { seconds: $('task-seconds').value })).message);
  await refreshTasks();
}));
$('task-schedule-off').addEventListener('click', () => safely(async () => {
  toast((await postJson('/api/tasks/schedule', { enable: '0' })).message);
  await refreshTasks();
}));

// ======================= backup and import =======================

$('backup-btn').addEventListener('click', () => safely(async () => {
  toast((await postJson('/api/backup', {})).message);
}));

function readFileText(input) {
  return new Promise((resolve, reject) => {
    const file = input.files[0];
    if (!file) { reject(new Error('Choose a file first.')); return; }
    const reader = new FileReader();
    reader.onload = () => resolve(reader.result);
    reader.onerror = () => reject(new Error('Could not read the file.'));
    reader.readAsText(file);
  });
}

async function runImport(url, input) {
  const result = await postJson(url, { content: await readFileText(input) });
  toast(result.message);
  const box = $('import-result');
  box.textContent = result.message + (result.errors.length ? '\n\nRejected lines:\n' + result.errors.join('\n') : '');
  box.classList.remove('hidden');
}
$('import-students-btn').addEventListener('click', () => safely(() => runImport('/api/import/students', $('import-students-file'))));
$('import-marks-btn').addEventListener('click', () => safely(() => runImport('/api/import/marks', $('import-marks-file'))));

// ======================= start =======================

// the session is checked first, so every page knows whether the teacher is logged in
refreshSession().then(() => { showPage(pageFromHash()); refreshAlertBadge(); });
