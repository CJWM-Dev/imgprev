package io.github.cjwmdev.imgprev.gametest;

import static io.github.cjwmdev.imgprev.gametest.GameTests.assertEquals;
import static io.github.cjwmdev.imgprev.gametest.GameTests.chatInput;
import static io.github.cjwmdev.imgprev.gametest.GameTests.lastChat;
import static io.github.cjwmdev.imgprev.gametest.GameTests.recentChat;
import static io.github.cjwmdev.imgprev.gametest.GameTests.typeInChat;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.cjwmdev.imgprev.site.LinkConverter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

/** Messages held back for a page lookup: where they go once it finishes. The test answers the lookups, so nothing is downloaded. */
public final class HeldMessagesClientGameTest implements FabricClientGameTest {
    static final String PAGE = "https://postimg.cc/";
    static final String LOOKING = "Looking up the image before sending…", PRESS_UP = "Press Up in chat to get it back.";
    static final String FAILED = "Message not sent: Couldn't look up the Postimages image";
    static final String LEFT = "Message not sent: you left the server while its image was being looked up";

    /** Lookups by page id, unanswered until the test completes them. */
    private final Map<String, CompletableFuture<byte[]>> pages = new ConcurrentHashMap<>();

    @Override public void runTest(ClientGameTestContext ctx) {
        LinkConverter.useTestPages(page -> lookup(page.getPath().substring(1)));
        try (GameTests.Restore config = GameTests.keepConfig(ctx)) {
            try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
                sp.getConnection().waitForChunksRender();
                typeInChat(ctx, "/imgprev autoconvert on");
                sentInTheOrderTyped(ctx);
                commandsStayCommands(ctx);
                failureKeepsTheOpenScreen(ctx);
                failureReopensChat(ctx);
                typeInChat(ctx, "secret " + PAGE + "nextWorld");
            }
            try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
                sp.getConnection().waitForChunksRender();
                neverSentInTheNextWorld(ctx);
                typeInChat(ctx, "/msg Player0 " + PAGE + "titleScreen");
            }
            nothingOpensOnTheTitleScreen(ctx);
        } finally {
            LinkConverter.useTestPages(null);
        }
    }

    private void sentInTheOrderTyped(ClientGameTestContext ctx) {
        typeInChat(ctx, "one " + PAGE + "first1");
        typeInChat(ctx, "two " + PAGE + "second2");
        find("second2");
        ctx.waitTicks(10);
        assertEquals(List.of(LOOKING, LOOKING), recentChat(ctx, 2), "the second waits for the first");
        find("first1");
        ctx.waitFor(mc -> lastChat(mc).startsWith("<Player0> two"));
        assertEquals(List.of("<Player0> two [⧈ Image]", "<Player0> one [⧈ Image]"), recentChat(ctx, 2), "newest first");
    }

    private void commandsStayCommands(ClientGameTestContext ctx) {
        typeInChat(ctx, "/msg Player0 see " + PAGE + "command");
        find("command");
        ctx.waitFor(mc -> lastChat(mc).contains("whispers"));
        assertEquals("Player0 whispers to you: see [⧈ Image]", lastChat(ctx), "sent as a command");
    }

    private void failureKeepsTheOpenScreen(ClientGameTestContext ctx) {
        String text = "bag " + PAGE + "inventory";
        typeInChat(ctx, text);
        ctx.setScreen(() -> new InventoryScreen(Minecraft.getInstance().player));
        fail("inventory");
        ctx.waitFor(mc -> !lastChat(mc).equals(LOOKING));
        ctx.waitTicks(5);
        assertEquals(InventoryScreen.class, screen(ctx), "still open");
        assertEquals(List.of(PRESS_UP, FAILED), recentChat(ctx, 2), "says why, and where the text is");
        assertEquals(text, lastTyped(ctx), "in the chat history");
        ctx.setScreen(() -> null);
    }

    private void failureReopensChat(ClientGameTestContext ctx) {
        String text = "again " + PAGE + "reopen";
        typeInChat(ctx, text);
        fail("reopen");
        ctx.waitForScreen(ChatScreen.class);
        assertEquals(text, chatInput(ctx), "text restored for editing");
        assertEquals(FAILED, lastChat(ctx), "says why");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
    }

    private void neverSentInTheNextWorld(ClientGameTestContext ctx) {
        find("nextWorld");
        ctx.waitTicks(20);   // time for it to be sent and echoed, if it were going to be
        assertEquals(List.of(PRESS_UP, LEFT), recentChat(ctx, 10), "the only lines in the new world's chat");
        assertEquals("secret " + PAGE + "nextWorld", lastTyped(ctx), "in the chat history");
        assertEquals(null, screen(ctx), "one Enter mustn't send it here");
    }

    private void nothingOpensOnTheTitleScreen(ClientGameTestContext ctx) {
        ctx.waitForScreen(TitleScreen.class);
        fail("titleScreen");
        ctx.waitTicks(10);
        assertEquals(TitleScreen.class, screen(ctx), "nothing opened");
        assertEquals(List.of(PRESS_UP, LEFT), recentChat(ctx, 2), "says why");
    }

    private CompletableFuture<byte[]> lookup(String id) { return pages.computeIfAbsent(id, i -> new CompletableFuture<>()); }

    private void find(String id) {
        lookup(id).complete("<meta property=\"og:image\" content=\"https://i.postimg.cc/8zXVwKmm/01.png\" />".getBytes(StandardCharsets.UTF_8));
    }

    private void fail(String id) { lookup(id).completeExceptionally(new IOException("no answer")); }

    private static Class<?> screen(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> mc.gui.screen() == null ? null : mc.gui.screen().getClass());
    }

    private static String lastTyped(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> mc.gui.hud.getChat().getRecentChat().peekLast());
    }
}
