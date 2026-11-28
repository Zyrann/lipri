package com.smartbuilder.ui;

import com.smartbuilder.filter.FilterApplier;
import com.smartbuilder.filter.FilterRules;
import com.smartbuilder.filter.FilteredTargets;
import com.smartbuilder.schematic.TargetSet;
import java.util.HashMap;
import java.util.Map;

/** Count actual state changes after ignores and existing replacements, only when opening a preview. */
public final class ReplacementPreview {
    private ReplacementPreview() { }
    public static int changed(TargetSet raw, FilterRules active, Map<String,String> replacements, boolean ignoreIllegal) {
        var next = active.copy();
        replacements.forEach(next::putReplacement);
        var origin = FilteredTargets.origin(raw);
        var before = FilterApplier.apply(raw,active,origin,Map.of(),ignoreIllegal).targets();
        var after = FilterApplier.apply(raw,next,origin,Map.of(),ignoreIllegal).targets();
        var states = new HashMap<net.minecraft.util.math.BlockPos,net.minecraft.block.BlockState>();
        before.blocks().forEach(t -> states.put(t.pos(),t.state()));
        int changed = 0;
        for (var t : after.blocks()) if (!t.state().equals(states.remove(t.pos()))) changed++;
        return changed + states.size();
    }
}
