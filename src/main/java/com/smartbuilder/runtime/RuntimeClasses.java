package com.smartbuilder.runtime;

import com.smartbuilder.SmartBuilder;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Loads builder bytecode off the render thread, without running static initializers. */
public final class RuntimeClasses {
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private static volatile boolean ready = true;

    private RuntimeClasses() {}

    public static boolean ready() { return ready; }

    public static void start() {
        if (!STARTED.compareAndSet(false, true)) return;
        ready = false;
        Thread.ofPlatform().name("SmartBuilder-class-loader").daemon(true).start(() -> {
            long began = System.nanoTime();
            try (var stream = RuntimeClasses.class.getResourceAsStream("/smartbuilder-runtime-classes.txt")) {
                if (stream == null) {
                    SmartBuilder.LOG.warn("Builder class index missing; ordinary class loading will be used");
                    return;
                }
                var names = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).lines().toList();
                int loaded = load(names, RuntimeClasses.class.getClassLoader());
                SmartBuilder.LOG.info("Prepared {} builder classes in {} ms without initializing them", loaded,
                    (System.nanoTime() - began) / 1_000_000);
            } catch (IOException | java.io.UncheckedIOException e) {
                SmartBuilder.LOG.warn("Could not prepare builder classes", e);
            } finally {
                ready = true;
            }
        });
    }

    static int load(Iterable<String> names, ClassLoader loader) {
        int loaded = 0;
        for (String name : names) {
            if (!name.startsWith("com.smartbuilder.") || name.contains(".dev.") || name.contains(".mixin.")) continue;
            try {
                // false is essential: configuration and Minecraft-dependent
                // static state must still initialize on their normal thread.
                Class.forName(name, false, loader);
                loaded++;
            } catch (ClassNotFoundException | LinkageError e) {
                SmartBuilder.LOG.warn("Could not prepare builder class {}", name, e);
            }
        }
        return loaded;
    }
}
