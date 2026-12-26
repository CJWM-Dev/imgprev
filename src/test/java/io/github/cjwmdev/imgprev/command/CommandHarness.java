package io.github.cjwmdev.imgprev.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.cjwmdev.imgprev.ImgPrevClient;
import io.github.cjwmdev.imgprev.config.ImgPrevConfig;
import io.github.cjwmdev.imgprev.saved.SavedImages;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;

/** Runs the real commands without a game: {@link #chat} collects what they say. Anything needing the client itself is left to the game tests. */
final class CommandHarness {
    final CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
    final List<String> chat = new ArrayList<>();

    /** Starts with default settings and nothing saved, both kept in {@code configDir}. */
    CommandHarness(Path configDir) throws ReflectiveOperationException {
        Field dir = FabricLoader.getInstance().getClass().getDeclaredField("configDir");   // no game has set it here
        dir.setAccessible(true);
        dir.set(FabricLoader.getInstance(), configDir);
        ImgPrevClient.CONFIG = ImgPrevConfig.load();
        ImgPrevClient.SAVED = SavedImages.load();
        ImgCommand.register(dispatcher, null);
        ImgLinkCommand.register(dispatcher, null);
        ImgPrevCommand.register(dispatcher, null);
    }

    /** The command's result; what it said is then the end of {@link #chat}. */
    int run(String command) throws CommandSyntaxException { return dispatcher.execute(command, source(true)); }

    String say(String command) throws CommandSyntaxException {
        run(command);
        return chat.getLast();
    }

    FabricClientCommandSource source(boolean attended) {
        return (FabricClientCommandSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {FabricClientCommandSource.class}, (p, m, args) ->
            switch (m.getName()) {
                case "sendFeedback", "sendError" -> { chat.add(((Component) args[0]).getString()); yield null; }
                case "attended" -> attended;
                case "getClient" -> null;
                default -> throw new UnsupportedOperationException(m.getName());
            });
    }
}
