package com.smartbuilder.ui.screen;

import com.smartbuilder.filter.*;
import com.smartbuilder.schematic.EditedSchematic;
import com.smartbuilder.ui.TweakEditor;
import com.smartbuilder.ui.core.*;
import com.smartbuilder.ui.draw.*;
import com.smartbuilder.ui.widgets.*;
import net.minecraft.client.MinecraftClient;
import java.nio.file.Path;
import java.util.*;

/** Flat lists and vanilla slots; expensive registry/safety work happens only after a click. */
final class TweaksTab implements ScreenTab {
    private final TweakEditor editor = new TweakEditor();
    private final Scroll scroll = new Scroll(20);
    private final Field search = new Field("Search blocks...", 64);
    private final Map<String,Btn> buttons = new HashMap<>();
    private final Map<String,Box> controls = new HashMap<>();
    Box control(String key) { return controls.get(key); }
    private String page = "Blocks", from;
    private Map<String,String> pending = Map.of();
    private List<String> warnings = List.of();
    private List<String> choices = List.of();
    private int previewChanged;
    private int[] box;
    private Path saved;
    private boolean overwrite;
    private boolean reset;
    private boolean overwriteOriginal;
    void showPage(String name) {
        editor.refresh();
        if(name.equals("Pick replacement")) { from="minecraft:cobblestone"; choices=editor.preparePicker(); }
        if(name.equals("Preview swap")) { preview(Map.of("minecraft:cobblestone","minecraft:glass")); return; }
        go(name);
    }
    @Override public void opened() { editor.refresh(); }
    @Override public boolean capturesKeys() { return search.focused(); }
    @Override public boolean handleEscape() {
        if (page.equals("Blocks")) return false;
        go("Blocks"); pending=Map.of(); return true;
    }
    private boolean button(Px p, UiInput in, Tip tip, String label, Box b, boolean primary) {
        return button(p, in, tip, label, label, b, primary);
    }
    private boolean button(Px p, UiInput in, Tip tip, String key, String label, Box b, boolean primary) {
        controls.put(key, b);
        Btn v = buttons.computeIfAbsent(key, k -> new Btn(label, primary));
        v.label = label;
        return v.render(p,in,b,tip);
    }
    private void go(String name) { overwrite=false; overwriteOriginal=false; reset=false; box=null; page=name; scroll.reset(); search.clear(); search.blur(); }
    private void preview(Map<String,String> rules) { pending=rules; warnings=editor.warnings(rules); previewChanged=editor.changed(rules); go("Preview swap"); }
    @Override public void render(Px p, UiInput in, Box b, Tip tip) {
        editor.refresh();
        controls.clear();
        p.bold("Schematic tweaks",b.x(),b.y(),Pal.TXT,false);
        if (editor.raw()==null) { p.text("Load and select a Litematica placement first.",b.x(),b.y()+22,Pal.DIM,false); return; }
        String hint = !editor.error.isEmpty() ? editor.error : !editor.editable() ? editor.disabledReason() : "Filters apply to plan, materials and final check.";
        p.text(p.fit(hint,b.w()),b.x(),b.y()+12,Pal.DIM,false);
        if(in.over(new Box(b.x(),b.y()+10,b.w(),12))) tip.offer("Schematic filters",hint);
        String[] nav = {"Blocks","Palette","Ignore","Part","Cheaper","Save"};
        Layouts.Editor geometry=Layouts.editor(b);
        for(int i=0;i<nav.length;i++) if(button(p,in,tip,nav[i],geometry.navigation()[i],false)) go(nav[i]);
        Box view = geometry.body();
        if(view.h()<40) return;
        if (page.equals("Pick replacement")) {
            if(search.render(p,in,new Box(view.x(),view.y(),view.w(),14))) scroll.reset();
            grid(p,in,new Box(view.x(),view.y()+20,view.w(),Math.max(0,view.h()-20)),tip);
        } else if(page.equals("Preview swap")) previewPage(p,in,view,tip);
        else if(page.equals("Part")) part(p,in,view,tip);
        else if((page.equals("Save") || page.equals("Save pending"))) savePage(p,in,view,tip);
        else list(p,in,view,tip);
        int foot=geometry.footer().y();
        if(button(p,in,tip,"Undo",new Box(b.x(),foot,48,14),false)) editor.undo();
        if(button(p,in,tip,reset ? "Confirm reset" : "Reset filters",new Box(b.x()+54,foot,88,14),false)) {
            if(reset) { editor.reset(); reset=false; } else reset=true;
        }
        p.text(p.fit(page,b.w()-150),b.x()+150,foot+3,Pal.DIM,false);
    }
    private void list(Px p, UiInput in, Box view, Tip tip) {
        List<String> rows = switch(page) {
            case "Palette" -> editor.paletteOptions();
            case "Ignore" -> Arrays.asList(TweakFamilies.CATEGORIES);
            case "Cheaper" -> editor.types().keySet().stream().filter(TweakFamilies.CHEAPER::containsKey).toList();
            default -> List.copyOf(editor.types().keySet());
        };
        scroll.begin(p,in,view,rows.size()*20);
        for(int i=0;i<rows.size();i++) {
            String id=rows.get(i); Box row = new Box(view.x(),view.y()+i*20-scroll.offset(),view.w()-Layouts.SCROLL_LANE,20);
            if(!Scroll.visible(row,view)) continue;
            boolean over=in.over(row)&&in.over(view); if(over) p.fill(row,Pal.SEL);
            if(page.equals("Ignore")) {
                p.text((editor.rules().categories().contains(id)?"[x] ":"[ ] ")+id,row.x()+2,row.y()+6,Pal.TXT,false);
                if(over) tip.offer(id,"Ignore this category for this schematic. Global ignores still apply."+
                    (id.equals("Illegal in survival")&&FilteredTargets.ignoreIllegal()?"\nThe global survival-illegal filter is on in Settings > Filters.":""));
                if(over&&in.takeClick(row)) editor.edit(r->r.toggleCategory(id));
            } else if(page.equals("Palette")) {
                String[] pair=id.split(" > "); Map<String,String> swap=editor.family(pair[0],pair[1]);
                p.text(p.fit(id.replace('_',' '),row.w()-42),row.x()+2,row.y()+6,Pal.TXT,false);
                p.num(Integer.toString(editor.affected(swap)),row.right()-4,row.y()+6,Pal.DIM,false);
                if(over) tip.offer("Family swap","Source blocks before ignores. Click to preview actual changes.");
                if(over&&in.takeClick(row)) preview(swap);
            } else {
                var block=editor.block(id); Slots.draw(p,row.x(),row.y()+1,editor.icon(id),null,MaterialRow.Status.ENOUGH,over);
                String name=block.getName().getString();
                p.text(p.fit(name,row.w()-102),row.x()+24,row.y()+6,Pal.TXT,false);
                p.num(Integer.toString(editor.types().getOrDefault(id,0)),row.right()-46,row.y()+6,Pal.DIM,false);
                Box ignore=new Box(row.right()-40,row.y()+3,36,14);
                if(page.equals("Blocks")) {
                    String label=editor.rules().ignoredBlocks().contains(id)?"Keep":"Skip";
                    if(ignore.within(view)&&button(p,in,tip,"ignore:"+id,label,ignore,false)) editor.edit(r->{ if(!r.removeIgnoredBlock(id)) r.addIgnoredBlock(id); });
                }
                if(over) tip.offer(name,id+(editor.rules().replacementFor(id)==null?"":"\nReplaced with "+editor.rules().replacementFor(id)));
                if(over&&in.takeClick(row)) {
                    if(page.equals("Cheaper")) preview(Map.of(id,TweakFamilies.CHEAPER.get(id)));
                    else { from=id; choices=editor.preparePicker(); go("Pick replacement"); }
                }
            }
        }
        scroll.end(p,in,view,rows.size()*20);
        if(rows.isEmpty()) p.text("No suggestions for this schematic.",view.x(),view.y()+4,Pal.DIM,false);
    }
    private void grid(Px p,UiInput in,Box view,Tip tip) {
        // Minecraft 1.21.1 Registry.getIds(): registry inventory is cached on opening the picker.
        List<String> found=choices.stream().filter(id->id.contains(search.text().toLowerCase(Locale.ROOT).replace(' ','_'))).toList();
        int cols=Math.max(1,(view.w()-Layouts.SCROLL_LANE)/20), height=(found.size()+cols-1)/cols*20;
        scroll.begin(p,in,view,height);
        for(int i=0;i<found.size();i++) {
            Box tile=new Box(view.x()+i%cols*20,view.y()+i/cols*20-scroll.offset(),18,18);
            if(!Scroll.visible(tile,view)) continue;
            var block=editor.block(found.get(i)); boolean over=in.over(tile)&&in.over(view);
            Slots.draw(p,tile.x(),tile.y(),editor.icon(found.get(i)),null,MaterialRow.Status.ENOUGH,over);
            if(over) tip.offer(block.getName().getString(),found.get(i));
            if(over&&in.takeClick(tile)) { preview(Map.of(from,found.get(i))); break; }
        }
        scroll.end(p,in,view,height);
    }
    private void previewPage(Px p,UiInput in,Box v,Tip tip) {
        p.bold(previewChanged+" blocks will change",v.x(),v.y(),Pal.TXT,false);
        Box body=new Box(v.x(),v.y()+15,v.w(),Math.max(0,v.h()-37));
        List<String> lines=new ArrayList<>();
        pending.forEach((a,b)->lines.add(editor.block(a).getName().getString()+" -> "+editor.block(b).getName().getString()));
        if(warnings.isEmpty()) lines.add("No known physics warnings. Test working farms after a swap.");
        else for(String warning:warnings) lines.add("["+badge(warning)+"] "+shortWarning(warning));
        List<String> wrapped=new ArrayList<>(); for(String s:lines) wrapped.addAll(p.wrap(s,body.w()-8));
        scroll.begin(p,in,body,wrapped.size()*10);
        for(int i=0;i<wrapped.size();i++) p.text(wrapped.get(i),body.x(),body.y()+i*10-scroll.offset(),Pal.DIM,false);
        scroll.end(p,in,body,wrapped.size()*10);
        if(button(p,in,tip,"Apply filter",new Box(v.x(),v.bottom()-16,90,14),true)) { editor.apply(pending); go("Blocks"); }
        if(button(p,in,tip,"Save instead",new Box(v.x()+96,v.bottom()-16,90,14),false)) go("Save pending");
    }
    private static String shortWarning(String s) {
        return switch(badge(s)) {
            case "OBSERVED" -> "Changes what an observer watches.";
            case "SHAPE" -> "Changes standing and item paths.";
            case "GRAVITY" -> "Needs support; may fall when updated.";
            case "REDSTONE" -> s.contains("solid")?"Changes how power passes through it.":"Changes a redstone power source.";
            case "STATE" -> "Unmatched properties return to defaults.";
            default -> "Changes light and what can be seen through it.";
        };
    }
    private static String badge(String s) {
        if(s.contains("observer")) return "OBSERVED"; if(s.contains("collision")) return "SHAPE";
        if(s.contains("gravity")) return "GRAVITY"; if(s.contains("power")) return "REDSTONE";
        if(s.contains("properties")) return "STATE"; return "LIGHT";
    }
    private void part(Px p,UiInput in,Box v,Tip tip) {
        var raw=editor.raw(); var origin=FilteredTargets.origin(raw);
        if(origin==null) return;
        int[] full={raw.min().getX()-origin.getX(),raw.min().getY()-origin.getY(),raw.min().getZ()-origin.getZ(),raw.max().getX()-origin.getX(),raw.max().getY()-origin.getY(),raw.max().getZ()-origin.getZ()};
        if(box==null) box=editor.rules().selection()==null?full.clone():editor.rules().selection();
        String[] labels={"X from","Layer from","Z from","X to","Layer to","Z to"};
        Box controls=new Box(v.x(),v.y(),v.w(),Math.max(0,v.h()-22));
        scroll.begin(p,in,controls,108);
        for(int i=0;i<6;i++) {
            int y=controls.y()+i*18-scroll.offset();
            p.text(labels[i]+" "+box[i],v.x(),y+3,Pal.TXT,false);
            Box bar=new Box(v.x()+85,y+3,Math.max(12,v.w()-91),9); p.fill(bar,Pal.TRACK);
            this.controls.put("slider:"+i,bar);
            int axis=i%3,low=full[axis],high=full[axis+3];
            int x=bar.x()+(high==low?0:(box[i]-low)*(bar.w()-3)/(high-low)); p.fill(x,bar.y()-2,3,13,Pal.TXT);
            if(bar.within(controls)&&in.over(bar)&&in.down) { box[i]=Layouts.selectionValue(low,high,(in.mx-bar.x())/(bar.w()-1)); if(i<3) box[i+3]=Math.max(box[i],box[i+3]); else box[i-3]=Math.min(box[i],box[i-3]); }
        }
        scroll.end(p,in,controls,108);
        if(button(p,in,tip,"Apply box",new Box(v.x(),v.bottom()-16,80,14),true)) { editor.edit(r->r.selection(box)); com.smartbuilder.ui.WorldHints.selection(editor.raw(),box); }
        if(button(p,in,tip,"Whole build",new Box(v.x()+86,v.bottom()-16,84,14),false)) { editor.edit(r->r.selection(null)); box=full; com.smartbuilder.ui.WorldHints.clearSelection(); }
    }
    private void savePage(Px p,UiInput in,Box v,Tip tip) {
        List<String> lines=new ArrayList<>(p.wrap("Save the filtered placement as a new .litematic. Rotations are baked in. Block states only: no entities or container contents. Reload at the original placement origin with no rotation or mirror.",v.w()-8));
        if(saved!=null) lines.addAll(p.wrap("Verified: "+saved.getFileName(),v.w()-8));
        int height=lines.size()*10+60;
        scroll.begin(p,in,v,height); int y=v.y()-scroll.offset();
        for(String line:lines) { p.text(line,v.x(),y,Pal.DIM,false); y+=10; }
        Box copy=new Box(v.x(),y+8,104,14);
        if(copy.within(v)&&button(p,in,tip,"Save new copy",copy,true)) save(false);
        Box replace=new Box(v.x(),y+26,120,14);
        if(saved!=null&&replace.within(v)&&button(p,in,tip,overwrite?"Confirm overwrite":"Overwrite copy",replace,false)) { if(overwrite) { save(true); overwrite=false; } else overwrite=true; }
        Box original=new Box(v.x(),y+44,Math.min(196,v.w()-6),14);
        if(!page.equals("Save pending")&&original.within(v)&&button(p,in,tip,overwriteOriginal?"Confirm overwrite original":"Overwrite original (backup)",original,false)) {
            if(overwriteOriginal) { overwriteOriginal(); overwriteOriginal=false; } else overwriteOriginal=true;
        }
        scroll.end(p,in,v,height);
    }
    private void overwriteOriginal() {
        var file=com.smartbuilder.schematic.LitematicaReader.selectedFile();
        if(editor.raw().placements().size()!=1) { editor.error="Select just one placement before overwriting its file."; return; }
        if(file==null) { editor.error="Select a file-backed placement first."; return; }
        if(!editor.editable()) { editor.error="Stop the build before saving tweaks."; return; }
        try { saved=EditedSchematic.save(editor.intended(),file.toPath(),true); editor.error=""; }
        catch(Exception e) { editor.error="Save failed: "+e.getMessage(); }
    }
    private void save(boolean replace) {
        if(!editor.editable()) { editor.error="Stop the build before saving tweaks."; return; }
        try {
            var result=editor.intended();
            if(page.equals("Save pending")) {
                var r=editor.rules().mergedWith(FilteredTargets.globalRules()); pending.forEach(r::putReplacement);
                result=FilterApplier.apply(editor.raw(),r,FilteredTargets.origin(editor.raw()),Map.of(),FilteredTargets.ignoreIllegal()).targets();
            }
            Path file=replace?saved:MinecraftClient.getInstance().runDirectory.toPath().resolve("schematics").resolve(FilterStore.fileSafe(FilteredTargets.schematicName(editor.raw()))+"-edited-"+System.currentTimeMillis()+".litematic");
            saved=EditedSchematic.save(result,file,replace);
            editor.error="";
        } catch(Exception e) { editor.error="Save failed: "+e.getMessage(); }
    }
}
