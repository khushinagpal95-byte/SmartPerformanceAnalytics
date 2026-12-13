package com.analytics.service;

/** The kinds of report a teacher can ask for. */
public enum ReportType {
    CLASS_REPORT("Class report", "class_report"),
    PERFORMANCE_SUMMARY("Performance summary", "performance_summary"),
    ATTENDANCE_REPORT("Attendance report", "attendance_report"),
    LOW_ATTENDANCE_REPORT("Low attendance report", "low_attendance_report");

    private final String label;
    private final String filePrefix;

    ReportType(String label, String filePrefix) {
        this.label = label;
        this.filePrefix = filePrefix;
    }

    public String getLabel() {
        return label;
    }

    public String getFilePrefix() {
        return filePrefix;
    }

    /** Accepts "class_report", "CLASS_REPORT" ... Throws IllegalArgumentException for unknown text. */
    public static ReportType parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("Please choose a report type.");
        }
        for (ReportType t : values()) {
            if (t.name().equalsIgnoreCase(text.trim()) || t.filePrefix.equalsIgnoreCase(text.trim())) {
                return t;
            }
        }
        throw new IllegalArgumentException("Unknown report type: " + text);
    }
}
