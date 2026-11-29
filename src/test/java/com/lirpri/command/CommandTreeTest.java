package com.lirpri.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.tree.CommandNode;
import com.lirpri.McBootstrap;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code /lipri}: the same subcommands as the Meteor {@code .sb} command had, registered as a client command (MIGRATION.md section 2.2). */
class CommandTreeTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static CommandDispatcher<FabricClientCommandSource> tree() {
        CommandDispatcher<FabricClientCommandSource> d = new CommandDispatcher<>();
        LirpriCommand.register(d);
        return d;
    }

    private static Set<String> children(CommandNode<FabricClientCommandSource> node) {
        Set<String> out = new TreeSet<>();
        for (CommandNode<FabricClientCommandSource> c : node.getChildren()) out.add(c.getName());
        return out;
    }

    @Test
    void theOnlyRootCommandIsLipri() {
        CommandDispatcher<FabricClientCommandSource> d = tree();
        assertEquals(Set.of("lipri"), children(d.getRoot()));
        assertNotNull(d.getRoot().getChild("lipri").getCommand(), "/lipri alone prints the help");
    }

    @Test
    void everySubcommandOfTheOldCommandIsThere() {
        CommandNode<FabricClientCommandSource> sb = tree().getRoot().getChild("lipri");
        assertEquals(new TreeSet<>(Set.of("plan", "materials", "export", "status", "left", "start", "pause", "resume", "stop", "gui", "step", "ignore", "replace", "source", "seal")),
            children(sb));
        assertEquals(Set.of("confirm"), children(sb.getChild("seal")), "/lipri seal confirm");
        assertEquals(Set.of("confirm-tnt"), children(sb.getChild("start")), "/lipri start confirm-tnt");
        assertEquals(new TreeSet<>(Set.of("add", "remove", "here", "list", "clear")), children(sb.getChild("ignore")));
        assertEquals(new TreeSet<>(Set.of("remove", "list", "clear", "from")), children(sb.getChild("replace")), "/lipri replace <from> <to> [confirm] [global]; remove | list | clear");
        assertEquals(new TreeSet<>(Set.of("add", "remove", "list", "clear")), children(sb.getChild("source")));
    }

    @Test
    void theArgumentsParseTheWayTheyDidBefore() {
        CommandDispatcher<FabricClientCommandSource> d = tree();
        for (String line : List.of("lipri", "lipri status", "lipri start", "lipri start confirm-tnt", "lipri ignore add dirt", "lipri ignore add minecraft:dirt global", "lipri ignore here", "lipri ignore clear global",
            "lipri replace cobblestone stone", "lipri replace cobblestone stone confirm", "lipri replace cobblestone stone confirm global", "lipri replace remove cobblestone", "lipri replace clear global",
            "lipri source add", "lipri source remove", "lipri source list", "lipri source clear", "lipri seal confirm")) {
            ParseResults<FabricClientCommandSource> parsed = d.parse(line, null);
            assertFalse(parsed.getReader().canRead(), "'" + line + "' is parsed to the end");
            assertTrue(parsed.getExceptions().isEmpty(), "'" + line + "' has no syntax problem: " + parsed.getExceptions());
            assertNotNull(parsed.getContext().build(line).getCommand(), "'" + line + "' runs a handler");
        }
        assertFalse(d.parse("lipri nonsense", null).getReader().getRemaining().isEmpty(), "an unknown word is not accepted");
    }

    @Test
    void tabCompletionOffersTheSubcommandsAndBlockIds() throws Exception {
        CommandDispatcher<FabricClientCommandSource> d = tree();
        List<String> words = d.getCompletionSuggestions(d.parse("lipri ", null)).get().getList().stream().map(Suggestion::getText).toList();
        assertTrue(words.containsAll(List.of("plan", "start", "ignore", "replace", "source", "gui", "step")), "subcommands: " + words);
        List<String> st = d.getCompletionSuggestions(d.parse("lipri start ", null)).get().getList().stream().map(Suggestion::getText).toList();
        assertEquals(List.of("confirm-tnt"), st);
        List<String> blocks = d.getCompletionSuggestions(d.parse("lipri ignore add cobblestone_s", null)).get().getList().stream().map(Suggestion::getText).toList();
        assertTrue(blocks.contains("minecraft:cobblestone_stairs") || blocks.contains("cobblestone_stairs"), "block ids complete: " + blocks);
    }

    @Test
    void theTreeHasNoAmbiguityBetweenAWordAndABlockId() {
        CommandDispatcher<FabricClientCommandSource> d = tree();
        java.util.List<String> ambiguities = new java.util.ArrayList<>();
        d.findAmbiguities((parent, child, sibling, inputs) -> ambiguities.add(child.getName() + " / " + sibling.getName() + " on " + inputs));
        assertTrue(ambiguities.isEmpty(), "Fabric would log these every time a world is joined: " + ambiguities);
        // the words still are words, a block id still is an id
        assertEquals(1, d.parse("lipri replace remove cobblestone", null).getContext().getNodes().stream().filter(n -> n.getNode().getName().equals("remove")).count());
        assertTrue(d.parse("lipri replace remove cobblestone", null).getExceptions().isEmpty());
        assertTrue(d.parse("lipri replace minecraft:cobblestone minecraft:stone", null).getExceptions().isEmpty());
        assertFalse(d.parse("lipri replace minecraft:cobblestone minecraft:stone", null).getReader().canRead());
    }
}
