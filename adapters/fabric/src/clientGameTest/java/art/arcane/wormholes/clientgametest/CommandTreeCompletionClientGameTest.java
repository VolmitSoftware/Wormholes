package art.arcane.wormholes.clientgametest;

import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;

/**
 * The player-facing command tree on a real client: the roots arrive, and tab completion computed by the client from the tree it received
 * matches what the server computes for the same player, including arguments whose suggestions the client has to ask the server for.
 */
public final class CommandTreeCompletionClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("WormholesClientGameTest");
    private static final int TREE_TIMEOUT_TICKS = 200;
    private static final int SUGGESTION_TIMEOUT_TICKS = 100;
    private static final List<String> ROOTS = List.of("wormholes", "wh", "wormhole");
    private static final Set<String> CLIENT_VIEW = Set.of("on", "off", "reset", "status");

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext singleplayer = context.worldBuilder().adjustSettings(settings -> settings.setAllowCommands(true)).create()) {
            FabricConnection.of(singleplayer).waitForChunksRender();
            context.waitFor(minecraft -> ROOTS.stream().allMatch(root -> CommandCompletion.clientNode(minecraft, root) != null), TREE_TIMEOUT_TICKS);
            String player = singleplayer.getServer().computeOnServer(server -> server.getPlayerList().getPlayers().getFirst().getGameProfile().name());

            Set<String> clientChildren = context.computeOnClient(minecraft -> names(CommandCompletion.clientNode(minecraft, "wormholes")));
            Set<String> root = compare(context, singleplayer, "wormholes ");
            SeamlessScenario.assertTrue(root.equals(clientChildren),
                "root completion " + root + " differs from the subcommands the client tree holds " + clientChildren);
            SeamlessScenario.assertTrue(root.containsAll(Set.of("clientview", "status", "reload")), "root completion lacks core subcommands: " + root);
            SeamlessScenario.assertTrue(compare(context, singleplayer, "wh ").equals(root), "/wh does not complete like /wormholes");
            SeamlessScenario.assertTrue(compare(context, singleplayer, "wormhole ").equals(root), "/wormhole does not complete like /wormholes");
            Set<String> partial = compare(context, singleplayer, "wormholes cl");
            SeamlessScenario.assertTrue(!partial.isEmpty() && partial.stream().allMatch(name -> name.startsWith("cl")) && partial.contains("clientview"),
                "partial completion is wrong: " + partial);
            Set<String> clientView = compare(context, singleplayer, "wormholes clientview ");
            SeamlessScenario.assertTrue(clientView.equals(CLIENT_VIEW), "client view subcommands differ: " + clientView);
            Set<String> reset = compare(context, singleplayer, "wh clientview reset ");
            SeamlessScenario.assertTrue(reset.contains(player), "server-asked player suggestions lack " + player + ": " + reset);
            LOGGER.info("WORMHOLES_COMMAND_COMPLETION_PASS root={} clientview={} reset={}", root, clientView, reset);
        }
    }

    private static Set<String> compare(ClientGameTestContext context, TestSingleplayerContext singleplayer, String input) {
        CompletableFuture<Suggestions> server = singleplayer.getServer().computeOnServer(minecraft -> {
            ServerPlayer player = minecraft.getPlayerList().getPlayers().getFirst();
            return CommandCompletion.server(player, input);
        });
        CompletableFuture<Suggestions> client = context.computeOnClient(minecraft -> CommandCompletion.client(minecraft, input));
        context.waitFor(minecraft -> server.isDone() && client.isDone(), SUGGESTION_TIMEOUT_TICKS);
        Set<String> expected = texts(server.join());
        Set<String> actual = texts(client.join());
        LOGGER.info("[command-completion] '{}' server {} client {}", input, expected, actual);
        SeamlessScenario.assertTrue(!expected.isEmpty(), "the server completes nothing for '" + input + "'");
        SeamlessScenario.assertTrue(expected.equals(actual), "client completion for '" + input + "' is " + actual + ", the server's is " + expected);
        return actual;
    }

    private static Set<String> texts(Suggestions suggestions) {
        Set<String> texts = new TreeSet<>();
        for (Suggestion suggestion : suggestions.getList()) {
            texts.add(suggestion.getText());
        }
        return texts;
    }

    private static Set<String> names(CommandNode<?> node) {
        Set<String> names = new TreeSet<>();
        if (node != null) {
            List<CommandNode<?>> children = new ArrayList<>(node.getChildren());
            for (CommandNode<?> child : children) {
                names.add(child.getName());
            }
        }
        return names;
    }
}
