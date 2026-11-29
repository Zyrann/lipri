package com.lirpri.dev;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;

/**
 * DEV ONLY. Types a command the way the player does: {@code Typed.dispatch("lipri start")} is the same as writing {@code /lipri start} in the chat. The line goes through
 * {@code ClientPlayNetworkHandler.sendChatCommand}, which is exactly where the chat screen sends it and where Fabric API's client commands intercept it (a
 * {@code /lipri} line is handled on the client and never leaves it). The handler runs at once, before this returns.
 *
 * <p>It is declared to throw {@link CommandSyntaxException} only because the harness always called its command function that way (a wrong line is reported in the chat
 * and the log by Fabric API, not thrown).
 */
final class Typed {
    private Typed() {
    }

    static void dispatch(String command) throws CommandSyntaxException {
        ClientPlayNetworkHandler handler = MinecraftClient.getInstance().getNetworkHandler();
        if (handler == null) throw new IllegalStateException("not in a world: cannot type '" + command + "'");
        handler.sendChatCommand(command);
    }
}
