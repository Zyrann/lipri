package com.smartbuilder.command;

import com.smartbuilder.config.SbConfig;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.PlanMetrics;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.ScaffoldBudget;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.planner.validate.PlanValidator;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.client.MinecraftClient;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Runs the planner for {@code /sb plan} / {@code /sb materials} on a background thread, so the game keeps running while it thinks
 * (a big build can take a minute). The world is copied on the game thread first ({@code PlanExporter.build}); after that the planner
 * and the validator are pure Java and touch nothing of Minecraft. The finished result is handed back on the game thread.
 *
 * The last result is kept (in memory only) together with a fingerprint of the placement it was made for, so {@code /sb materials}
 * can show the scaffold blocks needed without planning again.
 */
public final class PlanJob {
    private PlanJob() {
    }

    /** A finished plan. {@code key} = fingerprint of the placement ({@link #key}). */
    public record Result(String key, PlanInputFile.Data data, Plan plan, PlanValidator.Result validation, PlanMetrics metrics,
                         int largestClimb, long millis, Path summaryFile, Path stepsFile,
                         java.util.List<com.smartbuilder.planner.Pos> deferred) {
        public int scaffoldNeeded(int reserve) {
            return carriedScaffoldNeeded(largestClimb, reserve);
        }
    }

    private static int carriedScaffoldNeeded(int largestClimb, int reserve) {
        return largestClimb == 0 ? 0 : largestClimb + Math.max(1, reserve);
    }

    private static volatile Result last;
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    /** The last finished plan if it was made for this placement fingerprint, else null. */
    public static Result lastFor(String key) {
        Result r = last;
        return r != null && r.key().equals(key) ? r : null;
    }

    /** The last finished plan, whatever it was made for (null if none yet). */
    public static Result last() {
        return last;
    }

    public static boolean running() {
        return RUNNING.get();
    }

    /** Fingerprint of a placement: which blocks where (a changed schematic, placement or world gives another key). */
    public static String key(TargetSet targets) {
        long h = 1469598103934665603L;
        for (TargetBlock b : targets.blocks()) {
            h = (h ^ b.pos().asLong()) * 1099511628211L;
            h = (h ^ b.state().hashCode()) * 1099511628211L;
        }
        return targets.size() + ":" + targets.boxText() + ":" + Long.toHexString(h);
    }

    /**
     * Starts planning. {@code onDone} / {@code onError} run on the game thread. Returns false (and starts nothing) if a plan is
     * already being made.
     */
    public static boolean start(String key, PlanInputFile.Data data, PlannerConfig config, Path outDir,
                                Consumer<Result> onDone, Consumer<String> onError) {
        return start(key, data, config, outDir, java.util.List.of(), onDone, onError);
    }

    /** Like {@link #start(String, PlanInputFile.Data, PlannerConfig, Path, Consumer, Consumer)}, with this build's temporary blocks still in the world. */
    public static boolean start(String key, PlanInputFile.Data data, PlannerConfig config, Path outDir, java.util.List<com.smartbuilder.planner.Pos> temps,
                                Consumer<Result> onDone, Consumer<String> onError) {
        return start(key, data, config, outDir, temps, java.util.function.Function.identity(), onDone, onError);
    }

    /** Pure preflight runs on the planner thread, before any placement is planned. */
    public static boolean start(String key, PlanInputFile.Data data, PlannerConfig config, Path outDir, java.util.List<com.smartbuilder.planner.Pos> temps,
                                java.util.function.Function<PlanInputFile.Data, PlanInputFile.Data> prepare,
                                Consumer<Result> onDone, Consumer<String> onError) {
        return start(key, data, config, outDir, temps, prepare, (input, plan) -> plan, onDone, onError);
    }

    public static boolean start(String key, PlanInputFile.Data data, PlannerConfig config, Path outDir, java.util.List<com.smartbuilder.planner.Pos> temps,
                                java.util.function.Function<PlanInputFile.Data, PlanInputFile.Data> prepare,
                                java.util.function.BiFunction<PlanInput, Plan, Plan> preferOrder,
                                Consumer<Result> onDone, Consumer<String> onError) {
        if (!RUNNING.compareAndSet(false, true)) return false;
        int reserve = SbConfig.get().scaffoldReserve.get();
        Thread t = new Thread(() -> {
            try {
                long t0 = System.nanoTime();
                PlanInputFile.Data prepared = prepare.apply(data);
                // Clear area IN_THE_WAY (Stage 6): the cells this build really needs cleared are decided here; every other mode is one plain plan.
                // A power source the independent check refuses is taken out of the plan and left to the end of the build (SafePlan)
                com.smartbuilder.planner.io.SafePlan.Result safe0 = com.smartbuilder.planner.io.SafePlan.plan(prepared, config, temps);
                com.smartbuilder.planner.InTheWay.Result planned = safe0.planned();
                java.util.List<com.smartbuilder.planner.Pos> deferred = safe0.deferred();
                PlanInputFile.Data planData = safe0.data();
                PlanInput in = planned.input();
                Plan plan = planned.plan();
                PlanValidator.Result validation = safe0.validation();
                if (validation.ok()) {
                    Plan preferred = preferOrder.apply(in, plan);
                    if (preferred != plan) {
                        var checked = PlanValidator.validate(in, preferred);
                        if (checked.ok()) {
                            plan = preferred;
                            validation = checked;
                        }
                    }
                }
                // what the executor and the final check must treat as "to be empty": the cells IN_THE_WAY decided on
                PlanInputFile.Data used = config.clearMode() == com.smartbuilder.planner.PlannerConfig.ClearMode.IN_THE_WAY
                    ? planData.withClearing(in.clear(), planData.clearable(), planData.keep()) : planData;
                long ms = (System.nanoTime() - t0) / 1_000_000L;
                String safe = data.name() == null || data.name().isBlank() ? "plan" : data.name().replaceAll("[^A-Za-z0-9._-]+", "_");
                Files.createDirectories(outDir);
                Path summary = outDir.resolve("plan-" + safe + ".txt");
                Path steps = outDir.resolve("plan-" + safe + "-steps.txt");
                String info = "planned in game with /sb plan\nblocks in the schematic: " + data.targetCount()
                    + ", existing blocks around it: " + data.worldCount() + ", player feet: " + data.player() + "\n" + planned.note()
                    + (deferred.isEmpty() ? "" : "\nLEFT TO THE END (the independent check refused to switch them on earlier): " + deferred)
                    + (safe0.overCareful().isEmpty() ? "" : "\nLEFT TO YOU, MORE CAREFUL THAN THE CHECK NEEDS: " + safe0.overCareful());
                int largestClimb = Math.max(0, ScaffoldBudget.of(plan, temps, 1, step -> 0).peak() - 1);
                int carried = carriedScaffoldNeeded(largestClimb, reserve);
                Files.writeString(summary, PlanText.summary(data.name(), info, plan, validation, used::stateName, carried), StandardCharsets.UTF_8);
                Files.writeString(steps, PlanText.steps(plan, used::stateName), StandardCharsets.UTF_8);
                {
                    // everything needed to plan this again on a computer without the game (gradlew planFile -Pfile=...), scaffold included
                    Path input = outDir.resolve("plan-" + safe + "-input.json");
                    Files.writeString(input, PlanInputFile.write(used.withTemps(temps)), StandardCharsets.UTF_8);
                }
                Result r = new Result(key, used.withTemps(temps), plan, validation, PlanMetrics.of(plan), largestClimb, ms, summary, steps, deferred);
                last = r;
                MinecraftClient.getInstance().execute(() -> onDone.accept(r));
            } catch (Throwable e) {
                String msg = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
                MinecraftClient.getInstance().execute(() -> onError.accept(msg));
            } finally {
                RUNNING.set(false);
            }
        }, "SmartBuilder planner");
        t.setDaemon(true); // never keeps the game from closing
        t.setPriority(Thread.MIN_PRIORITY); // the game's own threads come first
        t.start();
        return true;
    }
}
