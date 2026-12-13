package com.analytics.service;

import com.analytics.model.ParentDetails;

/** One row of the "Low Attendance Alerts" list: one student, one subject below the required attendance. */
public record AttendanceAlert(String rollNo, String studentName, String subject,
                              double attendance, double required, ParentDetails parent) {

    /** How many percentage points the student is short of the requirement. */
    public double shortage() {
        return required - attendance;
    }

    public String status() {
        return "Attendance Shortage";
    }
}
