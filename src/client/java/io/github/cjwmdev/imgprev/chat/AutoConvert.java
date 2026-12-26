package io.github.cjwmdev.imgprev.chat;

import io.github.cjwmdev.imgprev.ImgPrevClient;
import io.github.cjwmdev.imgprev.site.LinkConverter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * Optional ({@code autoConvertLinks}): image links in outgoing chat, and in chat-like commands such as Hypixel's
 * {@code /pc}, become tokens as the message is sent. Messages with page links to look up are held back and re-sent once
 * converted, in the order they were typed; anything that can't be sent is given back with the reason. Separately optional
 * ({@code savedNameShortcuts}): {@code :name:} of a saved image becomes its token in the same messages.
 */
public final class AutoConvert {
    /** The server refuses chat messages and commands longer than this. */
    static final int MAX_LENGTH = 256;
    /** Done once every message held so far has been handed over; never fails. Render thread. */
    private static CompletableFuture<Void> lastHeld = CompletableFuture.completedFuture(null);

    private AutoConvert() {}

    public static void register() {
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> !enabled() || allow(message, false));
        ClientSendMessageEvents.MODIFY_CHAT.register(message -> enabled() ? convertNow(message) : message);
        ClientSendMessageEvents.ALLOW_COMMAND.register(command -> !appliesTo(command) || allow(command, true));
        ClientSendMessageEvents.MODIFY_COMMAND.register(command -> appliesTo(command) ? convertNow(command) : command);
    }

    static boolean links() { return ImgPrevClient.CONFIG.autoConvertLinks; }
    static boolean names() { return ImgPrevClient.CONFIG.savedNameShortcuts; }
    static boolean enabled() { return links() || names(); }

    /** Saved names first, then links that convert without a lookup; tokens contain no links, so the order is safe. */
    static String convertNow(String text) {
        String out = names() ? ImgPrevClient.SAVED.expand(text) : text;
        return links() ? LinkConverter.convertNow(out) : out;
    }

    static boolean appliesTo(String command) { return enabled() && appliesTo(command, ImgPrevClient.CONFIG.autoConvertCommands); }

    /** Whether {@code command} (without its slash) starts with one of {@code chatCommands}. */
    static boolean appliesTo(String command, List<String> chatCommands) {
        return chatCommands.contains(command.split(" ", 2)[0].toLowerCase(Locale.ROOT));
    }

    /** What the server counts: a command's slash is part of its length. */
    static int sentLength(String converted, boolean command) { return converted.length() + (command ? 1 : 0); }

    /** Over the limit because of what was converted; a message with nothing to convert is never ImgPrev's to stop. */
    static boolean tooLong(String converted, String original, boolean command) {
        return sentLength(converted, command) > MAX_LENGTH && !converted.equals(original);
    }

    /** True to send now (MODIFY_* then converts); false holds the message back. */
    private static boolean allow(String text, boolean command) {
        List<String> lookups = links() ? LinkConverter.lookupsIn(text) : List.of();
        if (lookups.isEmpty()) return fits(convertNow(text), text, command);
        if (!lookups.stream().allMatch(LinkConverter::canLookUp)) {
            refuse(text, command, LinkConverter.KLIPY_PAGE_LINK, true);
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener server = mc.getConnection();
        mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Looking up the image before sending…").withStyle(ChatFormatting.GRAY));
        // schedule() rather than execute(), which can run ahead of messages already queued.
        lastHeld = inOrder(lastHeld, LinkConverter.convertAll(names() ? ImgPrevClient.SAVED.expand(text) : text),
            (out, err) -> mc.schedule(() -> release(text, command, server, out, err)));
        return false;
    }

    /** Hands {@code lookup}'s outcome to {@code then} once {@code previous} has been handed over, however soon it finishes. */
    static CompletableFuture<Void> inOrder(CompletableFuture<Void> previous, CompletableFuture<String> lookup,
                                           BiConsumer<@Nullable String, @Nullable Throwable> then) {
        return previous.thenCompose(done -> lookup.handle((out, err) -> {
            then.accept(out, err);
            return null;
        }));
    }

    /** Sends a held message, but only to the server it was typed on: by now the player may have left or joined another. */
    private static void release(String text, boolean command, @Nullable ClientPacketListener server, @Nullable String out, @Nullable Throwable err) {
        ClientPacketListener now = Minecraft.getInstance().getConnection();
        if (now == null || now != server) refuse(text, command, "you left the server while its image was being looked up", false);
        else if (err != null) refuse(text, command, LinkConverter.describe(err), true);
        else if (fits(out, text, command)) {
            // Re-sending goes through these events again; the links are tokens by now, so it passes straight through.
            if (command) now.sendCommand(out);
            else now.sendChat(out);
        }
    }

    private static boolean fits(String converted, String original, boolean command) {
        if (!tooLong(converted, original, command)) return true;
        refuse(original, command, "too long once converted (" + sentLength(converted, command) + "/" + MAX_LENGTH + ")", true);
        return false;
    }

    /**
     * Says why the message wasn't sent and gives it back: in the chat box if {@code reopen} and no other screen is open
     * by then, otherwise in the chat history, so nothing the player is doing is interrupted.
     */
    private static void refuse(String text, boolean command, String why, boolean reopen) {
        Minecraft mc = Minecraft.getInstance();
        String typed = command ? "/" + text : text;
        mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Message not sent: " + why).withStyle(ChatFormatting.RED));
        mc.schedule(() -> {   // the chat screen it was typed in closes first
            if (reopen && mc.player != null && mc.gui.screen() == null) {
                mc.gui.setScreen(new ChatScreen(typed, false));
                return;
            }
            mc.gui.hud.getChat().addRecentChat(typed);
            mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Press Up in chat to get it back.").withStyle(ChatFormatting.GRAY));
        });
    }
}
