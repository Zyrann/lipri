package com.smartbuilder.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.smartbuilder.ui.Chat;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.MinecraftClient;

import java.util.Locale;

/**
 * What every {@code /sb} command handler needs: the game, the three kinds of reply line, and the Brigadier helpers (MIGRATION.md section 2.2; it replaced what Meteor's
 * {@code Command} base class gave). A reply is written to the chat whatever the setting "chat-messages" says: somebody typed the command and asked.
 */
abstract class CommandOut {
    /** Brigadier's "it worked" result. */
    static final int SINGLE_SUCCESS = com.mojang.brigadier.Command.SINGLE_SUCCESS;

    protected final MinecraftClient mc = MinecraftClient.getInstance();

    /** A literal word of the command tree on the CLIENT command source (Fabric API {@code fabric-command-api-v2}). */
    static LiteralArgumentBuilder<FabricClientCommandSource> literal(String name) {
        return ClientCommandManager.literal(name);
    }

    protected void info(String format, Object... args) {
        Chat.always(Chat.Level.INFO, text(format, args));
    }

    protected void warning(String format, Object... args) {
        Chat.always(Chat.Level.WARNING, text(format, args));
    }

    protected void error(String format, Object... args) {
        Chat.always(Chat.Level.ERROR, text(format, args));
    }

    private static String text(String format, Object[] args) {
        try {
            return args == null || args.length == 0 ? format : String.format(Locale.ROOT, format, args);
        } catch (java.util.IllegalFormatException e) {
            return format;
        }
    }
}
