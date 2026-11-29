package com.lirpri.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageFormatTest {
    @Test
    void originalDataFormatsRemainReadable() {
        assertTrue(StorageFormat.accepts("lirpri-filters", "smartbuilder-filters"));
        assertTrue(StorageFormat.accepts("lirpri-plan-input", "smartbuilder-plan-input"));
        assertFalse(StorageFormat.accepts("lirpri-filters", "smartbuilder-plan-input"));
    }

    @Test
    void acceptsTheRequestedPreviousIdWithoutAcceptingAnotherFormat() {
        String key = "lirpri.previousId";
        String original = System.setProperty(key, "oldermod");
        try {
            assertTrue(StorageFormat.accepts("lirpri-filters", "lirpri-filters"));
            assertTrue(StorageFormat.accepts("lirpri-filters", "oldermod-filters"));
            assertFalse(StorageFormat.accepts("lirpri-filters", "othermod-filters"));
            assertFalse(StorageFormat.accepts("lirpri-filters", "oldermod-plan-input"));
        } finally {
            if (original == null) System.clearProperty(key);
            else System.setProperty(key, original);
        }
    }
}
