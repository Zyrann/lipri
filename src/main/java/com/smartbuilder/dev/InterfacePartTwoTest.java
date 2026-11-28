package com.smartbuilder.dev;

import com.smartbuilder.filter.*;
import com.smartbuilder.schematic.*;
import com.smartbuilder.planner.io.PlanInputFile;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import net.minecraft.block.BlockState;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import java.nio.file.*;
import java.util.*;

/** Dev-only round trips through Litematica itself, including the three permanent acceptance fixtures. */
public final class InterfacePartTwoTest {
    private InterfacePartTwoTest() { }
    private static List<com.smartbuilder.ui.core.ProblemRow> brewerProblems=List.of();
    public static List<com.smartbuilder.ui.core.ProblemRow> brewerProblems() { return brewerProblems; }
    public static TargetSet fixture(String property) throws Exception {
        Path file=Path.of(System.getProperty(property)); List<TargetBlock> blocks=new ArrayList<>();
        if(property.equals("smartbuilder.farmfile")) {
            var data=PlanInputFile.read(Files.readString(file)); int[] t=data.targets();
            for(int i=0;i<t.length;i+=5) blocks.add(new TargetBlock(new BlockPos(t[i],t[i+1],t[i+2]),BlockArgumentParser.block(Registries.BLOCK.getReadOnlyWrapper(),data.states().get(t[i+3]),false).blockState()));
        } else {
            var schematic=LitematicaSchematic.createFromFile(file.getParent().toFile(),file.getFileName().toString());
            if(schematic==null) throw new IllegalStateException("Cannot load "+file);
            for(var region:schematic.getAreaSizes().entrySet()) {
                BlockPos size=region.getValue(),pos=schematic.getSubRegionPosition(region.getKey());
                BlockPos end=pos.add(size.getX()>0?size.getX()-1:size.getX()+1,size.getY()>0?size.getY()-1:size.getY()+1,size.getZ()>0?size.getZ()-1:size.getZ()+1);
                BlockPos lo=new BlockPos(Math.min(pos.getX(),end.getX()),Math.min(pos.getY(),end.getY()),Math.min(pos.getZ(),end.getZ()));
                var c=schematic.getSubRegionContainer(region.getKey());
                for(int y=0;y<Math.abs(size.getY());y++) for(int z=0;z<Math.abs(size.getZ());z++) for(int x=0;x<Math.abs(size.getX());x++) if(!c.get(x,y,z).isAir()) blocks.add(new TargetBlock(lo.add(x,y,z),c.get(x,y,z)));
            }
        }
        BlockPos lo=new BlockPos(blocks.stream().mapToInt(t->t.pos().getX()).min().orElseThrow(),blocks.stream().mapToInt(t->t.pos().getY()).min().orElseThrow(),blocks.stream().mapToInt(t->t.pos().getZ()).min().orElseThrow());
        BlockPos hi=new BlockPos(blocks.stream().mapToInt(t->t.pos().getX()).max().orElseThrow(),blocks.stream().mapToInt(t->t.pos().getY()).max().orElseThrow(),blocks.stream().mapToInt(t->t.pos().getZ()).max().orElseThrow());
        var placement=new PlacementInfo(file.getFileName().toString(),file.getFileName().toString(),lo,net.minecraft.util.BlockRotation.NONE,net.minecraft.util.BlockMirror.NONE,1,1,true);
        return new TargetSet(blocks,lo,hi,List.of(placement),1,0,true,false);
    }
    /** Same preparation as the permanent RealBrewerTest: current rules and survival targets, standing beside the machine. */
    private static PlanInputFile.Data currentRules(PlanInputFile.Data data) throws Exception {
        List<com.smartbuilder.planner.BlockRules> rules=new ArrayList<>();
        int[] world=data.world().clone(); List<Integer> kept=new ArrayList<>();
        for(int[] cells:List.of(data.targets(),world)) for(int i=0;i<cells.length;i+=5) {
            BlockState state=BlockArgumentParser.block(Registries.BLOCK.getReadOnlyWrapper(),data.stateName(cells[i+3]),false).blockState();
            if(cells!=world && IllegalBlocks.isIllegal(Registries.BLOCK.getId(state.getBlock()).toString())) continue;
            int rule=rules.size();
            rules.add(com.smartbuilder.export.BlockRulesMapper.rulesFor(state,net.minecraft.world.EmptyBlockView.INSTANCE,new BlockPos(cells[i],cells[i+1],cells[i+2])));
            if(cells==world) cells[i+4]=rule;
            else { for(int k=0;k<4;k++) kept.add(cells[i+k]); kept.add(rule); }
        }
        return new PlanInputFile.Data(data.name(),new com.smartbuilder.planner.Pos(95,-60,707),data.states(),rules,kept.stream().mapToInt(Integer::intValue).toArray(),world,data.temps(),data.breakVetoes(),data.clear(),data.clearable(),data.keep(),data.fluid(),data.expectedFluids(),data.refillHome());
    }
    public static void run(Path dir, UiSelfTest.Check check) throws Exception {
        Files.createDirectories(dir);
        for(String property:List.of("smartbuilder.farmfile","smartbuilder.brewerfile","smartbuilder.bonefile")) {
            Path original=Path.of(System.getProperty(property)); byte[] before=Files.readAllBytes(original);
            TargetSet raw=fixture(property); FilterRules rules=new FilterRules();
            // A real replacement and an ignore/box round trip; all resulting states are independently reloaded by save().
            String from=Registries.BLOCK.getId(raw.blocks().getFirst().state().getBlock()).toString();
            rules.putReplacement(from,from.equals("minecraft:stone")?"minecraft:cobblestone":"minecraft:stone");
            TargetSet edited=FilterApplier.apply(raw,rules,raw.min(),Map.of()).targets();
            Path output=dir.resolve(property.substring(13)+"-edited.litematic");
            Files.deleteIfExists(output);
            EditedSchematic.save(edited,output,false);
            byte[] old=Files.readAllBytes(output);
            boolean refused=false; try { EditedSchematic.save(raw,output,false); } catch(java.io.IOException expected) { refused=true; }
            check.check("Part 2: existing export refuses implicit overwrite "+property,refused,output.toString());
            EditedSchematic.save(raw,output,true);
            boolean backup;
            try(var files=Files.list(dir)) { backup=files.filter(p->p.getFileName().toString().startsWith(output.getFileName()+".backup-")).anyMatch(p->{ try { return Arrays.equals(old,Files.readAllBytes(p)); } catch(Exception e) { return false; } }); }
            check.check("Part 2: backup and exact reload "+property,backup,raw.size()+" block states reloaded and compared, including air");
            check.check("Part 2: original unchanged "+property,Arrays.equals(before,Files.readAllBytes(original)),original.toString());
        }
        var raw=fixture("smartbuilder.farmfile");
        var incomplete=new TargetSet(raw.blocks(),raw.min(),raw.max(),raw.placements(),1,1,false,false);
        Path partial=dir.resolve("incomplete-must-not-exist.litematic");
        boolean partialRefused=false;
        try { EditedSchematic.save(incomplete,partial,false); } catch(java.io.IOException expected) { partialRefused=true; }
        check.check("Part 2: incomplete schematic cannot be exported",partialRefused&&!Files.exists(partial),partial.toString());
        // Export a region offset from its placement origin: a selected part must not move on reload.
        var placement=raw.placements().getFirst();
        var shifted=new PlacementInfo(placement.name(),placement.fileName(),raw.min().add(-3,-2,-4),placement.rotation(),placement.mirror(),1,1,true);
        var offsetSet=new TargetSet(raw.blocks(),raw.min(),raw.max(),List.of(shifted),1,0,true,false);
        Path offsetFile=dir.resolve("offset-selection.litematic"); Files.deleteIfExists(offsetFile);
        EditedSchematic.save(offsetSet,offsetFile,false);
        var loadedOffset=LitematicaSchematic.createFromFile(dir.toFile(),offsetFile.getFileName().toString());
        check.check("Part 2: export retains selection offset from placement origin",new BlockPos(3,2,4).equals(loadedOffset.getSubRegionPosition("edited")),loadedOffset.getSubRegionPosition("edited").toShortString());
        com.smartbuilder.ui.model.UiModel.get().overrideRaw(raw);
        var editor=new com.smartbuilder.ui.TweakEditor(); editor.refresh();
        String before=editor.rules().toJson("check");
        editor.edit(r->r.putReplacement("cobblestone","glass"));
        check.check("Part 2: filter action saves through the shared pipeline","minecraft:glass".equals(editor.rules().replacementFor("cobblestone")),editor.error);
        editor.undo();
        check.check("Part 2: undo restores the complete previous filter",before.equals(editor.rules().toJson("check")),editor.error);
        com.smartbuilder.ui.model.UiModel.get().overrideRaw(null);

        var brewerFile=Path.of(System.getProperty("smartbuilder.brewerfile")).resolveSibling("new_auto_brewer.json");
        var data=currentRules(PlanInputFile.read(Files.readString(brewerFile)));
        var plan=new com.smartbuilder.planner.Planner(data.toPlanInput(com.smartbuilder.planner.PlannerConfig.defaults().withMaxMillis(20000))).plan();
        List<com.smartbuilder.ui.core.ProblemRow> manual=new ArrayList<>();
        for(var step:plan.manualSteps()) {
            BlockState state=BlockArgumentParser.block(Registries.BLOCK.getReadOnlyWrapper(),data.stateName(step.stateId()),false).blockState();
            String reason=step.reason()+": "+step.note(); var pos=step.pos();
            var needs=com.smartbuilder.materials.MaterialMapper.forState(state).items();
            manual.add(new com.smartbuilder.ui.core.ProblemRow(needs.isEmpty()?state.getBlock().asItem():needs.getFirst().item(),state.getBlock().getName().getString(),pos.x(),pos.y(),pos.z(),com.smartbuilder.ui.core.ProblemRow.words(reason),com.smartbuilder.ui.core.ProblemRow.actionFor(reason)));
        }
        brewerProblems=List.copyOf(manual);
        check.check("Part 2: Problems shows actual unsealed brewer manual steps",!manual.isEmpty(),manual.toString());

        var config=com.smartbuilder.config.SbConfig.get(); var settings=config.toJson();
        try {
            com.smartbuilder.ui.Presets.save();
            var presets=com.smartbuilder.ui.Presets.saved();
            var preset=presets.stream().max(Comparator.comparingLong(p->p.toFile().lastModified())).orElseThrow();
            com.smartbuilder.ui.Presets.builtIn("Quiet");
            check.check("Part 2: Quiet switches sounds and toasts off",!config.sounds.get()&&!config.toasts.get(),config.toJson().toString());
            com.smartbuilder.ui.Presets.builtIn("Fast single-player");
            check.check("Part 2: Fast single-player changes only the available verification setting","5".equals(config.find("verify-ticks").valueText()),config.find("verify-ticks").valueText());
            com.smartbuilder.ui.Presets.builtIn("Safe server");
            check.check("Part 2: Safe server restores default verification and server timing",config.find("verify-ticks").isDefault()&&config.serverSafetyMargin.isDefault(),config.toJson().toString());
            var snapshot=config.toJson();
            Path broken=dir.resolve("broken-preset.json"); Files.writeString(broken,"{}");
            boolean rejected=false;
            try { com.smartbuilder.ui.Presets.load(broken); } catch(java.io.IOException expected) { rejected=true; }
            check.check("Part 2: damaged preset leaves current settings alone",rejected&&snapshot.equals(config.toJson()),config.toJson().toString());
            com.smartbuilder.ui.Presets.load(preset);
            check.check("Part 2: owner preset restores settings and HUD",settings.equals(config.toJson()),config.toJson().toString());
        } finally { config.all().forEach(com.smartbuilder.config.Setting::reset); config.hud().reset(); config.applyJson(settings); }
    }
}
