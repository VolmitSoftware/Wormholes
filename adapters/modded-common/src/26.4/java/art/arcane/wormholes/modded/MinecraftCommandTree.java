package art.arcane.wormholes.modded;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.RedirectModifier;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.serialization.MapCodec;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.suggestions.CustomSuggestion;
import net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.server.permissions.PermissionSet;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * Builds the command tree the server accepts. The server only accepts requirements that are permission-set checks, and
 * those see the source's permission set, not the player, so they cannot ask the permission providers or the runtime. A
 * node guarded by such a check declares it with {@link #gate}; {@link #install} copies the node with an open requirement
 * and moves the gate of it and its ancestors into the commands, redirects and suggestions below it. A source that fails
 * it gets the same unknown-command error it would get for a hidden node.
 */
public final class MinecraftCommandTree {
    private static final Predicate<CommandSourceStack> OPEN = Commands.literal("open").getRequirement();

    private MinecraftCommandTree() {
    }

    /** Completes the argument being typed for a command source. */
    @FunctionalInterface
    public interface Completer {
        CompletableFuture<Suggestions> complete(CommandSourceStack source, SuggestionsBuilder builder);
    }

    /**
     * A requirement that checks the whole command source. Only {@link #install} and {@link #usage} evaluate it; anything
     * else that tests it is refused.
     */
    public static PermissionProviderCheck<CommandSourceStack> gate(Predicate<CommandSourceStack> predicate) {
        return new PermissionProviderCheck<>(new Gate(predicate));
    }

    /** Whether {@code source} may use {@code node}, evaluating declared gates. */
    public static boolean permits(CommandNode<CommandSourceStack> node, CommandSourceStack source) {
        Predicate<CommandSourceStack> gate = gateOf(node.getRequirement());
        return gate == null ? node.canUse(source) : gate.test(source);
    }

    /** The usage lines of {@code node} that {@code source} may run, as {@link CommandDispatcher#getAllUsage} lists them. */
    public static List<String> usage(CommandDispatcher<CommandSourceStack> dispatcher, CommandNode<CommandSourceStack> node,
                                     CommandSourceStack source) {
        List<String> lines = new ArrayList<>();
        usage(dispatcher, node, source, "", lines);
        return lines;
    }

    private static void usage(CommandDispatcher<CommandSourceStack> dispatcher, CommandNode<CommandSourceStack> node,
                              CommandSourceStack source, String prefix, List<String> lines) {
        if (!permits(node, source)) {
            return;
        }
        if (node.getCommand() != null) {
            lines.add(prefix);
        }
        if (node.getRedirect() != null) {
            String redirect = node.getRedirect() == dispatcher.getRoot() ? "..." : "-> " + node.getRedirect().getUsageText();
            lines.add(prefix.isEmpty() ? node.getUsageText() + " " + redirect : prefix + " " + redirect);
            return;
        }
        for (CommandNode<CommandSourceStack> child : node.getChildren()) {
            usage(dispatcher, child, source, prefix.isEmpty() ? child.getUsageText() : prefix + " " + child.getUsageText(), lines);
        }
    }

    /** Suggestions computed on the server for the player typing, or for the console when no player is. */
    public static SuggestionProvider<CommandSourceStack> suggestions(Completer completer) {
        ServerOnlyCustomSuggestion suggestion = (MinecraftServer server, CommandContext<? extends SuggestionContext> context,
                                                 SuggestionsBuilder builder) -> completer.complete(source(server, context.getSource()), builder);
        return suggestion.toBrigadier();
    }

    /** Adds every command declared in {@code declared} to {@code target} in the form the server accepts. */
    public static void install(CommandDispatcher<CommandSourceStack> declared, CommandDispatcher<CommandSourceStack> target) {
        Map<CommandNode<CommandSourceStack>, CommandNode<CommandSourceStack>> converted = new IdentityHashMap<>();
        List<CommandNode<CommandSourceStack>> redirects = new ArrayList<>();
        for (CommandNode<CommandSourceStack> command : declared.getRoot().getChildren()) {
            if (command.getRedirect() == null) {
                target.getRoot().addChild(convert(command, null, converted));
            } else {
                redirects.add(command);
            }
        }
        for (CommandNode<CommandSourceStack> command : redirects) {
            target.getRoot().addChild(convert(command, null, converted));
        }
    }

    private static CommandNode<CommandSourceStack> convert(CommandNode<CommandSourceStack> node, Predicate<CommandSourceStack> inherited,
                                                           Map<CommandNode<CommandSourceStack>, CommandNode<CommandSourceStack>> converted) {
        Predicate<CommandSourceStack> requirement = node.getRequirement();
        Predicate<CommandSourceStack> own = gateOf(requirement);
        if (own == null && requirement != OPEN && !(requirement instanceof PermissionProviderCheck<?>)) {
            throw new IllegalStateException("Command node " + node.getName() + " has a requirement the server cannot convert");
        }
        Predicate<CommandSourceStack> gate = own == null ? inherited : inherited == null ? own : inherited.and(own);
        ArgumentBuilder<CommandSourceStack, ?> builder = node.createBuilder();
        if (own != null) {
            builder.requires(OPEN);
        }
        if (gate != null && node.getCommand() != null) {
            builder.executes(gated(gate, node.getCommand()));
        }
        if (node.getRedirect() != null) {
            CommandNode<CommandSourceStack> target = converted.get(node.getRedirect());
            if (target == null) {
                throw new IllegalStateException("Command /" + node.getName() + " redirects to a node outside its own tree");
            }
            builder.forward(target, gate == null ? node.getRedirectModifier() : gated(gate, node.getRedirectModifier()), node.isFork());
        }
        if (gate != null && node instanceof ArgumentCommandNode<CommandSourceStack, ?> argument && argument.getCustomSuggestions() != null) {
            ((RequiredArgumentBuilder<CommandSourceStack, ?>) builder).suggests(gated(gate, argument.getCustomSuggestions()));
        }
        for (CommandNode<CommandSourceStack> child : node.getChildren()) {
            builder.then(convert(child, gate, converted));
        }
        CommandNode<CommandSourceStack> result = builder.build();
        converted.put(node, result);
        return result;
    }

    private static Predicate<CommandSourceStack> gateOf(Predicate<CommandSourceStack> requirement) {
        return requirement instanceof PermissionProviderCheck<?> check && check.test() instanceof Gate gate ? gate.predicate() : null;
    }

    private static Command<CommandSourceStack> gated(Predicate<CommandSourceStack> gate, Command<CommandSourceStack> command) {
        return (CommandContext<CommandSourceStack> context) -> {
            refuse(gate, context.getSource());
            return command.run(context);
        };
    }

    private static RedirectModifier<CommandSourceStack> gated(Predicate<CommandSourceStack> gate, RedirectModifier<CommandSourceStack> modifier) {
        return (CommandContext<CommandSourceStack> context) -> {
            refuse(gate, context.getSource());
            if (modifier == null) {
                Collection<CommandSourceStack> sources = List.of(context.getSource());
                return sources;
            }
            return modifier.apply(context);
        };
    }

    private static SuggestionProvider<CommandSourceStack> gated(Predicate<CommandSourceStack> gate, SuggestionProvider<CommandSourceStack> provider) {
        if (!(CustomSuggestion.unwrapOrThrow(provider) instanceof ServerOnlyCustomSuggestion suggestion)) {
            return provider;
        }
        ServerOnlyCustomSuggestion guarded = (MinecraftServer server, CommandContext<? extends SuggestionContext> context, SuggestionsBuilder builder) ->
            gate.test(source(server, context.getSource())) ? suggestion.generate(server, context, builder) : builder.buildFuture();
        return guarded.toBrigadier();
    }

    private static void refuse(Predicate<CommandSourceStack> gate, CommandSourceStack source) throws CommandSyntaxException {
        if (!gate.test(source)) {
            throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand().create();
        }
    }

    private static CommandSourceStack source(MinecraftServer server, SuggestionContext context) {
        return context.entity() instanceof ServerPlayer player ? player.createCommandSourceStack() : server.createCommandSourceStack();
    }

    private record Gate(Predicate<CommandSourceStack> predicate) implements PermissionCheck {
        @Override
        public boolean check(PermissionSet permissions) {
            return false;
        }

        @Override
        public MapCodec<Gate> codec() {
            throw new UnsupportedOperationException("A command gate exists only in the declared tree and is never serialized");
        }
    }
}
