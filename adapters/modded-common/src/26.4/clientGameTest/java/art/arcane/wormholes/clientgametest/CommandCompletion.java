package art.arcane.wormholes.clientgametest;

import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.ServerPlayerSuggestionContext;
import net.minecraft.server.level.ServerPlayer;

import java.util.concurrent.CompletableFuture;

/** Tab completion as the client computes it from the tree it received, and as the server computes it for the same player. */
final class CommandCompletion {
    private CommandCompletion() {
    }

    /** Client thread: completes {@code input} against the command tree the server sent. */
    static CompletableFuture<Suggestions> client(Minecraft minecraft, String input) {
        ClientPacketListener connection = minecraft.getConnection();
        return connection.commandSuggestions().parse(input, connection.getSuggestionsProvider()).computeSuggestions();
    }

    /** Client thread: the node the client tree holds at {@code path}, or null. */
    static CommandNode<?> clientNode(Minecraft minecraft, String... path) {
        ClientPacketListener connection = minecraft.getConnection();
        CommandNode<?> node = connection.commandSuggestions().parse("", connection.getSuggestionsProvider()).parseResults().getContext().getRootNode();
        for (String name : path) {
            node = node == null ? null : node.getChild(name);
        }
        return node;
    }

    /** Server thread: completes {@code input} for {@code player} against the server's registered tree. */
    static CompletableFuture<Suggestions> server(ServerPlayer player, String input) {
        return player.level().getServer().getCommands().suggestionBox().parse(input, new ServerPlayerSuggestionContext(player)).computeSuggestions();
    }
}
