package com.analytics.model;

/**
 * Parent / guardian contact details of ONE student (one-to-one with Student, linked by the roll number).
 * The alternate phone number is optional (null when not given).
 * Objects are immutable: to change the details, create a new ParentDetails and set it on the student.
 */
public class ParentDetails {
    private final String rollNo;
    private final String fatherName;
    private final String motherName;
    private final String parentPhone;
    private final String alternatePhone; // optional, may be null

    public ParentDetails(String rollNo, String fatherName, String motherName,
                         String parentPhone, String alternatePhone) {
        this.rollNo = rollNo;
        this.fatherName = fatherName;
        this.motherName = motherName;
        this.parentPhone = parentPhone;
        this.alternatePhone = (alternatePhone == null || alternatePhone.isBlank()) ? null : alternatePhone;
    }

    public String getRollNo() {
        return rollNo;
    }

    public String getFatherName() {
        return fatherName;
    }

    public String getMotherName() {
        return motherName;
    }

    public String getParentPhone() {
        return parentPhone;
    }

    /** May be null. */
    public String getAlternatePhone() {
        return alternatePhone;
    }

    public boolean hasAlternatePhone() {
        return alternatePhone != null;
    }

    @Override
    public String toString() {
        return "ParentDetails[" + rollNo + ": " + fatherName + " / " + motherName + "]";
    }
}
