package com.smartbuilder.log;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildLogTest {
    @TempDir
    Path tmp;

    private BuildLog newLog(List<String> mirror) {
        return new BuildLog(new SmartBuilderFiles(tmp.resolve("smartbuilder")), mirror::add);
    }

    @Test
    void sessionCreatesTimestampedFileInLogsFolderWithHeader() throws IOException {
        BuildLog log = newLog(new ArrayList<>());
        Path file = log.beginSession("unit test", List.of("Minecraft 1.21.1", "Litematica: present"));
        assertNotNull(file);
        assertEquals(tmp.resolve("smartbuilder").resolve("logs"), file.getParent());
        assertTrue(file.getFileName().toString().matches("build-\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}(-\\d+)?\\.log"), file.getFileName().toString());

        String text = Files.readString(file);
        assertTrue(text.contains("SmartBuilder build log"));
        assertTrue(text.contains("Reason: unit test"));
        assertTrue(text.contains("Minecraft 1.21.1"));
        assertTrue(text.contains("Litematica: present"));
    }

    @Test
    void linesHaveLevelsAndAreFlushedImmediately() throws IOException {
        BuildLog log = newLog(new ArrayList<>());
        Path file = log.beginSession("t", List.of());
        log.info("placed stone at 1,2,3");
        log.warn("no face for observer at 4,5,6");
        log.error("anti-cheat rejected placement");
        // no close(): the content must already be on disk
        String text = Files.readString(file);
        assertTrue(text.contains("[INFO ] placed stone at 1,2,3"), text);
        assertTrue(text.contains("[WARN ] no face for observer at 4,5,6"), text);
        assertTrue(text.contains("[ERROR] anti-cheat rejected placement"), text);
    }

    @Test
    void newSessionMakesANewFile() throws IOException {
        BuildLog log = newLog(new ArrayList<>());
        Path first = log.beginSession("one", List.of());
        Path second = log.beginSession("two", List.of());
        assertNotEquals(first, second);
        try (Stream<Path> files = Files.list(first.getParent())) {
            assertEquals(2, files.count());
        }
    }

    @Test
    void writingWithoutASessionStartsOne() {
        BuildLog log = newLog(new ArrayList<>());
        log.info("hello");
        assertNotNull(log.currentFile());
        assertTrue(Files.exists(log.currentFile()));
    }

    @Test
    void mirrorGetsInfoWarnErrorButNotDebug() {
        List<String> mirror = new ArrayList<>();
        BuildLog log = newLog(mirror);
        log.beginSession("t", List.of());
        log.debug("noisy detail");
        log.info("useful");
        log.warn("careful");
        assertTrue(mirror.stream().anyMatch(s -> s.contains("useful")));
        assertTrue(mirror.stream().anyMatch(s -> s.contains("careful")));
        assertTrue(mirror.stream().noneMatch(s -> s.contains("noisy detail")));
    }

    @Test
    void errorWithExceptionIncludesTheStackTrace() throws IOException {
        BuildLog log = newLog(new ArrayList<>());
        Path file = log.beginSession("t", List.of());
        log.error("boom", new IllegalStateException("bad state"));
        String text = Files.readString(file);
        assertTrue(text.contains("IllegalStateException: bad state"), text);
        assertTrue(text.contains("BuildLogTest"), text);
    }

    @Test
    void sectionWritesTitleAndIndentedLines() throws IOException {
        BuildLog log = newLog(new ArrayList<>());
        Path file = log.beginSession("t", List.of());
        log.section("Plan summary", List.of("Target blocks: 153", "Bounding box: a to b"));
        String text = Files.readString(file);
        assertTrue(text.contains("== Plan summary =="));
        assertTrue(text.contains("   Target blocks: 153"));
    }

    @Test
    void uniqueFileNeverOverwrites() throws IOException {
        Path dir = Files.createDirectories(tmp.resolve("x"));
        Path a = SmartBuilderFiles.uniqueFile(dir, "targets", ".txt");
        Files.writeString(a, "first");
        Path b = SmartBuilderFiles.uniqueFile(dir, "targets", ".txt");
        assertNotEquals(a, b);
    }
}
