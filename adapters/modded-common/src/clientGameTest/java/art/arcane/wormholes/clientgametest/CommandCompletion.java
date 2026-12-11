package art.arcane.wormholes.clientgametest;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.util.concurrent.CompletableFuture;

/** Tab completion as the client computes it from the tree it received, and as the server computes it for the same player. */
final class CommandCompletion {
    private CommandCompletion() {
    }

    /** Client thread: completes {@code input} against the command tree the server sent. */
    static CompletableFuture<Suggestions> client(Minecraft minecraft, String input) {
        ClientPacketListener connection = minecraft.getConnection();
        CommandDispatcher<ClientSuggestionProvider> commands = connection.getCommands();
        return commands.getCompletionSuggestions(commands.parse(input, connection.getSuggestionsProvider()));
    }

    /** Client thread: the node the client tree holds at {@code path}, or null. */
    static CommandNode<?> clientNode(Minecraft minecraft, String... path) {
        CommandNode<ClientSuggestionProvider> node = minecraft.getConnection().getCommands().getRoot();
        for (String name : path) {
            node = node == null ? null : node.getChild(name);
        }
        return node;
    }

    /** Server thread: completes {@code input} for {@code player} against the server's registered tree. */
    static CompletableFuture<Suggestions> server(ServerPlayer player, String input) {
        CommandDispatcher<CommandSourceStack> commands = player.level().getServer().getCommands().getDispatcher();
        return commands.getCompletionSuggestions(commands.parse(input, player.createCommandSourceStack()));
    }
}
