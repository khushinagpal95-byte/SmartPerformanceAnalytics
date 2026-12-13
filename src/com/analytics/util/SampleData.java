package com.analytics.util;

import com.analytics.exception.InvalidMarksException;
import com.analytics.model.Student;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Demo data so the tool can be shown without typing everything in. */
public final class SampleData {
    private SampleData() {
    }

    private static final String[] SUBJECTS = {"Java", "Mathematics", "Physics", "Data Structures"};

    // roll number, name, then {assessment, assignment, attendance} for each subject above
    private static final Object[][] DATA = {
        {"S101", "Aarav Sharma",  new double[][]{{62, 18, 92}, {58, 17, 88}, {55, 15, 85}, {64, 19, 95}}},
        {"S102", "Diya Verma",    new double[][]{{68, 20, 98}, {66, 19, 96}, {63, 18, 94}, {67, 20, 99}}},
        {"S103", "Kabir Singh",   new double[][]{{45, 14, 76}, {40, 12, 72}, {38, 13, 70}, {47, 15, 80}}},
        {"S104", "Meera Nair",    new double[][]{{55, 16, 84}, {60, 17, 90}, {52, 15, 82}, {58, 16, 86}}},
        {"S105", "Rohan Gupta",   new double[][]{{30, 10, 60}, {28, 9, 58}, {25, 8, 55}, {33, 11, 62}}},
        {"S106", "Sneha Kapoor",  new double[][]{{62, 18, 92}, {58, 17, 88}, {55, 15, 85}, {64, 19, 95}}},
    };

    // roll number -> {father, mother, phone, alternate phone or ""}  (made-up demo numbers, not real people)
    private static final String[][] PARENTS = {
        {"S101", "Rajesh Sharma", "Sunita Sharma", "9876500101", "9876500111"},
        {"S102", "Anil Verma", "Pooja Verma", "9876500102", ""},
        {"S103", "Harpreet Singh", "Manjit Kaur", "9876500103", "9876500113"},
        {"S104", "Suresh Nair", "Lakshmi Nair", "9876500104", ""},
        {"S105", "Vikram Gupta", "Anita Gupta", "9876500105", "9876500115"},
        {"S106", "Sanjay Kapoor", "Rekha Kapoor", "9876500106", ""},
    };

    public static List<String> getSubjects() {
        return new ArrayList<>(Arrays.asList(SUBJECTS));
    }

    /** Builds the sample students (nothing is saved here). */
    public static List<Student> createStudents() throws InvalidMarksException {
        List<Student> list = new ArrayList<>();
        for (Object[] row : DATA) {
            Student s = new Student((String) row[0], (String) row[1]);
            double[][] marks = (double[][]) row[2];
            for (int i = 0; i < SUBJECTS.length; i++) {
                s.putRecord(new com.analytics.model.SubjectRecord(
                        SUBJECTS[i], marks[i][0], marks[i][1], marks[i][2]));
            }
            for (String[] p : PARENTS) {
                if (p[0].equals(s.getRollNo())) {
                    s.setParentDetails(new com.analytics.model.ParentDetails(p[0], p[1], p[2], p[3], p[4]));
                }
            }
            list.add(s);
        }
        return list;
    }
}
