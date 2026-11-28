package com.smartbuilder.ui.core;

/** Plain values for a problem; a missing material has no coordinate. */
public record ProblemRow(Object icon, String name, Integer x, Integer y, Integer z, String reason, String action) {
    /** Keep the executor's precise instructions in the completed build's report. */
    public static ProblemRow fromReport(Object icon, String name, com.smartbuilder.watch.LeftItem item) {
        return new ProblemRow(icon, name, item.x(), item.y(), item.z(),
            words(item.code() + ": " + item.why()), item.todo());
    }
    public String coordinates() { return x==null ? "" : x+", "+y+", "+z; }
    public static String actionFor(String reason) {
        if(reason.contains("FLUID_ESCAPE")) return "Close the leak in the schematic, then plan again.";
        if(reason.contains("UNSAFE_REDSTONE")) return "Finish the missing blocks before powering this part.";
        if(reason.contains("SEAL_CONFIRM")) return "Review the outside seal cells, then Confirm seal.";
        if(reason.contains("MISSING_ITEM")) return "Collect these items or mark a stocked source chest.";
        if(reason.contains("DIMENSION_FLUID")) return "Place this fluid by hand where the dimension allows it.";
        if(reason.contains("CREATIVE") || reason.contains("no survival item")) return "Leave this block out, replace it, or place it in creative mode.";
        if(reason.contains("NO_FACE")) return "Add a safe support face or place this block by hand.";
        if(reason.contains("SERVER_REJECTED")) return "Check connection and server rules, then try again.";
        return "Check access and supports; fix this block, then plan again.";
    }
    public static String words(String reason) {
        if(reason.startsWith("FLUID_ESCAPE")) return "Fluid would flow into cells the schematic keeps dry.";
        int colon = reason.indexOf(':');
        String code = colon < 0 ? reason : reason.substring(0, colon);
        if (!code.matches("[A-Z][A-Z_0-9]*")) return reason;
        String label = switch (code) {
            case "UNSAFE_REDSTONE" -> "Unsafe redstone update";
            case "SEAL_CONFIRM" -> "Outside seal needs approval";
            case "MISSING_ITEM" -> "Missing materials";
            case "NO_FACE" -> "No face to click";
            case "NO_LOS" -> "Cannot see a face to click";
            case "NO_STAND" -> "No safe place to stand";
            case "ENCLOSED" -> "Block is sealed in";
            case "OCCUPIED" -> "Another block occupies this spot";
            case "CREATIVE_ONLY" -> "Creative-only block";
            case "DIMENSION_FLUID" -> "Fluid cannot be placed in this dimension";
            case "SERVER_REJECTED" -> "Server rejected the action";
            case "UNREACHABLE", "CLEAR_UNREACHABLE" -> "Cannot reach the block";
            case "PATH_BLOCKED" -> "Path is blocked";
            case "WRONG_BLOCK" -> "Wrong block in the way";
            case "ORIENTATION_IMPOSSIBLE" -> "Cannot place in this direction";
            case "LEFT_LYING" -> "Dropped scaffold item";
            case "SCAFFOLD_LEFT" -> "Temporary block still here";
            case "PIT_OPEN" -> "Hole still open";
            case "TERRAIN_LEFT" -> "Terrain needs restoring";
            default -> {
                String words = code.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
                yield Character.toUpperCase(words.charAt(0)) + words.substring(1);
            }
        };
        return label + (colon < 0 ? "" : reason.substring(colon));
    }
}
