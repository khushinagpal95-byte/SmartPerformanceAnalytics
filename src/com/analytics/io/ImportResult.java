package com.analytics.io;

import java.util.ArrayList;
import java.util.List;

/** Outcome of an import: how many lines were good, and one message for every line that was rejected. */
public class ImportResult {
    private int linesRead;
    private int added;
    private int updated;
    private int skipped;
    private final List<String> errors = new ArrayList<>();

    public void lineRead() {
        linesRead++;
    }

    public void addError(int lineNo, String message) {
        errors.add("Line " + lineNo + ": " + message);
    }

    public void setAdded(int added) {
        this.added = added;
    }

    public void setUpdated(int updated) {
        this.updated = updated;
    }

    public void setSkipped(int skipped) {
        this.skipped = skipped;
    }

    public int getLinesRead() {
        return linesRead;
    }

    public int getAdded() {
        return added;
    }

    public int getUpdated() {
        return updated;
    }

    public int getSkipped() {
        return skipped;
    }

    public List<String> getErrors() {
        return errors;
    }

    public String summary() {
        return added + " added, " + updated + " updated, " + skipped + " skipped, " + errors.size() + " rejected";
    }
}
