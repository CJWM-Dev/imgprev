package io.github.cjwmdev.imgprev.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.cjwmdev.imgprev.site.LinkConverter;
import io.github.cjwmdev.imgprev.token.TokenCodec;
import java.util.Optional;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * {@code /imglink [link]} swaps a supported image link (the clipboard's, or one typed after the command) for a
 * token on the clipboard; {@code /imglink chat [link]} puts it in the chat box instead.
 */
public final class ImgLinkCommand {
    /** The most the chat box holds. */
    private static final int CHAT_LENGTH = 256;

    private ImgLinkCommand() {}

    public static void register(CommandDispatcher<FabricClientCommandSource> d, CommandBuildContext ctx) {
        d.register(ClientCommands.literal("imglink")
            .requires(FabricClientCommandSource::attended)   // server text components can't run it unprompted
            .executes(c -> run(c.getSource(), null, false))
            .then(ClientCommands.literal("chat")
                .executes(c -> run(c.getSource(), null, true))
                .then(ClientCommands.argument("link", StringArgumentType.greedyString())
                    .executes(c -> run(c.getSource(), StringArgumentType.getString(c, "link"), true))))
            .then(ClientCommands.argument("link", StringArgumentType.greedyString())
                .executes(c -> run(c.getSource(), StringArgumentType.getString(c, "link"), false))));
    }

    /** {@code typed == null} reads the clipboard. */
    private static int run(FabricClientCommandSource src, @Nullable String typed, boolean openChat) {
        return toToken(src, typed, t -> deliver(src, t, openChat));
    }

    /**
     * The clipboard's link ({@code typed == null}) or the typed one as a token, handed to {@code then} at once or after
     * a page lookup. Problems are shown in chat; returns 0 if it failed straight away.
     */
    static int toToken(FabricClientCommandSource src, @Nullable String typed, Consumer<String> then) {
        Minecraft mc = src.getClient();
        String link = (typed == null ? mc.keyboardHandler.getClipboard() : typed).strip();   // "" when empty or not text
        Optional<String> token = TokenCodec.encode(link);
        if (token.isPresent()) {
            then.accept(token.get());
            return 1;
        }
        if (!LinkConverter.needsLookup(link)) {
            src.sendError(Component.literal(typed == null ? "Clipboard isn't a supported image link." : "That isn't a supported image link."));
            return 0;
        }
        if (!LinkConverter.canLookUp(link)) {
            src.sendError(Component.literal(LinkConverter.KLIPY_PAGE_LINK));
            return 0;
        }
        src.sendFeedback(Component.literal("Looking up the image…"));
        LinkConverter.convert(link).whenComplete((t, err) -> mc.execute(() -> {
            if (err != null) src.sendError(Component.literal(LinkConverter.describe(err)));
            else then.accept(t);
        }));
        return 1;
    }

    private static void deliver(FabricClientCommandSource src, String token, boolean openChat) {
        if (openChat) offerInChat(src, token);
        else copy(src, token);
    }

    private static void copy(FabricClientCommandSource src, String token) {
        src.getClient().keyboardHandler.setClipboard(token);
        src.sendFeedback(Component.literal("Image token copied: " + token));
    }

    /** {@link #putInChat} for a command just typed, saying so if the token had to be copied instead. */
    static void offerInChat(FabricClientCommandSource src, String token) {
        Minecraft mc = src.getClient();
        // Typed commands run inside the ChatScreen's key handler, which closes the screen afterwards.
        // schedule() always queues; execute() would run at once unless the key arrived inside a task (docs/VERIFIED.md §5).
        mc.schedule(() -> { if (!putInChat(mc, token)) copy(src, token); });
    }

    /**
     * Puts {@code token} in the chat box: into the one that's open, keeping what's typed there, or a new one. Returns
     * false, changing nothing, if there's no room for all of it, another screen is open, or the player has left the
     * game (a chat screen needs a player), which can happen while an upload or lookup runs.
     */
    static boolean putInChat(Minecraft mc, String token) {
        if (mc.gui.screen() instanceof ChatScreen chat) {
            for (GuiEventListener w : chat.children()) {
                if (w instanceof EditBox box && box.getValue().length() + token.length() > CHAT_LENGTH) return false;   // it would be cut short
            }
            chat.insertText(token, false);
            return true;
        }
        if (mc.gui.screen() != null || mc.player == null) return false;
        mc.gui.setScreen(new ChatScreen(token, false));
        return true;
    }
}
