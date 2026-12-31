package art.arcane.wormholes.clientgametest;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.arguments.StringArgument;

/** The rest of a test command's line, as one argument. */
final class QaText {
    private QaText() {
    }

    static ArgumentType<String> rest() {
        return StringArgument.greedyString();
    }

    static String get(CommandContext<?> context, String name) {
        return StringArgument.getString(context, name);
    }
}
