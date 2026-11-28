package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.*;
import net.minecraft.block.Blocks;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.EmptyBlockView;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class PistonConstructionGeometryTest {
    @BeforeAll static void boot() { McBootstrap.init(); }

    @Test void everyNewPistonUsesItsRealRetractedConstructionBodyWithoutChangingItsDesiredState() {
        for(var block: new net.minecraft.block.Block[]{Blocks.PISTON,Blocks.STICKY_PISTON}) for(var direction:Direction.values()) {
            var desired=block.getDefaultState().with(Properties.FACING,direction).with(Properties.EXTENDED,true);
            var placed=desired.with(Properties.EXTENDED,false);
            var target=BlockRulesMapper.mapTarget(desired,EmptyBlockView.INSTANCE,BlockPos.ORIGIN).rules();
            assertTrue(target.fullSolid(),direction.toString());
            assertEquals(BlockRulesMapper.rulesFor(placed),target);
            assertTrue(desired.get(Properties.EXTENDED),"the schematic's desired state must remain intact");
        }
    }

    @Test void anAlreadyExtendedWorldPistonKeepsItsActualTrimmedGeometry() {
        var extended=Blocks.STICKY_PISTON.getDefaultState().with(Properties.FACING,Direction.NORTH).with(Properties.EXTENDED,true);
        assertFalse(BlockRulesMapper.rulesFor(extended).fullSolid());
        assertTrue(BlockRulesMapper.rulesFor(extended.with(Properties.EXTENDED,false)).fullSolid());
    }

    @Test void theRecordedSlimeComparatorRayCannotPassThroughARetractedPistonsNose() {
        var desired=Blocks.STICKY_PISTON.getDefaultState().with(Properties.FACING,Direction.NORTH).with(Properties.EXTENDED,true);
        var grid=new Grid(104,-41,6005,112,-33,6011);
        int piston=grid.idx(107,-37,6008);
        grid.fill(grid.idx(108,-38,6008),1,BlockRules.solid());
        grid.fill(piston,2,BlockRulesMapper.rulesFor(desired));
        assertTrue(Geometry.lineClear(grid,107.5,-35.38,6007.5,108.25,-37,6008.5),
            "the old simulated extended nose admits this recorded click");
        grid.set(piston,2,BlockRulesMapper.mapTarget(desired,EmptyBlockView.INSTANCE,new BlockPos(107,-37,6008)).rules());
        assertFalse(Geometry.lineClear(grid,107.5,-35.38,6007.5,108.25,-37,6008.5),
            "a newly placed retracted piston blocks the same ray, as the native trace observed");
    }

    @Test void theRecordedPartialSlimeBuildPlansEveryRemainingTargetWithTheRealConstructionBodies() throws Exception {
        var file=Path.of("src/test/resources/regression/slime_piston_replan.json");
        var raw=com.smartbuilder.planner.io.PlanInputFile.read(Files.readString(file));
        int pistonRow=-1;
        for(int i=0;i<raw.targets().length;i+=5) if(raw.targets()[i]==107 && raw.targets()[i+1]==-37 && raw.targets()[i+2]==6008) pistonRow=i;
        assertTrue(pistonRow>=0);
        assertFalse(raw.rules().get(raw.targets()[pistonRow+4]).fullSolid(),"the recorded failed export used the trimmed body");
        var data=RealFixtures.remap(raw);
        assertTrue(data.rules().get(data.targets()[pistonRow+4]).fullSolid());
        var input=data.toPlanInput(PlannerConfig.defaults());
        var plan=new Planner(input).plan();
        var checked=com.smartbuilder.planner.validate.PlanValidator.validate(input,plan);
        Files.writeString(Path.of("build/slime-piston-replan-current.txt"),com.smartbuilder.planner.io.PlanText.summary("recorded piston replan","",plan,checked,data::stateName)
            +"\n"+com.smartbuilder.planner.io.PlanText.steps(plan,data::stateName));
        assertTrue(checked.ok(),checked.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(),plan.manualSteps().toString());
        assertEquals(input.targets().size(),plan.stats().placed());
    }

    @Test void writeCurrentConstructionRulesForStandaloneFixtureReplay() throws Exception {
        var output=Path.of("build/construction-fixtures");
        Files.createDirectories(output);
        for(var file:new Path[]{RealFixtures.FARM,RealFixtures.BREWER,RealFixtures.BONE,
            Path.of("src/test/resources/real/slime1.json"),Path.of("src/test/resources/real/slime1_refill.json")}) {
            var raw=com.smartbuilder.planner.io.PlanInputFile.read(Files.readString(file));
            var mapped=RealFixtures.remap(raw);
            assertEquals(raw.states(),mapped.states(),"original desired states stay intact");
            Files.writeString(output.resolve(file.getFileName()),com.smartbuilder.planner.io.PlanInputFile.write(mapped));
        }
    }
}
