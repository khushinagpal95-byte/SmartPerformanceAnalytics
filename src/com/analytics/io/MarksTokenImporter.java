package com.analytics.io;

import com.analytics.exception.DataStorageException;
import com.analytics.exception.InvalidMarksException;
import com.analytics.exception.StudentNotFoundException;
import com.analytics.service.StudentManager;
import com.analytics.util.Validator;

import java.io.IOException;
import java.io.Reader;
import java.io.StreamTokenizer;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Imports marks from a simple text file using StreamTokenizer (it splits text into words, numbers and quoted strings).
 *
 *   # roll   subject            assessment assignment attendance
 *   S101     Java               60         18         92
 *   S101     "Data Structures"  55         17         70
 *
 * '#' starts a comment, a subject with spaces must be written in "double quotes".
 * (A roll number made only of digits is read as a number, so write roll numbers with a letter or in quotes
 * if they start with 0.)
 */
public class MarksTokenImporter {

    public ImportResult importText(String text, StudentManager manager) throws IOException {
        try (Reader reader = new StringReader(text)) {
            return importFrom(reader, manager);
        }
    }

    public ImportResult importFrom(Reader reader, StudentManager manager) throws IOException {
        ImportResult result = new ImportResult();
        StreamTokenizer tokenizer = new StreamTokenizer(reader);
        tokenizer.eolIsSignificant(true);   // we need to know where a line ends
        tokenizer.commentChar('#');
        tokenizer.quoteChar('"');
        tokenizer.parseNumbers();

        List<Object> tokens = new ArrayList<>();
        int added = 0;
        int lineNo = 1;
        int type;
        do {
            type = tokenizer.nextToken();
            if (type == StreamTokenizer.TT_WORD || type == '"') {
                tokens.add(tokenizer.sval);
            } else if (type == StreamTokenizer.TT_NUMBER) {
                tokens.add(tokenizer.nval);
            } else if (type == StreamTokenizer.TT_EOL || type == StreamTokenizer.TT_EOF) {
                if (!tokens.isEmpty()) {
                    result.lineRead();
                    try {
                        saveLine(tokens, manager);
                        added++;
                    } catch (IllegalArgumentException | InvalidMarksException | StudentNotFoundException e) {
                        result.addError(lineNo, e.getMessage());
                    } catch (DataStorageException e) {
                        result.addError(lineNo, "could not save: " + e.getMessage());
                    }
                    tokens.clear();
                }
                lineNo++;
            } else {
                result.addError(lineNo, "unexpected character '" + (char) type + "'");
            }
        } while (type != StreamTokenizer.TT_EOF);

        result.setAdded(added);
        return result;
    }

    private void saveLine(List<Object> t, StudentManager manager)
            throws InvalidMarksException, StudentNotFoundException, DataStorageException {
        if (t.size() != 5) {
            throw new IllegalArgumentException("expected: roll subject assessment assignment attendance (found "
                    + t.size() + " values)");
        }
        String roll = t.get(0) instanceof Double ? String.valueOf(((Double) t.get(0)).longValue()) : (String) t.get(0);
        String subject = t.get(1) instanceof Double ? String.valueOf(((Double) t.get(1)).longValue()) : (String) t.get(1);
        if (!Validator.isValidSubject(subject)) {
            throw new IllegalArgumentException("invalid subject name \"" + subject + "\"");
        }
        for (int i = 2; i < 5; i++) {
            if (!(t.get(i) instanceof Double)) {
                throw new IllegalArgumentException("value " + (i + 1) + " must be a number");
            }
        }
        manager.enterMarks(roll.toUpperCase(), Validator.normalizeSubject(subject),
                (Double) t.get(2), (Double) t.get(3), (Double) t.get(4));
    }
}
