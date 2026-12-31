package art.arcane.wormholes.clientgametest;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;

/** The rest of a test command's line, as one argument. */
final class QaText {
    private QaText() {
    }

    static ArgumentType<String> rest() {
        return StringArgumentType.greedyString();
    }

    static String get(CommandContext<?> context, String name) {
        return StringArgumentType.getString(context, name);
    }
}
