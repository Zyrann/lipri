package com.smartbuilder.command;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * A block id typed in a {@code /sb} command ({@code cobblestone} or {@code minecraft:cobblestone}). It is the game's identifier syntax
 * ({@code Identifier.fromCommandInput}, what {@code IdentifierArgumentType} reads), with ONE difference: the bare words {@code remove}, {@code list} and {@code clear} are
 * not block ids here. {@code /sb replace remove <from>} / {@code list} / {@code clear} are words of the command, and without this the tree has the same input both as
 * a word and as an identifier - which Brigadier resolves in favour of the word (so nothing ever went wrong), but Fabric API's client commands report it as an
 * "ambiguity" in the game log every time a world is joined. No block of the game has any of those three ids, so nothing is lost.
 */
final class BlockIdArgument implements ArgumentType<Identifier> {
    private static final Set<String> COMMAND_WORDS = Set.of("remove", "list", "clear");
    private static final SimpleCommandExceptionType WORD = new SimpleCommandExceptionType(Text.literal("That is a word of the command, not a block id"));

    static BlockIdArgument block() {
        return new BlockIdArgument();
    }

    @Override
    public Identifier parse(StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();
        Identifier id = Identifier.fromCommandInput(reader);
        String typed = reader.getString().substring(start, reader.getCursor());
        if (COMMAND_WORDS.contains(typed)) {
            reader.setCursor(start);
            throw WORD.createWithContext(reader);
        }
        return id;
    }

    @Override
    public Collection<String> getExamples() {
        return List.of("cobblestone", "minecraft:stone");
    }
}
