package com.smartbuilder.runtime;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeClassesTest {
    private static boolean initialized;
    static class Probe { static { initialized = true; } }

    @Test void preparingAClassDoesNotRunItsInitializer() {
        assertFalse(initialized);
        assertEquals(1, RuntimeClasses.load(List.of(Probe.class.getName()), getClass().getClassLoader()));
        assertFalse(initialized, "loading bytecode must not initialize configuration or Minecraft state");
    }

    @Test void theGeneratedIndexContainsRuntimeCodeAndExcludesDevAndMixins() throws Exception {
        try (var stream = getClass().getResourceAsStream("/smartbuilder-runtime-classes.txt")) {
            assertNotNull(stream);
            String index = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(index.contains("com.smartbuilder.walk.StepClearance\n"));
            assertFalse(index.contains(".dev."));
            assertFalse(index.contains(".mixin."));
        }
    }
}
