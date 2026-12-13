-- V1: the tables of the original project. Safe to run on a database that already has them (IF NOT EXISTS).
CREATE TABLE IF NOT EXISTS students (roll_no VARCHAR(15) PRIMARY KEY, name VARCHAR(40) NOT NULL);
CREATE TABLE IF NOT EXISTS subjects (subject_name VARCHAR(30) PRIMARY KEY);
CREATE TABLE IF NOT EXISTS marks (
    roll_no VARCHAR(15) NOT NULL, subject_name VARCHAR(30) NOT NULL,
    assessment DOUBLE NOT NULL, assignment DOUBLE NOT NULL, attendance DOUBLE NOT NULL,
    PRIMARY KEY (roll_no, subject_name),
    FOREIGN KEY (roll_no) REFERENCES students(roll_no) ON DELETE CASCADE,
    FOREIGN KEY (subject_name) REFERENCES subjects(subject_name) ON DELETE CASCADE);
