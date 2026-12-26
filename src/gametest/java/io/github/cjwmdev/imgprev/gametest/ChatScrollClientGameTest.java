package io.github.cjwmdev.imgprev.gametest;

import static io.github.cjwmdev.imgprev.gametest.GameTests.IMG;
import static io.github.cjwmdev.imgprev.gametest.GameTests.assertEquals;
import static io.github.cjwmdev.imgprev.gametest.GameTests.assertTrue;
import static io.github.cjwmdev.imgprev.gametest.GameTests.hoverChatInsertion;
import static io.github.cjwmdev.imgprev.gametest.GameTests.system;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.cjwmdev.imgprev.ImgPrevClient;
import io.github.cjwmdev.imgprev.render.ChatImages;
import io.github.cjwmdev.imgprev.render.MediaViewerScreen;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/** Chat stays on the lines being read while messages arrive. Needs no network: rows are there whether or not the image loads. */
public final class ChatScrollClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext ctx) {
        try (TestSingleplayerContext sp = ctx.worldBuilder().create(); GameTests.Restore config = GameTests.keepConfig(ctx)) {
            sp.getConnection().waitForChunksRender();
            viewerReturnsToTheSameLines(ctx);
            anImageArrivingKeepsTheOldestLinesInView(ctx);
        }
    }

    /** Messages that arrive while an image is open full screen don't move chat from where it was. */
    private static void viewerReturnsToTheSameLines(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
        for (int i = 0; i < 20; i++) system(ctx, "older " + i);
        ctx.runOnClient(mc -> mc.gui.hud.getChat().addServerSystemMessage(
            Component.literal("image: ").append(Component.literal(IMG).setStyle(Style.EMPTY.withInsertion("probe-scroll")))));
        for (int i = 0; i < 20; i++) system(ctx, "newer " + i);

        ctx.setScreen(() -> new ChatScreen("", false));
        ctx.runOnClient(mc -> mc.gui.hud.getChat().scrollChat(15));
        ctx.waitTick();
        hoverChatInsertion(ctx, "probe-scroll");
        View before = view(ctx);
        assertEquals(15, before.scroll, "scrolled up");
        ViewerClientGameTest.doubleClick(ctx);
        assertTrue(ViewerClientGameTest.screen(ctx) instanceof MediaViewerScreen, "viewer open: " + ViewerClientGameTest.screen(ctx));

        for (int i = 0; i < 5; i++) system(ctx, "while the viewer is open " + i);
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitTicks(2);
        assertTrue(ViewerClientGameTest.screen(ctx) instanceof ChatScreen, "back in chat");
        View after = view(ctx);
        assertEquals(ChatImagesClientGameTest.text(before.bottom()), ChatImagesClientGameTest.text(after.bottom()), "line at the bottom of the view");
        assertTrue(before.bottom() == after.bottom(), "the very same line");
        assertEquals(20, after.scroll, "5 lines further from the newest");
        assertTrue((boolean) ctx.computeOnClient(mc -> GameTests.read(ChatComponent.class, "newMessageSinceScroll", mc.gui.hud.getChat())),
            "the scroll bar shows that messages arrived");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitTick();
    }

    /** An image's rows push old lines out of a full chat; the view mustn't be left scrolled past the end. */
    private static void anImageArrivingKeepsTheOldestLinesInView(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            ImgPrevClient.CONFIG.imagesInChat = true;
            ImgPrevClient.CONFIG.chatImageLines = 20;
            mc.gui.hud.getChat().clearMessages(false);
        });
        for (int i = 0; i < 100; i++) system(ctx, "line " + i);
        ctx.setScreen(() -> new ChatScreen("", false));
        ctx.runOnClient(mc -> mc.gui.hud.getChat().scrollChat(1000));
        View top = view(ctx);
        assertEquals(100, top.lines.size(), "chat is full");
        assertEquals(top.lines.size() - top.perPage, top.scroll, "scrolled to the oldest line");

        system(ctx, "image: " + IMG);
        ctx.waitTicks(2);
        View after = view(ctx);
        assertEquals(20L, after.lines.stream().filter(l -> l.content() instanceof ChatImages.Row).count(), "rows for the image");
        assertEquals(100, after.lines.size(), "still at vanilla's limit");
        assertTrue(after.scroll <= after.lines.size() - after.perPage,
            "a full page in view: scrolled " + after.scroll + " of " + after.lines.size() + " lines, " + after.perPage + " to a page");
        assertTrue(ChatImagesClientGameTest.text(after.lines.get(after.scroll)).startsWith("line "), "old messages in view");
        ctx.takeScreenshot("chat-scrolled-to-oldest");
        ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
        ctx.waitTick();
    }

    /** Chat's wrapped lines (newest first), how many are below the view, and how many fit in it. */
    private record View(List<GuiMessage.Line> lines, int scroll, int perPage) {
        GuiMessage.Line bottom() { return lines.get(scroll); }
    }

    private static View view(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            ChatComponent chat = mc.gui.hud.getChat();
            return new View(ChatImagesClientGameTest.lines(mc), (int) GameTests.read(ChatComponent.class, "chatScrollbarPos", chat), chat.getLinesPerPage());
        });
    }
}
