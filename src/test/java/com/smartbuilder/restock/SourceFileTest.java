package com.smartbuilder.restock;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceFileTest {
    @Test
    void aSourceFileSurvivesAWriteAndARead() {
        List<Source> in = List.of(
            new Source("minecraft:overworld", 100, -60, 20, "chest"),
            new Source("minecraft:the_nether", -3, 70, 8, "barrel", Map.of("minecraft:netherrack", 128, "minecraft:stone_bricks", 7), "2026-10-02T13:00:00"));
        String text = Source.toJson("my world \"1\"", in);
        List<Source> out = Source.fromJson(text);
        assertEquals(in, out);
        assertFalse(out.get(0).looked());
        assertTrue(out.get(1).looked());
        assertTrue(out.get(1).at("minecraft:the_nether", -3, 70, 8));
        assertFalse(out.get(1).at("minecraft:overworld", -3, 70, 8), "the same x, y, z in another dimension is another place");
    }

    @Test
    void anEmptyListIsAValidFile() {
        assertEquals(List.of(), Source.fromJson(Source.toJson("w", List.of())));
    }

    @Test
    void aFileThatIsNotOursIsAPlainError() {
        assertThrows(IllegalArgumentException.class, () -> Source.fromJson("{\"hello\": 1}"));
        assertThrows(IllegalArgumentException.class, () -> Source.fromJson("not json at all"));
    }

    @Test
    void withContentsKeepsThePlaceAndRecordsTheLook() {
        Source s = new Source("minecraft:overworld", 1, 2, 3, "shulker_box").withContents(Map.of("minecraft:dirt", 64), "t");
        assertEquals(1, s.x());
        assertEquals("t", s.seenAt());
        assertEquals(64, s.seen().get("minecraft:dirt"));
    }
}
