package mc.xalitoria.menu.paper.command

import com.mojang.brigadier.StringReader
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import io.papermc.paper.command.brigadier.MessageComponentSerializer
import io.papermc.paper.command.brigadier.argument.CustomArgumentType
import net.kyori.adventure.text.Component

/**
 * The id of a menu: one word up to the next space, with the characters an id has and Brigadier's `word()` does not (`shop:food`,
 * `XaliCrates/menus:history`). The client is told it is a string, which is all it needs to show the argument.
 */
object MenuIdArgument : CustomArgumentType<String, String> {
    private val EMPTY = SimpleCommandExceptionType(MessageComponentSerializer.message().serialize(Component.text("Expected the name of a menu")))

    @Throws(CommandSyntaxException::class)
    override fun parse(reader: StringReader): String {
        val start = reader.cursor
        while (reader.canRead() && reader.peek() != ' ') reader.skip()
        if (reader.cursor == start) throw EMPTY.createWithContext(reader)
        return reader.string.substring(start, reader.cursor)
    }

    override fun getNativeType(): ArgumentType<String> = StringArgumentType.string()
}
