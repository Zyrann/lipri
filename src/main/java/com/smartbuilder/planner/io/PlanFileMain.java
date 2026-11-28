package com.smartbuilder.planner.io;

import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.validate.PlanValidator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Command line: plans a file written by {@code /sb export}, checks the plan with the independent validator, prints the summary
 * and writes {@code plan-<name>.txt} (summary + MANUAL list) and {@code plan-<name>-steps.txt} (every step).
 *
 * Usage: PlanFileMain &lt;input.json&gt; [outputFolder] [maxMillis]
 * Started by the Gradle task {@code planFile -Pfile=&lt;path&gt;}.
 */
public final class PlanFileMain {
    private PlanFileMain() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.err.println("usage: PlanFileMain <input.json> [outputFolder] [maxMillis]");
            System.exit(1);
        }
        Path input = Path.of(args[0]);
        Path outDir = Path.of(args.length > 1 ? args[1] : "build/plans");
        long maxMillis = args.length > 2 ? Long.parseLong(args[2]) : 120_000L;
        if (!Files.isRegularFile(input)) {
            System.err.println("The file does not exist: " + input.toAbsolutePath());
            System.err.println("Create it in game with:  /sb export   (see the STAGE REPORT), then pass its path with -Pfile=...");
            System.exit(1);
        }
        PlanInputFile.Data data;
        try {
            data = PlanInputFile.read(Files.readString(input, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            System.err.println("Could not read " + input + ": " + e.getMessage());
            System.exit(1);
            return;
        }
        PlannerConfig config = PlannerConfig.defaults().withMaxMillis(maxMillis);
        PlanInput in = data.toPlanInput(config);
        String info = "input: " + input.toAbsolutePath() + "\nblocks in the schematic: " + data.targetCount()
            + ", existing blocks around it: " + data.worldCount() + ", player feet: " + data.player();
        System.out.println("Planning " + data.targetCount() + " blocks (budget " + maxMillis / 1000 + " s) ...");
        com.smartbuilder.planner.InTheWay.Result planned = com.smartbuilder.planner.InTheWay.plan(in);
        Plan plan = planned.plan();
        System.out.println("Checking the plan with the independent validator ...");
        PlanValidator.Result validation = planned.validation();

        String summary = PlanText.summary(data.name(), info, plan, validation, data::stateName);
        System.out.println();
        System.out.println(summary);

        Files.createDirectories(outDir);
        String safe = data.name() == null ? "plan" : data.name().replaceAll("[^A-Za-z0-9._-]+", "_");
        Path summaryFile = outDir.resolve("plan-" + safe + ".txt");
        Path stepsFile = outDir.resolve("plan-" + safe + "-steps.txt");
        Files.writeString(summaryFile, summary, StandardCharsets.UTF_8);
        Files.writeString(stepsFile, PlanText.steps(plan, data::stateName), StandardCharsets.UTF_8);
        System.out.println("Written: " + summaryFile.toAbsolutePath());
        System.out.println("Written: " + stepsFile.toAbsolutePath());
        if (!validation.ok()) System.exit(2);
    }
}
