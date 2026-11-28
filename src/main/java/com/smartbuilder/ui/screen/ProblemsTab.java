package com.smartbuilder.ui.screen;

import com.smartbuilder.ui.WorldHints;
import com.smartbuilder.ui.core.*;
import com.smartbuilder.ui.draw.*;
import com.smartbuilder.ui.model.*;
import com.smartbuilder.ui.widgets.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;
import java.util.*;

/** Read-only explanation of what remains, plus the existing explicit seal approval action. */
final class ProblemsTab implements ScreenTab {
    private final Scroll scroll=new Scroll(64);
    private final Map<String,Btn> buttons=new HashMap<>();
    @Override public void render(Px p,UiInput in,Box b,Tip tip) {
        var model=UiModel.get(); var rows=model.problems();
        p.bold("Problems ("+rows.size()+")",b.x(),b.y(),Pal.TXT,false);
        if(!model.sealCells().isEmpty()) {
            Btn seal=buttons.computeIfAbsent("seal",k->new Btn("Confirm seal",true));
            seal.tip="Approve every permanent outside seal listed below. Resume does not approve it.";
            if(seal.render(p,in,new Box(b.right()-104,b.y(),104,14),tip)) UiActions.confirmFluidSeal();
        }
        if(rows.isEmpty()) { p.text("No problems reported. Plan the build to check it.",b.x(),b.y()+26,Pal.DIM,false); return; }
        Box view=new Box(b.x(),b.y()+24,b.w(),Math.max(0,b.h()-24));
        // Rows have enough height for the same text at every width; no clipped reasons.
        int total=0; List<Integer> heights=new ArrayList<>();
        for(var r:rows) { int h=Layouts.problem(p.wrap(r.reason(),view.w()-30).size(),p.wrap(r.action(),view.w()-30).size(),r.x()!=null).height(); heights.add(h); total+=h; }
        scroll.begin(p,in,view,total); int y=view.y()-scroll.offset();
        for(int i=0;i<rows.size();i++) {
            var r=rows.get(i); int h=heights.get(i); Box row=new Box(view.x(),y,view.w()-6,h);
            if(Scroll.visible(row,view)) {
                if(r.icon() instanceof Item item) Slots.draw(p,row.x(),y,item,null,MaterialRow.Status.ENOUGH,false);
                p.text(p.fit(r.name(),row.w()-26),row.x()+24,y,Pal.TXT,false);
                p.text(r.coordinates(),row.x()+24,y+10,Pal.DIM,false);
                var geometry=Layouts.problem(p.wrap(r.reason(),row.w()-24).size(),p.wrap(r.action(),row.w()-24).size(),r.x()!=null);
                int textY=y+geometry.reasonY();
                for(String line:p.wrap(r.reason(),row.w()-24)) { p.text(line,row.x()+24,textY,Pal.TXT,false); textY+=10; }
                for(String line:p.wrap(r.action(),row.w()-24)) { p.text(line,row.x()+24,textY,Pal.DIM,false); textY+=10; }
                if(r.x()!=null) {
                    Btn show=buttons.computeIfAbsent("show"+i,k->new Btn("Show me",false));
                    Btn copy=buttons.computeIfAbsent("copy"+i,k->new Btn("Copy coords",false));
                    if(new Box(row.x()+24,y+geometry.buttonsY(),62,14).within(view)&&show.render(p,in,new Box(row.x()+24,y+geometry.buttonsY(),62,14),tip)) { WorldHints.show(new BlockPos(r.x(),r.y(),r.z())); MinecraftClient.getInstance().setScreen(null); }
                    // Minecraft 1.21.1 Keyboard.setClipboard forwards text to the window clipboard.
                    if(new Box(row.x()+92,y+geometry.buttonsY(),82,14).within(view)&&copy.render(p,in,new Box(row.x()+92,y+geometry.buttonsY(),82,14),tip)) MinecraftClient.getInstance().keyboard.setClipboard(r.coordinates());
                }
                p.fill(row.x(),y+h-1,row.w(),1,Pal.LINE);
            }
            y+=h;
        }
        scroll.end(p,in,view,total);
    }
}
