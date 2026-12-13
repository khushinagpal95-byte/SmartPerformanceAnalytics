// Smart Performance Analytics - home page
// Fills the "Live class snapshot" box with the real numbers from the Java program (/api/dashboard).
// If the program cannot be reached the numbers simply stay as "-".

const snapshotIds = { students: 'snap-students', subjects: 'snap-subjects', average: 'snap-average', pass: 'snap-pass' };

async function loadSnapshot() {
  try {
    const res = await fetch('/api/dashboard');
    if (!res.ok) throw new Error('bad answer');
    const d = await res.json();
    document.getElementById(snapshotIds.students).textContent = d.students;
    document.getElementById(snapshotIds.subjects).textContent = d.subjects;
    document.getElementById(snapshotIds.average).textContent = d.studentsWithMarks ? d.classAverage.toFixed(1) + '%' : '-';
    document.getElementById(snapshotIds.pass).textContent = d.studentsWithMarks ? d.passPercentage.toFixed(1) + '%' : '-';
    document.getElementById('snap-storage').textContent = 'Storage: ' + d.storage;
  } catch (e) {
    document.getElementById('snap-storage').textContent =
      'Numbers appear here when the Java program is running (open http://localhost:8080).';
  }
}

loadSnapshot();
