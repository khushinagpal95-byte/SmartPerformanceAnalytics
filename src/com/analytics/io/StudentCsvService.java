package com.analytics.io;

import com.analytics.exception.DataStorageException;
import com.analytics.model.ParentDetails;
import com.analytics.model.Student;
import com.analytics.service.StudentManager;
import com.analytics.util.Validator;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * CSV import / export of students (with optional parent details) using character streams.
 *
 *   rollNo,name,fatherName,motherName,parentPhone,alternatePhone
 *
 * Every imported line is VALIDATED first; a bad line is reported and skipped, good lines are still imported.
 * Names cannot contain commas (see Validator), so simple comma splitting is enough.
 */
public class StudentCsvService {
    public static final String HEADER = "rollNo,name,fatherName,motherName,parentPhone,alternatePhone";

    // ================= export =================

    /** The CSV as text (used for downloads). */
    public String toCsv(Collection<Student> students) {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (Student s : students) {
            sb.append(line(s)).append('\n');
        }
        return sb.toString();
    }

    /** Writes the CSV file with FileWriter + BufferedWriter. */
    public void exportToFile(Collection<Student> students, Path file) throws IOException {
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        try (BufferedWriter out = new BufferedWriter(new FileWriter(file.toFile(), StandardCharsets.UTF_8))) {
            out.write(HEADER);
            out.newLine();
            for (Student s : students) {
                out.write(line(s));
                out.newLine();
            }
        }
    }

    private String line(Student s) {
        ParentDetails p = s.getParentDetails();
        return p == null
                ? String.join(",", s.getRollNo(), s.getName(), "", "", "", "")
                : String.join(",", s.getRollNo(), s.getName(), p.getFatherName(), p.getMotherName(),
                        p.getParentPhone(), p.hasAlternatePhone() ? p.getAlternatePhone() : "");
    }

    // ================= import =================

    /** Parsed students + messages, before anything is stored. */
    public static class ParsedFile {
        public final List<Student> students = new ArrayList<>();
        public final ImportResult result = new ImportResult();
    }

    /** Reads a CSV file with FileReader + BufferedReader (try-with-resources closes it). */
    public ParsedFile parseFile(Path file) throws IOException {
        try (BufferedReader in = new BufferedReader(new FileReader(file.toFile(), StandardCharsets.UTF_8))) {
            return parse(in);
        }
    }

    public ParsedFile parseText(String text) throws IOException {
        try (Reader reader = new StringReader(text); BufferedReader in = new BufferedReader(reader)) {
            return parse(in);
        }
    }

    private ParsedFile parse(BufferedReader in) throws IOException {
        ParsedFile parsed = new ParsedFile();
        Set<String> seen = new HashSet<>();
        String line;
        int lineNo = 0;
        while ((line = in.readLine()) != null) {
            lineNo++;
            if (line.trim().isEmpty() || (lineNo == 1 && line.trim().toLowerCase().startsWith("rollno"))) {
                continue; // blank line or header
            }
            parsed.result.lineRead();
            try {
                Student s = parseLine(line);
                if (!seen.add(s.getRollNo())) {
                    parsed.result.addError(lineNo, "roll number " + s.getRollNo() + " appears twice in the file");
                    continue;
                }
                parsed.students.add(s);
            } catch (IllegalArgumentException e) {
                parsed.result.addError(lineNo, e.getMessage());
            }
        }
        return parsed;
    }

    private Student parseLine(String line) {
        String[] p = line.split(",", -1);
        if (p.length < 2) {
            throw new IllegalArgumentException("expected at least rollNo,name");
        }
        String roll = p[0].trim().toUpperCase();
        String name = p[1].trim();
        if (!Validator.isValidRollNo(roll)) {
            throw new IllegalArgumentException("roll number must be 3-15 letters or digits");
        }
        if (!Validator.isValidName(name)) {
            throw new IllegalArgumentException("invalid student name \"" + name + "\"");
        }
        Student s = new Student(roll, name);
        String father = col(p, 2);
        String mother = col(p, 3);
        String phone = col(p, 4);
        String alt = col(p, 5);
        if (!father.isEmpty() || !mother.isEmpty() || !phone.isEmpty() || !alt.isEmpty()) {
            s.setParentDetails(buildParentDetails(roll, father, mother, phone, alt));
        }
        return s;
    }

    private String col(String[] p, int i) {
        return i < p.length ? p[i].trim() : "";
    }

    /**
     * Validates and builds ParentDetails. Used by the CSV import AND by the web API, so the rules are the same
     * everywhere. Throws IllegalArgumentException with a message the teacher can read.
     */
    public static ParentDetails buildParentDetails(String roll, String father, String mother, String phone, String alt) {
        if (father == null || !Validator.isValidParentName(father)) {
            throw new IllegalArgumentException("Father's name must be 2-40 characters: letters, spaces, . ' - only.");
        }
        if (mother == null || !Validator.isValidParentName(mother)) {
            throw new IllegalArgumentException("Mother's name must be 2-40 characters: letters, spaces, . ' - only.");
        }
        if (phone == null || !Validator.isValidPhone(phone)) {
            throw new IllegalArgumentException("Parent phone must be 10-13 digits (optional + at the start).");
        }
        String altClean = null;
        if (alt != null && !alt.trim().isEmpty()) {
            if (!Validator.isValidPhone(alt)) {
                throw new IllegalArgumentException("Alternate phone must be 10-13 digits (optional + at the start).");
            }
            altClean = Validator.normalizePhone(alt);
        }
        return new ParentDetails(roll, father.trim(), mother.trim(), Validator.normalizePhone(phone), altClean);
    }

    /**
     * Imports a CSV file into the manager. New students are added; a student that already exists is NOT changed
     * (name and marks stay), only its parent details are updated when the file contains them.
     */
    public ImportResult importIntoManager(Path file, StudentManager manager) throws IOException, DataStorageException {
        return store(parseFile(file), manager);
    }

    public ImportResult store(ParsedFile parsed, StudentManager manager) throws DataStorageException {
        int[] counts = manager.importStudents(parsed.students);   // {added, parentsUpdated, skipped}
        parsed.result.setAdded(counts[0]);
        parsed.result.setUpdated(counts[1]);
        parsed.result.setSkipped(counts[2]);
        return parsed.result;
    }
}
