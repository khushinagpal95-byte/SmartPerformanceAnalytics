package com.analytics.io;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * File handling basics in one place. Every method uses try-with-resources, so the file is closed
 * automatically, even when an exception happens.
 *
 *   BYTE streams      (InputStream / OutputStream)  : FileInputStream, FileOutputStream  -> raw bytes, any file
 *   CHARACTER streams (Reader / Writer)             : FileReader, FileWriter             -> text
 *   BufferedReader / BufferedWriter                 : add a buffer, give readLine() / newLine()
 */
public final class TextFiles {
    private TextFiles() {
    }

    private static void makeParentFolder(Path file) throws IOException {
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
    }

    /** Writes text with a FileOutputStream (byte stream): the text is first converted to UTF-8 bytes. */
    public static void writeBytes(Path file, String text) throws IOException {
        makeParentFolder(file);
        try (OutputStream out = new FileOutputStream(file.toFile())) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Reads a whole file with a FileInputStream (byte stream). */
    public static String readBytes(Path file) throws IOException {
        try (InputStream in = new FileInputStream(file.toFile())) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Writes lines with FileWriter wrapped in a BufferedWriter (character stream). */
    public static void writeLines(Path file, List<String> lines) throws IOException {
        makeParentFolder(file);
        try (BufferedWriter out = new BufferedWriter(new FileWriter(file.toFile(), StandardCharsets.UTF_8))) {
            for (String line : lines) {
                out.write(line);
                out.newLine();
            }
        }
    }

    /** Reads all lines with FileReader wrapped in a BufferedReader (character stream). */
    public static List<String> readLines(Path file) throws IOException {
        List<String> lines = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new FileReader(file.toFile(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                lines.add(line);
            }
        }
        return lines;
    }

    /** Copies any file byte by byte (4 KB at a time) with FileInputStream and FileOutputStream. */
    public static long copyFile(Path source, Path target) throws IOException {
        makeParentFolder(target);
        long total = 0;
        byte[] buffer = new byte[4096];
        try (InputStream in = new FileInputStream(source.toFile());
             OutputStream out = new FileOutputStream(target.toFile())) {
            int read;
            while ((read = in.read(buffer)) != -1) {   // -1 means end of file
                out.write(buffer, 0, read);
                total += read;
            }
        }
        return total;
    }
}
