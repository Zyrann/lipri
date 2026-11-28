package com.smartbuilder.ui.model;

import com.smartbuilder.ui.core.Fmt;

/**
 * What the INFO HUD panel says (and the Dashboard's "what it is doing" rows): a headline and one detail, chosen from the state so that nothing is said twice.
 * The progress panel already shows the state word beside the time left; this one says what the builder is doing and why it is not. Plain words only: no class
 * names, no codes. No Minecraft imports: unit-tested.
 *
 * @param headline the first line (bold)
 * @param detail   under it (dim; wrapped to at most two lines by the drawing code); "" when there is nothing to add
 * @param problem  the detail is a problem the owner should look at (drawn in the normal text colour instead of the dim one)
 */
public record InfoText(String headline, String detail, boolean problem) {

    /** Words that stay capitalised in the middle of a sentence. */
    private static final String[] PROPER = {"Lipri", "SmartBuilder", "Litematica", "TNT", "Minecraft"};

    public static InfoText of(BuildView v) {
        String action = v.action();
        String note = v.note();
        switch (v.state()) {
            case RUNNING -> {
                if (v.problem() && !note.isEmpty()) return new InfoText(action.isEmpty() ? "Building" : action, note, true);
                // a wait ("waiting for ...") is a note, the phase is the quiet default
                return new InfoText(action.isEmpty() ? "Building" : action, !note.isEmpty() ? note : v.phase(), false);
            }
            case PLANNING -> {
                return new InfoText(action.isEmpty() ? "Planning the build" : action, note, false);
            }
            case PAUSED -> {
                // the reason is the headline ("Game menu open"); the state word "Paused" is the progress panel's, so it is not repeated; what it was doing is the detail
                String why = note.isEmpty() ? "Paused" : note;
                return new InfoText(why, action.isEmpty() ? "" : "Was: " + lowerFirst(action), false);
            }
            case FAILED -> {
                return new InfoText("Stopped", note, true);
            }
            case DONE -> {
                return new InfoText("Finished", Fmt.count(v.done(), false) + " of " + Fmt.count(v.total(), false) + " blocks right", false);
            }
            case READY -> {
                return new InfoText("Ready to build", "", false);
            }
            default -> {
                return new InfoText("", "", false);
            }
        }
    }

    /** "Placing Observer" -> "placing Observer": the first word of a sentence goes lower-case when the sentence continues another one. */
    public static String lowerFirst(String s) {
        if (s == null || s.isEmpty()) return "";
        for (String p : PROPER) if (s.startsWith(p)) return s;
        if (s.length() > 1 && Character.isUpperCase(s.charAt(1))) return s; // an acronym or an item written in capitals
        return Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
