package com.smartbuilder.log;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;

/**
 * The human-readable build log: {@code smartbuilder/logs/build-<timestamp>.log}.
 *
 * WHY it exists: the owner pastes this file to a planner when something goes wrong, so every later stage
 * (plan summary, each placement attempt, each stuck/recovery event with its classified reason) writes here
 * through this one class. One line per event, plain text, timestamps, no game types.
 *
 * Every line is flushed immediately: if the game crashes mid-build, the log still shows the last thing done.
 * A "session" is one log file. {@link #beginSession} starts a new file (each {@code /sb plan}, and later each
 * {@code /sb start}); writing before any session exists starts one automatically.
 */
public final class BuildLog {
    /** Log levels, in the order they are shown in the file. */
    public enum Level { DEBUG, INFO, WARN, ERROR }

    private static final DateTimeFormatter LINE_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private final SmartBuilderFiles files;
    private final Consumer<String> gameLogMirror;
    private BufferedWriter out;
    private Path file;

    /**
     * @param gameLogMirror receives every INFO/WARN/ERROR line so it also appears in the normal game log
     *                      ({@code logs/latest.log}); pass {@code null} to disable (unit tests).
     */
    public BuildLog(SmartBuilderFiles files, Consumer<String> gameLogMirror) {
        this.files = files;
        this.gameLogMirror = gameLogMirror;
    }

    /** Closes the current file (if any) and starts a new {@code build-<timestamp>.log}. Returns its path. */
    public synchronized Path beginSession(String reason, List<String> headerLines) {
        closeQuietly();
        try {
            file = SmartBuilderFiles.uniqueFile(files.logsDir(), "build", ".log");
            out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException e) {
            file = null;
            out = null;
            mirror("[SmartBuilder] Could not create the build log file: " + e);
            return null;
        }
        rawLine("SmartBuilder build log");
        rawLine("Started: " + LINE_STAMP.format(LocalDateTime.now()) + "   Reason: " + reason);
        for (String line : headerLines) rawLine(line);
        rawLine("------------------------------------------------------------");
        return file;
    }

    /** Path of the current log file, or null if none has been started (or it could not be created). */
    public synchronized Path currentFile() {
        return file;
    }

    public void debug(String message) { write(Level.DEBUG, message); }
    public void info(String message)  { write(Level.INFO, message); }
    public void warn(String message)  { write(Level.WARN, message); }
    public void error(String message) { write(Level.ERROR, message); }

    public void error(String message, Throwable t) {
        StringWriter trace = new StringWriter();
        t.printStackTrace(new PrintWriter(trace));
        write(Level.ERROR, message + "\n" + trace);
    }

    /** A titled block of lines, used for plan summaries and material tables. */
    public synchronized void section(String title, List<String> lines) {
        write(Level.INFO, "== " + title + " ==");
        for (String line : lines) write(Level.INFO, "   " + line);
    }

    public synchronized void close() {
        closeQuietly();
    }

    private synchronized void write(Level level, String message) {
        if (out == null) beginSession("automatic (first message)", List.of());
        String line = LINE_STAMP.format(LocalDateTime.now()) + " [" + pad(level) + "] " + message;
        rawLine(line);
        if (level != Level.DEBUG) mirror("[SmartBuilder] " + message);
    }

    private static String pad(Level level) {
        return (level.name() + "    ").substring(0, 5);
    }

    private void rawLine(String line) {
        if (out == null) return;
        try {
            out.write(line);
            out.newLine();
            out.flush();
        } catch (IOException e) {
            mirror("[SmartBuilder] Build log write failed: " + e);
            closeQuietly();
        }
    }

    private void mirror(String line) {
        if (gameLogMirror != null) gameLogMirror.accept(line);
    }

    private void closeQuietly() {
        if (out == null) return;
        try {
            out.close();
        } catch (IOException ignored) {
            // nothing useful to do; the file is already flushed line by line
        }
        out = null;
    }
}
