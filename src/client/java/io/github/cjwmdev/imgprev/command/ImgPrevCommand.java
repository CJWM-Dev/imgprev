package io.github.cjwmdev.imgprev.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.cjwmdev.imgprev.ImgPrevClient;
import io.github.cjwmdev.imgprev.config.ConfigScreen;
import io.github.cjwmdev.imgprev.config.ImgPrevConfig;
import io.github.cjwmdev.imgprev.render.ChatImages;
import io.github.cjwmdev.imgprev.saved.SavedImages;
import io.github.cjwmdev.imgprev.site.Label;
import io.github.cjwmdev.imgprev.site.SiteCodec;
import io.github.cjwmdev.imgprev.site.SiteRegistry;
import io.github.cjwmdev.imgprev.upload.UploadMode;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;

/**
 * {@code /imgprev} settings. Every change is saved to config/imgprev.json. Toggles and the label colour apply to new
 * chat lines and to hovering; labels already in chat stay as they are, but images shown under them come and go at once.
 * {@code /imgprev settings} opens the screen.
 */
public final class ImgPrevCommand {
    private ImgPrevCommand() {}

    public static void register(CommandDispatcher<FabricClientCommandSource> d, CommandBuildContext ctx) {
        LiteralArgumentBuilder<FabricClientCommandSource> site = ClientCommands.literal("site");
        for (SiteCodec c : SiteRegistry.all()) {
            site.then(onOff(c.name(), (cfg, on) -> {
                cfg.setSiteEnabled(c.code(), on);
                ChatImages.refreshChat();
                return c.name() + " previews " + (on ? "on" : "off");
            }));
        }
        LiteralCommandNode<FabricClientCommandSource> colour = colour().build();
        d.register(onOff("imgprev", (cfg, on) -> {
                cfg.renderEnabled = on;
                ChatImages.refreshChat();
                return on ? "Image previews on" : "Image previews off";
            })
            .requires(FabricClientCommandSource::attended)
            .executes(c -> status(c.getSource()))
            .then(ClientCommands.literal("settings").executes(c -> openSettings(c.getSource())))
            .then(colour)
            .then(ClientCommands.literal("scale").then(ClientCommands.argument("percent",
                    IntegerArgumentType.integer(ImgPrevConfig.MIN_SCALE_PERCENT, ImgPrevConfig.MAX_SCALE_PERCENT)).executes(c -> {
                int percent = IntegerArgumentType.getInteger(c, "percent");
                ImgPrevClient.CONFIG.previewScalePercent = percent;
                ImgPrevClient.CONFIG.save();
                c.getSource().sendFeedback(Component.literal("Previews are now drawn at " + percent + "%"));
                return 1;
            })))
            .then(ClientCommands.literal("color").redirect(colour))
            .then(onOff("shift", (cfg, on) -> { cfg.requireShift = on; return on ? "Previews need Shift held" : "Previews show on hover"; }))
            .then(onOff("chatimages", (cfg, on) -> {
                    cfg.imagesInChat = on;
                    ChatImages.refreshChat();
                    return on ? "Images show in chat, " + cfg.chatImageLines + " lines tall. They download as they appear" : "Images show when you hover their label";
                })
                .then(ClientCommands.argument("lines", IntegerArgumentType.integer(ImgPrevConfig.MIN_CHAT_IMAGE_LINES, ImgPrevConfig.MAX_CHAT_IMAGE_LINES))
                    .executes(c -> {
                        ImgPrevConfig cfg = ImgPrevClient.CONFIG;
                        cfg.chatImageLines = IntegerArgumentType.getInteger(c, "lines");
                        cfg.save();
                        ChatImages.refreshChat();
                        c.getSource().sendFeedback(Component.literal("Images in chat are " + cfg.chatImageLines + " lines tall"
                            + (cfg.imagesInChat ? "" : " (turn them on with /imgprev chatimages on)")));
                        return 1;
                    })))
            .then(onOff("autoconvert", (cfg, on) -> {
                cfg.autoConvertLinks = on;
                return on ? "Image links in messages you send become tokens" : "Links are sent as typed";
            }))
            .then(onOff("shortcuts", (cfg, on) -> {
                cfg.savedNameShortcuts = on;
                return on ? ":name: in messages you send becomes that saved image" : ":name: is sent as typed";
            }))
            .then(onOff("instantsend", (cfg, on) -> {
                cfg.sendSavedImmediately = on;
                return on ? "/img <name> sends the image straight away" : "/img <name> puts the image in the chat box";
            }))
            .then(uploads())
            .then(site)
            .then(ClientCommands.literal("cache").then(ClientCommands.literal("clear").executes(c -> {
                ImgPrevClient.CACHE.clear();
                c.getSource().sendFeedback(Component.literal("Preview cache cleared"));
                return 1;
            })))
            .then(ClientCommands.literal("reload").executes(c -> {
                boolean settings = ImgPrevClient.CONFIG.reload(), images = ImgPrevClient.SAVED.reload();
                ImgPrevClient.CACHE.clear();   // size limits may have changed
                ChatImages.refreshChat();
                return reloaded(c.getSource(), settings, images);
            })));
    }

    /** Says how {@code /imgprev reload} went: whether the settings and the saved images could be read. */
    static int reloaded(FabricClientCommandSource src, boolean settings, boolean images) {
        String config = ImgPrevConfig.path().getFileName().toString(), saved = SavedImages.path().getFileName().toString();
        if (settings && images) {
            src.sendFeedback(Component.literal("Reloaded " + config + " and " + saved));
            return 1;
        }
        src.sendError(Component.literal("Couldn't read " + (settings ? saved : images ? config : config + " or " + saved)
            + ", so what was loaded from " + (settings || images ? "it" : "them") + " stays as it was. The log has the details."));
        return 0;
    }

    /** Typed commands run inside the ChatScreen's key handler, which closes the screen afterwards, so this waits a frame. */
    private static int openSettings(FabricClientCommandSource src) {
        if (!FabricLoader.getInstance().isModLoaded("cloth-config")) {
            src.sendError(Component.literal("The settings screen needs Cloth Config. The /imgprev commands change the same settings."));
            return 0;
        }
        Minecraft mc = src.getClient();
        mc.schedule(() -> mc.gui.setScreen(ConfigScreen.create(null)));
        return 1;
    }

    /** {@code /imgprev colour <gif|image|emoji|sticker|discord> <name|#RRGGBB>} and {@code /imgprev colour reset}; "color" redirects here. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> colour() {
        LiteralArgumentBuilder<FabricClientCommandSource> root = ClientCommands.literal("colour")
            .then(editing("reset", (src, cfg) -> {
                cfg.labelColors = ImgPrevConfig.defaultLabelColors();
                src.sendFeedback(Component.literal("Label colours reset:").append(allLabels(cfg)));
            }));
        for (Label label : Label.values()) {
            root.then(ClientCommands.literal(label.text().toLowerCase(Locale.ROOT)).then(ClientCommands.argument("colour", StringArgumentType.greedyString())
                .suggests((c, b) -> SharedSuggestionProvider.suggest(ImgPrevConfig.PRESET_COLORS.stream()
                    .map(p -> ImgPrevConfig.colorName(p).toLowerCase(Locale.ROOT).replace(' ', '_')), b))
                .executes(c -> {
                    FabricClientCommandSource src = c.getSource();
                    Optional<TextColor> colour = ImgPrevConfig.parseColor(StringArgumentType.getString(c, "colour"));
                    if (colour.isEmpty()) {
                        src.sendError(Component.literal("Use a chat colour such as aqua or gold, or a hex colour like #FF8800"));
                        return 0;
                    }
                    ImgPrevClient.CONFIG.setLabelColor(label, colour.get());
                    ImgPrevClient.CONFIG.save();
                    src.sendFeedback(Component.literal(label.text() + " labels are now ").append(swatch(label, colour.get())));
                    return 1;
                })));
        }
        return root;
    }

    /** {@code /imgprev uploads temporary [1h|12h|24h|72h]}, {@code /imgprev uploads permanent} and {@code /imgprev uploads auto on|off}. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> uploads() {
        LiteralArgumentBuilder<FabricClientCommandSource> temporary = editing("temporary", (src, cfg) -> setUploads(src, cfg, UploadMode.TEMPORARY, cfg.uploadLifetime));
        for (String lifetime : UploadMode.LIFETIMES) {
            temporary.then(editing(lifetime, (src, cfg) -> setUploads(src, cfg, UploadMode.TEMPORARY, lifetime)));
        }
        return ClientCommands.literal("uploads").then(temporary)
            .then(editing("permanent", (src, cfg) -> setUploads(src, cfg, UploadMode.PERMANENT, cfg.uploadLifetime)))
            .then(onOff("auto", (cfg, on) -> {
                cfg.autoUploadScreenshots = on;
                return on ? "Every screenshot is uploaded to " + cfg.uploadMode.site() + " (" + cfg.uploadMode.lifetimeText(cfg.uploadLifetime)
                    + ") and its link copied. Anyone with the link can see it" : "Screenshots are only uploaded when you click [Share] or use /img upload";
            }));
    }

    private static void setUploads(FabricClientCommandSource src, ImgPrevConfig cfg, UploadMode mode, String lifetime) {
        cfg.uploadMode = mode;
        cfg.uploadLifetime = lifetime;
        src.sendFeedback(Component.literal("Uploads go to " + mode.site() + " and are " + mode.lifetimeText(lifetime)));
    }

    /** "[▶ Gold]" in that colour. */
    static Component swatch(Label label, TextColor c) {
        return Component.literal("[" + label.icon() + " " + ImgPrevConfig.colorName(c) + "]").withStyle(s -> s.withColor(c));
    }

    /** " [▶ GIF] [⧈ Image] [☺ Emoji] [★ Sticker] [✉ Discord]", each in its colour. */
    static Component allLabels(ImgPrevConfig cfg) {
        MutableComponent out = Component.empty();
        for (Label label : Label.values()) {
            TextColor c = cfg.labelColor(label);
            out.append(Component.literal(" ")).append(Component.literal(label.labelText()).withStyle(s -> s.withColor(c)));
        }
        return out;
    }

    /** A literal that edits the config, then saves it. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> editing(String name, BiConsumer<FabricClientCommandSource, ImgPrevConfig> edit) {
        return ClientCommands.literal(name).executes(c -> {
            edit.accept(c.getSource(), ImgPrevClient.CONFIG);
            ImgPrevClient.CONFIG.save();
            return 1;
        });
    }

    /** {@code <name> on|off}: {@code set} changes the setting and returns what to say about it; the change is then saved. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> onOff(String name, BiFunction<ImgPrevConfig, Boolean, String> set) {
        LiteralArgumentBuilder<FabricClientCommandSource> node = ClientCommands.literal(name);
        for (boolean on : new boolean[] {true, false}) {
            node.then(editing(on ? "on" : "off", (src, cfg) -> src.sendFeedback(Component.literal(set.apply(cfg, on)))));
        }
        return node;
    }

    private static int status(FabricClientCommandSource src) {
        ImgPrevConfig cfg = ImgPrevClient.CONFIG;
        MutableComponent sites = Component.empty();
        for (SiteCodec c : SiteRegistry.all()) {
            boolean on = cfg.siteEnabled(c.code());
            sites.append(Component.literal(" " + c.name()).withStyle(on ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY));
        }
        src.sendFeedback(Component.literal("ImgPrev: previews " + (cfg.renderEnabled ? "on" : "off")
            + (cfg.requireShift ? ", Shift to preview" : "") + (cfg.imagesInChat ? ", images in chat" : "") + (cfg.autoConvertLinks ? ", auto-convert on" : "")
            + (cfg.savedNameShortcuts ? ", :name: shortcuts on" : "") + (cfg.sendSavedImmediately ? ", instant send on" : "")
            + ", uploads " + (cfg.uploadMode == UploadMode.TEMPORARY ? "temporary (" + cfg.uploadLifetime + ")" : "permanent")
            + (cfg.autoUploadScreenshots ? ", every screenshot uploaded" : "") + ". Sites:").append(sites));
        src.sendFeedback(Component.literal("Labels:").append(allLabels(cfg))
            .append(Component.literal(". All settings: /imgprev settings").withStyle(ChatFormatting.GRAY)));
        src.sendFeedback(Component.literal(String.format(Locale.ROOT, "Cache: %d images, %.1f of %d MB. Saved images: %d (/img list)",
            ImgPrevClient.CACHE.size(), ImgPrevClient.CACHE.usedBytes() / 1048576.0, cfg.cacheBudgetMB, ImgPrevClient.SAVED.all().size()))
            .withStyle(ChatFormatting.GRAY));
        return 1;
    }
}
