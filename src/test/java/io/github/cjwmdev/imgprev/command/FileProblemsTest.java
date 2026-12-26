package io.github.cjwmdev.imgprev.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import io.github.cjwmdev.imgprev.ImgPrevClient;
import io.github.cjwmdev.imgprev.config.ImgPrevConfig;
import io.github.cjwmdev.imgprev.saved.SavedImages;
import io.github.cjwmdev.imgprev.token.TokenCodec;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What the commands say when a config file can't be read or written. */
class FileProblemsTest {
    static final String IMGUR = "https://i.imgur.com/AbC12xY.png", TOKEN = TokenCodec.encode(IMGUR).orElseThrow();

    @TempDir Path dir;
    final CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
    /** The last message, after "sendFeedback: " or "sendError: ". */
    String said;
    final FabricClientCommandSource source = (FabricClientCommandSource) Proxy.newProxyInstance(getClass().getClassLoader(),
        new Class<?>[] {FabricClientCommandSource.class}, (p, m, args) -> switch (m.getName()) {
            case "sendFeedback", "sendError" -> { said = m.getName() + ": " + ((Component) args[0]).getString(); yield null; }
            case "attended" -> true;
            default -> throw new UnsupportedOperationException(m.getName());
        });

    @BeforeEach void setUp() throws Exception {
        Field configDir = FabricLoader.getInstance().getClass().getDeclaredField("configDir");   // no game has set it here
        configDir.setAccessible(true);
        configDir.set(FabricLoader.getInstance(), dir);
        ImgPrevClient.CONFIG = ImgPrevConfig.load();
        ImgPrevClient.SAVED = SavedImages.load();
        ImgCommand.register(dispatcher, null);
    }

    @Test void savingSaysWhenItIsNotOnDisk() throws Exception {
        Path inTheWay = Files.createDirectory(dir.resolve("imgprev-saved.json.tmp"));   // so nothing can be written
        assertEquals(0, dispatcher.execute("img save Cat " + TOKEN, source));
        assertEquals("sendError: Couldn't write imgprev-saved.json, so cat works until you close the game but isn't on disk. The log has the details.", said);
        assertTrue(ImgPrevClient.SAVED.get("cat").isPresent());
        assertTrue(SavedImages.load().all().isEmpty(), "not there after a restart");

        Files.delete(inTheWay);
        assertEquals(1, dispatcher.execute("img save dog " + TOKEN, source));
        assertTrue(said.startsWith("sendFeedback: Saved dog "), said);
        assertEquals(2, SavedImages.load().all().size(), "the next save that works writes both");
    }

    @Test void savingSaysWhenTheFileIsLeftAlone() throws Exception {
        Path file = dir.resolve("imgprev-saved.json");
        Files.writeString(file, "{\"images\": {");
        Files.createDirectory(dir.resolve("imgprev-saved.json.broken"));   // so it can't be copied aside
        ImgPrevClient.SAVED = SavedImages.load();
        assertEquals(0, dispatcher.execute("img save cat " + TOKEN, source));
        assertTrue(said.startsWith("sendError: Couldn't write imgprev-saved.json"), said);
        assertEquals("{\"images\": {", Files.readString(file));
    }

    @Test void removingSaysWhenItIsStillOnDisk() throws Exception {
        dispatcher.execute("img save cat " + TOKEN, source);
        Files.createDirectory(dir.resolve("imgprev-saved.json.tmp"));
        assertEquals(0, dispatcher.execute("img remove Cat", source));
        assertEquals("sendError: Couldn't write imgprev-saved.json, so cat is gone until you close the game but is still on disk. The log has the details.", said);
        assertFalse(ImgPrevClient.SAVED.get("cat").isPresent());
        assertTrue(SavedImages.load().get("cat").isPresent());
    }

    @Test void reloadNamesTheFilesItCouldNotRead() {
        assertEquals(1, ImgPrevCommand.reloaded(source, true, true));
        assertEquals("sendFeedback: Reloaded imgprev.json and imgprev-saved.json", said);
        assertEquals(0, ImgPrevCommand.reloaded(source, false, true));
        assertEquals("sendError: Couldn't read imgprev.json, so what was loaded from it stays as it was. The log has the details.", said);
        assertEquals(0, ImgPrevCommand.reloaded(source, true, false));
        assertEquals("sendError: Couldn't read imgprev-saved.json, so what was loaded from it stays as it was. The log has the details.", said);
        assertEquals(0, ImgPrevCommand.reloaded(source, false, false));
        assertEquals("sendError: Couldn't read imgprev.json or imgprev-saved.json, so what was loaded from them stays as it was. The log has the details.", said);
    }
}
