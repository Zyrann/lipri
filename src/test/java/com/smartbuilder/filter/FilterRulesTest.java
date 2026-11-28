package com.smartbuilder.filter;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules as pure data (no game): ids, the file format, merging, the module-setting text. */
class FilterRulesTest {

    @Test
    void idsAreNormalisedWithTheirNamespace() {
        FilterRules r = new FilterRules();
        assertTrue(r.addIgnoredBlock("Bamboo"));
        assertFalse(r.addIgnoredBlock("minecraft:bamboo"), "the same block");
        assertTrue(r.ignoresBlock("BAMBOO"));
        assertEquals("minecraft:stone", FilterRules.normalize(" stone "));
        assertEquals("other:thing", FilterRules.normalize("Other:Thing"));
    }

    @Test
    void theFileFormatRoundTrips() {
        FilterRules r = new FilterRules();
        r.addIgnoredBlock("minecraft:bamboo");
        r.addIgnoredBlock("minecraft:light");
        r.addIgnoredCell(3, -1, 5);
        r.putReplacement("cobblestone", "stone");
        r.putReplacement("oak_planks", "spruce_planks");
        String json = r.toJson("NEW AUTO BREWER");
        FilterRules back = FilterRules.fromJson(json);
        assertEquals(r.ignoredBlocks(), back.ignoredBlocks());
        assertEquals(r.ignoredCells(), back.ignoredCells());
        assertEquals(r.replacements(), back.replacements());
        assertTrue(json.contains("\"schematic\": \"NEW AUTO BREWER\""), json);
        assertTrue(back.ignoresCell(3, -1, 5));
    }

    @Test
    void aFileThatIsNotOursIsRefusedWithAPlainMessage() {
        assertThrows(IllegalArgumentException.class, () -> FilterRules.fromJson("{\"format\": \"something else\"}"));
        assertThrows(IllegalArgumentException.class, () -> FilterRules.fromJson("not json at all"));
    }

    @Test
    void mergingKeepsEveryRuleAndTheSchematicWinsWhereTheyDisagree() {
        FilterRules global = new FilterRules(), mine = new FilterRules();
        global.addIgnoredBlock("bamboo");
        global.putReplacement("cobblestone", "stone");
        mine.addIgnoredBlock("light");
        mine.putReplacement("cobblestone", "andesite");
        FilterRules all = mine.mergedWith(global);
        assertTrue(all.ignoresBlock("bamboo") && all.ignoresBlock("light"));
        assertEquals("minecraft:andesite", all.replacementFor("cobblestone"));
        // the inputs are not changed
        assertEquals("minecraft:stone", global.replacementFor("cobblestone"));
    }

    @Test
    void anEmptySetHasNothingAndClearingWorks() {
        FilterRules r = new FilterRules();
        assertTrue(r.isEmpty());
        r.addIgnoredBlock("bamboo");
        r.putReplacement("a", "b");
        r.addIgnoredCell(1, 2, 3);
        assertFalse(r.isEmpty());
        r.clearIgnores();
        assertTrue(r.ignoredBlocks().isEmpty() && r.ignoredCells().isEmpty());
        assertFalse(r.isEmpty());
        r.clearReplacements();
        assertTrue(r.isEmpty());
    }

    @Test
    void theModuleSettingTextIsFromArrowTo() {
        assertArrayEquals(new String[]{"minecraft:cobblestone", "minecraft:stone"}, FilterRules.parseRuleText("cobblestone -> stone"));
        assertArrayEquals(new String[]{"minecraft:a", "b:c"}, FilterRules.parseRuleText(" a->B:C "));
        assertNull(FilterRules.parseRuleText("just one word"));
        assertNull(FilterRules.parseRuleText("a -> "));
        assertEquals("minecraft:cobblestone -> minecraft:stone", FilterRules.ruleText("cobblestone", "stone"));
    }

    @Test
    void fileNamesAreSafeOnWindows() {
        assertEquals("NEW AUTO BREWER", FilterStore.fileSafe("NEW AUTO BREWER"));
        assertEquals("a_b_c", FilterStore.fileSafe("a/b:c"));
        assertEquals("schematic", FilterStore.fileSafe("  "));
    }

    @Test
    void savingAndLoadingUsesOneFilePerSchematicAndAnEmptySetDeletesIt(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        FilterRules r = new FilterRules();
        r.addIgnoredBlock("bamboo");
        FilterStore.save(dir, "my farm", r);
        assertTrue(java.nio.file.Files.exists(dir.resolve("my farm.json")));
        assertEquals(r.ignoredBlocks(), FilterStore.load(dir, "my farm").ignoredBlocks());
        assertTrue(FilterStore.load(dir, "another one").isEmpty(), "no file: no rules");
        FilterStore.save(dir, "my farm", new FilterRules());
        assertFalse(java.nio.file.Files.exists(dir.resolve("my farm.json")));
    }
    @Test
    void categoryAndBoxRoundTripCopiesAreIndependent() {
        FilterRules r=new FilterRules(); r.toggleCategory("Glass"); r.selection(new int[]{-2,-1,0,4,8,12});
        FilterRules loaded=FilterRules.fromJson(r.toJson("farm"));
        assertTrue(loaded.ignoresBlock("minecraft:red_stained_glass_pane"));
        assertTrue(loaded.outside(-3,0,0)); assertFalse(loaded.outside(4,8,12));
        int[] box=loaded.selection(); box[0]=99; assertEquals(-2,loaded.selection()[0]);
        FilterRules copy=loaded.copy(); copy.clearIgnores(); assertTrue(loaded.ignoresBlock("glass")); assertFalse(copy.ignoresBlock("glass"));
    }
    @Test
    void familiesDoNotReplaceNamesThatOnlyContainThePrefix() {
        assertEquals("minecraft:spruce_stairs",TweakFamilies.family("minecraft:oak_stairs","oak","spruce"));
        assertEquals("minecraft:dark_oak_planks",TweakFamilies.family("minecraft:dark_oak_planks","oak","spruce"));
        assertFalse(TweakFamilies.matches("Lights","minecraft:redstone_torch"));
        assertTrue(TweakFamilies.matches("Illegal in survival","minecraft:barrier"));
    }
}
