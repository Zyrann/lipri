package com.smartbuilder.ui.screen;

import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.ui.Presets;
import com.smartbuilder.ui.core.*;
import com.smartbuilder.ui.draw.*;
import com.smartbuilder.ui.widgets.*;
import java.nio.file.Path;
import java.util.*;

final class PresetsTab implements ScreenTab {
    private final Scroll scroll=new Scroll(22);
    private final Map<String,Btn> buttons=new HashMap<>();
    private List<Path> files=List.of();
    private String message="Choose a preset, or save your current settings.";
    @Override public void opened() { refresh(); }
    private void refresh() { try { files=Presets.saved(); } catch(Exception e) { message=e.getMessage(); } }
    @Override public void render(Px p,UiInput in,Box b,Tip tip) {
        p.bold("Presets",b.x(),b.y(),Pal.TXT,false);
        p.text(p.fit(message,b.w()),b.x(),b.y()+14,Pal.DIM,false);
        List<String> rows=new ArrayList<>(List.of("Safe server","Fast single-player","Quiet","Save current settings"));
        files.forEach(f->rows.add(f.getFileName().toString().replace(".json","")));
        Box v=new Box(b.x(),b.y()+34,b.w(),Math.max(0,b.h()-34));
        scroll.begin(p,in,v,rows.size()*34);
        for(int i=0;i<rows.size();i++) {
            String s=rows.get(i); Box row=new Box(v.x(),v.y()+i*34-scroll.offset(),v.w()-6,30);
            if(!Scroll.visible(row,v)) continue;
            Btn btn=buttons.computeIfAbsent(s,k->new Btn(k,false));
            BuildSession session=BuildSession.current(); btn.enabled=session==null||!session.isBusy();
            if(new Box(row.x(),row.y(),Math.min(row.w(),170),14).within(v)&&btn.render(p,in,new Box(row.x(),row.y(),Math.min(row.w(),170),14),tip)) try {
                if(i<3) Presets.builtIn(s); else if(i==3) Presets.save(); else Presets.load(files.get(i-4));
                message=i==3?"Saved your settings in a numbered preset.":"Applied "+s+"."; refresh();
            } catch(Exception e) { message=e.getMessage(); }
            String detail=s.equals("Safe server")?"Default verification and server timing.":s.equals("Fast single-player")?"5-tick verification; use in single-player.":s.equals("Quiet")?"Sounds and toasts off; HUD stays visible.":i==3?"Includes settings and HUD layout.":"Restore these settings and HUD layout.";
            p.text(p.fit(detail,row.w()),row.x(),row.y()+19,Pal.DIM,false);
        }
        scroll.end(p,in,v,rows.size()*34);
    }
}
