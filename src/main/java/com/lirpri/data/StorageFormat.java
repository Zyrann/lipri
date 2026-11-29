package com.lirpri.data;

public final class StorageFormat {
    public static final String ID = "lirpri";

    private StorageFormat() {
    }

    /** An explicit import source, limited to a single Fabric mod identifier. */
    public static String previousId() {
        String value = System.getProperty("lirpri.previousId", "");
        return !ID.equals(value) && value.matches("[a-z][a-z0-9_-]{1,63}") ? value : "";
    }

    public static boolean accepts(String format, Object stored) {
        if (format.equals(stored)) return true;

        String previous = previousId();
        return !previous.isEmpty() && (previous + format.substring(ID.length())).equals(stored);
    }
}
