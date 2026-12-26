package io.github.cjwmdev.imgprev.gametest;

import static io.github.cjwmdev.imgprev.gametest.GameTests.GIF;
import static io.github.cjwmdev.imgprev.gametest.GameTests.assertEquals;
import static io.github.cjwmdev.imgprev.gametest.GameTests.awaitLoaded;
import static io.github.cjwmdev.imgprev.gametest.GameTests.hover;
import static io.github.cjwmdev.imgprev.gametest.GameTests.lastChat;
import static io.github.cjwmdev.imgprev.gametest.GameTests.live;
import static io.github.cjwmdev.imgprev.gametest.GameTests.typeInChat;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.cjwmdev.imgprev.ImgPrevClient;
import io.github.cjwmdev.imgprev.config.ConfigScreen;
import io.github.cjwmdev.imgprev.config.ImgPrevConfig;
import io.github.cjwmdev.imgprev.image.FrameDecoder;
import io.github.cjwmdev.imgprev.image.ImageCache;
import io.github.cjwmdev.imgprev.token.TokenCodec;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.ChatScreen;

/** The preview scale setting: the slider on the settings screen, /imgprev scale, and previews drawn bigger or smaller. */
public final class ScaleClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext ctx) {
        try (TestSingleplayerContext sp = ctx.worldBuilder().create(); GameTests.Restore config = GameTests.keepConfig(ctx)) {
            sp.getConnection().waitForChunksRender();

            typeInChat(ctx, "/imgprev scale 150");
            assertEquals("Previews are now drawn at 150%", lastChat(ctx), "scale feedback");
            assertEquals(150, ImgPrevConfig.load().previewScalePercent, "scale saved to disk");
            typeInChat(ctx, "/imgprev scale 100");

            // The settings screen, with the scale slider at a non-default value.
            ctx.runOnClient(mc -> ImgPrevClient.CONFIG.previewScalePercent = 150);
            ctx.setScreen(() -> ConfigScreen.create(null));
            ctx.waitTicks(2);
            ctx.takeScreenshot("settings-scale-150");
            ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
            ctx.runOnClient(mc -> ImgPrevClient.CONFIG.previewScalePercent = 100);

            if (live()) {
                ctx.runOnClient(mc -> ImgPrevClient.CONFIG.maxDrawPx = 64);   // small enough that 200% still fits this window
                String key = TokenCodec.decode(GIF).orElseThrow().key();
                for (int percent : new int[] {50, 100, 200}) {
                    ctx.runOnClient(mc -> ImgPrevClient.CONFIG.previewScalePercent = percent);
                    ctx.setScreen(() -> new ChatScreen("", false));
                    hover(ctx, "scale " + percent + ": ", GIF, "probe-scale-" + percent);
                    awaitLoaded(ctx, GIF);
                    // A bigger box loads the GIF again for the new size, then swaps it in.
                    int side = 64 * percent / 100;
                    ctx.waitFor(mc -> {
                        ImageCache.Entry e = ImgPrevClient.CACHE.peek(key);
                        return e != null && e.texture() != null && e.texture().displayW() == FrameDecoder.fit(e.srcW(), e.srcH(), side, side)[0];
                    }, GameTests.LIVE_TIMEOUT);
                    ctx.waitTicks(2);
                    ctx.takeScreenshot("scale-" + percent);
                    ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
                }
            }
        }
    }
}
