package com.kasper.vcdistance.server;

import com.kasper.vcdistance.AdminCommands;
import com.kasper.vcdistance.AudioDistancePlugin;
import com.kasper.vcdistance.CommandReply;
import com.kasper.vcdistance.compat.Mc;
import com.kasper.vcdistance.compat.Txt;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * {@code /vcd} for Minecraft 26.4+ ({@link CommandPermissionLevels}, {@link StringArgument},
 * {@link SuggestionProviders#serverOnly}).
 */
public final class VcdCommand {

    /** What the version's server entrypoint provides. */
    public interface Server {
        void resendProfiles(MinecraftServer server);
    }

    private VcdCommand() {
    }

    /**
     * @param admin kept for the entrypoints; Minecraft 26.4+ validates permissions via
     *              {@link Commands#hasPermission} and checks per-node access in {@link ServerBridge}
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, Predicate<CommandSourceStack> admin, Server hooks) {
        dispatcher.register(Commands.literal(AdminCommands.NAME)
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .executes(ctx -> run(ctx, "", hooks))
                .then(Commands.argument("args", StringArgument.greedyString())
                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> suggest(server, ctx, builder, hooks)))
                        .executes(ctx -> run(ctx, StringArgument.getString(ctx, "args"), hooks))));
    }

    private static int run(CommandContext<CommandSourceStack> ctx, String args, Server hooks) {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = Mc.player(source);
        if (player != null) {
            // Commands like zone pos1 need where the admin stands right now
            AudioDistancePlugin.PLAYERS.update(ServerBridge.info(player));
        }
        CommandReply reply = AdminCommands.execute(args, AudioDistancePlugin.SERVER_SETTINGS, ServerBridge.context(source, hooks));
        for (CommandReply.Line line : reply.lines()) {
            Component text = ReplyComponents.of(line);
            Mc.success(source, text);
        }
        return 1;
    }

    private static CompletableFuture<Suggestions> suggest(MinecraftServer server,
            CommandContext<? extends SuggestionContext> ctx, SuggestionsBuilder builder, Server hooks) {
        String typed = builder.getRemaining();
        int lastSpace = typed.lastIndexOf(' ');
        SuggestionsBuilder word = builder.createOffset(builder.getStart() + lastSpace + 1);
        CommandSourceStack source = ctx.getSource().entity() instanceof ServerPlayer player
                ? player.createCommandSourceStack()
                : server.createCommandSourceStack();
        AdminCommands.Context context = ServerBridge.context(source, hooks);
        for (AdminCommands.Suggestion s : AdminCommands.suggestions(typed, AudioDistancePlugin.SERVER_SETTINGS, context)) {
            if (s.tooltip() == null) {
                word.suggest(s.text());
            } else {
                word.suggest(s.text(), Txt.literal(s.tooltip()));
            }
        }
        return word.buildFuture();
    }
}
