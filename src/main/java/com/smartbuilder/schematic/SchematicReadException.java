package com.smartbuilder.schematic;

/** The schematic could not be read; the message is plain English meant to be shown to the player as is. */
public final class SchematicReadException extends Exception {
    public SchematicReadException(String message) {
        super(message);
    }
}
