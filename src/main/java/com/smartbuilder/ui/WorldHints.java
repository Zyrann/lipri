package com.smartbuilder.ui;

import com.smartbuilder.config.*;
import com.smartbuilder.event.Ev;
import com.smartbuilder.filter.FilteredTargets;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.util.math.BlockPos;
import java.util.List;

/** Render-only selection and problem locator. No path, rotation or interaction is requested. */
public final class WorldHints {
    private static BlockPos problem;
    private static long until;
    private static long selectionVersion;
    private static List<BlockPos> selected = List.of();
    private static boolean registered;
    private static void init() {
        if(registered) return; registered=true;
        Ev.GAME_LEFT.add(()-> { problem=null; selected=List.of(); });
        Ev.WORLD_BOXES.add(boxes->{
            Rgba c=new Rgba(230,230,234,255), faint=new Rgba(230,230,234,24);
            for(BlockPos p:selectionVersion==FilteredTargets.version()?selected:List.<BlockPos>of()) boxes.box(p,faint,c,ShapeMode.LINES);
            if(problem!=null && System.currentTimeMillis()<until) {
                boxes.box(problem,faint,c,ShapeMode.BOTH);
                boxes.box(problem.getX()+0.45,problem.getY()+1,problem.getZ()+0.45,problem.getX()+0.55,problem.getY()+96,problem.getZ()+0.55,faint,c,ShapeMode.LINES);
            }
        });
    }
    public static void show(BlockPos p) { init(); problem=p; until=System.currentTimeMillis()+30000; }
    public static void clearSelection() { selected=List.of(); }
    public static void selection(TargetSet raw,int[] b) {
        init(); selectionVersion=FilteredTargets.version(); BlockPos origin=FilteredTargets.origin(raw); if(origin==null) return;
        selected=raw.blocks().stream().map(t->t.pos()).filter(p->{ var q=p.subtract(origin); return q.getX()>=b[0]&&q.getY()>=b[1]&&q.getZ()>=b[2]&&q.getX()<=b[3]&&q.getY()<=b[4]&&q.getZ()<=b[5]; }).limit(2000).toList();
    }
}
