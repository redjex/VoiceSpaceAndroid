package com.voicespace.app;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class RecordingStoreMigrationTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void migratesLegacyFoldersWithoutOverwritingExisting() throws Exception {
        File root = temp.newFolder("recordings");
        File target = new File(root, "local");
        assertTrue(target.mkdirs());
        File legacy = new File(root, "deadbeef");
        assertTrue(legacy.mkdirs());
        Files.write(new File(legacy, "a.json").toPath(), "old-a".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(legacy, "a.wav").toPath(), "wav-a".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(legacy, "shared.json").toPath(), "old-shared".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(target, "shared.json").toPath(), "new-shared".getBytes(StandardCharsets.UTF_8));

        RecordingStore.migrateLegacy(root, target);

        assertEquals("old-a", new String(Files.readAllBytes(new File(target, "a.json").toPath()), StandardCharsets.UTF_8));
        assertEquals("wav-a", new String(Files.readAllBytes(new File(target, "a.wav").toPath()), StandardCharsets.UTF_8));
        assertEquals("new-shared", new String(Files.readAllBytes(new File(target, "shared.json").toPath()), StandardCharsets.UTF_8));
        assertTrue(new File(legacy, "shared.json").isFile());
    }

    @Test public void removesEmptyLegacyFolderAfterMigration() throws Exception {
        File root = temp.newFolder("recordings-empty");
        File target = new File(root, "local");
        assertTrue(target.mkdirs());
        File legacy = new File(root, "cafebabe");
        assertTrue(legacy.mkdirs());
        Files.write(new File(legacy, "b.json").toPath(), "data".getBytes(StandardCharsets.UTF_8));

        RecordingStore.migrateLegacy(root, target);

        assertTrue(new File(target, "b.json").isFile());
        assertFalse(legacy.exists());
    }
}
