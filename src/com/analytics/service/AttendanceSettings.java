package com.analytics.service;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * The minimum attendance (default 75%) that the college requires. The teacher can change it on the dashboard;
 * the value is kept in a small text file (data/settings.properties) so it survives a restart.
 * "volatile" makes a new value visible to the background threads at once.
 */
public class AttendanceSettings {
    public static final double DEFAULT_THRESHOLD = 75.0;
    private static final String KEY = "attendance.threshold";

    private volatile double threshold = DEFAULT_THRESHOLD;
    private final Path file; // null = keep in memory only

    public AttendanceSettings(Path file) {
        this.file = file;
        load();
    }

    /** Settings that are not saved (used by unit tests). */
    public static AttendanceSettings inMemory(double threshold) {
        AttendanceSettings s = new AttendanceSettings(null);
        s.threshold = threshold;
        return s;
    }

    public double getThreshold() {
        return threshold;
    }

    /** Validates (1 - 100) and saves. */
    public void setThreshold(double value) throws IOException {
        if (Double.isNaN(value) || value < 1 || value > 100) {
            throw new IllegalArgumentException("Attendance threshold must be between 1 and 100.");
        }
        this.threshold = value;
        save();
    }

    private void load() {
        if (file == null || !Files.exists(file)) {
            return;
        }
        Properties props = new Properties();
        try (BufferedReader in = new BufferedReader(new FileReader(file.toFile()))) {
            props.load(in);
            threshold = Double.parseDouble(props.getProperty(KEY, String.valueOf(DEFAULT_THRESHOLD)).trim());
            if (threshold < 1 || threshold > 100) {
                threshold = DEFAULT_THRESHOLD;
            }
        } catch (IOException | NumberFormatException e) {
            System.out.println("  [warning] could not read " + file + ", using " + DEFAULT_THRESHOLD + "%");
            threshold = DEFAULT_THRESHOLD;
        }
    }

    private void save() throws IOException {
        if (file == null) {
            return;
        }
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        Properties props = new Properties();
        props.setProperty(KEY, String.valueOf(threshold));
        try (BufferedWriter out = new BufferedWriter(new FileWriter(file.toFile()))) {
            props.store(out, "Smart Performance Analytics settings");
        }
    }
}
