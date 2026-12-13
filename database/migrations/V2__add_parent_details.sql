-- V2: parent / guardian details. Adds ONE new table. No existing table or row is touched or deleted.
CREATE TABLE IF NOT EXISTS parent_details (
    roll_no VARCHAR(15) PRIMARY KEY, father_name VARCHAR(40) NOT NULL, mother_name VARCHAR(40) NOT NULL,
    parent_phone VARCHAR(15) NOT NULL, alternate_phone VARCHAR(15) NULL,
    FOREIGN KEY (roll_no) REFERENCES students(roll_no) ON DELETE CASCADE);
