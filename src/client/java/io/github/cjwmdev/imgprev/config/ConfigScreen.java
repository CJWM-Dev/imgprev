package io.github.cjwmdev.imgprev.config;

import io.github.cjwmdev.imgprev.ImgPrevClient;
import io.github.cjwmdev.imgprev.render.ChatImages;
import io.github.cjwmdev.imgprev.site.Label;
import io.github.cjwmdev.imgprev.site.SiteCodec;
import io.github.cjwmdev.imgprev.site.SiteRegistry;
import io.github.cjwmdev.imgprev.upload.UploadMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Settings screen built with Cloth Config, opened from Mod Menu or {@code /imgprev settings}. Only loaded when Cloth
 * Config is installed.
 */
public final class ConfigScreen {

    private ConfigScreen() {}

    public static Screen create(Screen parent) {
        ImgPrevConfig cfg = ImgPrevClient.CONFIG, defaults = new ImgPrevConfig();
        ConfigBuilder builder = ConfigBuilder.create().setParentScreen(parent).setTitle(text("ImgPrev"));
        ConfigEntryBuilder e = builder.entryBuilder();

        ConfigCategory general = builder.getOrCreateCategory(text("General"));
        general.addEntry(e.startBooleanToggle(text("Show image previews"), cfg.renderEnabled).setDefaultValue(defaults.renderEnabled)
            .setTooltip(text("Show tokens in chat as labels; hover one to see the image"))
            .setSaveConsumer(v -> cfg.renderEnabled = v).build());
        general.addEntry(e.startBooleanToggle(text("Only preview while holding Shift"), cfg.requireShift).setDefaultValue(defaults.requireShift)
            .setTooltip(text("Hovering a label shows a hint until you hold Shift, so nothing downloads by accident"))
            .setSaveConsumer(v -> cfg.requireShift = v).build());
        general.addEntry(e.startIntSlider(text("Preview size (px)"), cfg.maxDrawPx, ImgPrevConfig.MIN_DRAW_PX, ImgPrevConfig.MAX_DRAW_PX)
            .setDefaultValue(defaults.maxDrawPx)
            .setTooltip(text("Images are scaled down so their longest side fits this many GUI pixels."), text("They're still drawn at your screen's full resolution."))
            .setSaveConsumer(v -> cfg.maxDrawPx = v).build());

        general.addEntry(e.startIntSlider(text("Preview scale (%)"), cfg.previewScalePercent, ImgPrevConfig.MIN_SCALE_PERCENT, ImgPrevConfig.MAX_SCALE_PERCENT)
            .setDefaultValue(defaults.previewScalePercent)
            .setTooltip(text("Makes previews bigger or smaller, including small images and GIFs."), text("They never grow past half the screen's width or 60% of its height."))
            .setTextGetter(v -> text(v + "%"))
            .setSaveConsumer(v -> cfg.previewScalePercent = v).build());
        general.addEntry(e.startBooleanToggle(text("Show images in chat"), cfg.imagesInChat).setDefaultValue(defaults.imagesInChat)
            .setTooltip(text("Draws each image, shrunk down, under its message; the chat moves up to make room."),
                text("Every image downloads as soon as it appears, without hovering, so its site sees your IP address."))
            .setSaveConsumer(v -> cfg.imagesInChat = v).build());
        general.addEntry(e.startIntSlider(text("Image height in chat (lines)"), cfg.chatImageLines,
                ImgPrevConfig.MIN_CHAT_IMAGE_LINES, ImgPrevConfig.MAX_CHAT_IMAGE_LINES)
            .setDefaultValue(defaults.chatImageLines)
            .setTooltip(text("How many chat lines tall images in chat are. Hover one with chat open to see it full size."))
            .setSaveConsumer(v -> cfg.chatImageLines = v).build());

        // One row per kind of label: a hex box, then a button that opens the preset swatches (see LabelColourEntry).
        ConfigCategory colours = builder.getOrCreateCategory(text("Colours"));
        colours.addEntry(e.startTextDescription(text("Each kind of label has its own colour. Pick a preset with the swatch button, or type "
            + "your own hex colour such as #FF8800; a hex colour takes priority. Labels already in chat keep their colour."))
            .setColor(0xFFAAAAAA).build());
        for (Label label : Label.values()) {
            colours.addEntry(new LabelColourEntry(label, cfg.labelColor(label).serialize(), ImgPrevConfig.defaultLabelColor(label).serialize(),
                v -> cfg.labelColors.put(label.text(), v)));
        }

        ConfigCategory sending = builder.getOrCreateCategory(text("Sending"));
        sending.addEntry(e.startBooleanToggle(text("Convert links when sending"), cfg.autoConvertLinks).setDefaultValue(defaults.autoConvertLinks)
            .setTooltip(text("Image links in messages you send become tokens."), text("Players without ImgPrev see the token instead of the link."))
            .setSaveConsumer(v -> cfg.autoConvertLinks = v).build());
        sending.addEntry(e.startBooleanToggle(text("Replace :name: with saved images"), cfg.savedNameShortcuts).setDefaultValue(defaults.savedNameShortcuts)
            .setTooltip(text("Typing :funnycat: in a message sends the image you saved as funnycat."), text("Names you haven't saved are left as typed."))
            .setSaveConsumer(v -> cfg.savedNameShortcuts = v).build());
        sending.addEntry(e.startStrList(text("Also convert in these commands"), new ArrayList<>(cfg.autoConvertCommands))
            .setDefaultValue(defaults.autoConvertCommands)
            .setTooltip(text("Commands whose text is chat, without the slash, e.g. pc for Hypixel party chat."), text("Used for links and :name: shortcuts."))
            .setSaveConsumer(v -> cfg.autoConvertCommands = new ArrayList<>(v)).build());
        sending.addEntry(e.startBooleanToggle(text("/img <name> sends straight away"), cfg.sendSavedImmediately).setDefaultValue(defaults.sendSavedImmediately)
            .setTooltip(text("Off: /img <name> puts the saved image in the chat box, ready to send."), text("On: it's sent to chat at once."))
            .setSaveConsumer(v -> cfg.sendSavedImmediately = v).build());

        // Everything about uploading screenshots, in its own section of this tab.
        SubCategoryBuilder uploads = e.startSubCategory(text("Screenshot uploads")).setExpanded(true)
            .setTooltip(text("Sharing screenshots with the [Share] button, /img upload, or automatically"));
        uploads.add(e.startBooleanToggle(text("Upload every screenshot"), cfg.autoUploadScreenshots).setDefaultValue(defaults.autoUploadScreenshots)
            .setTooltip(text("Each screenshot you take (F2) is uploaded straight away and its link copied to the clipboard."),
                text("Anyone with the link can see it, so this is off by default."))
            .setSaveConsumer(v -> cfg.autoUploadScreenshots = v).build());
        uploads.add(e.startEnumSelector(text("Upload to"), UploadMode.class, cfg.uploadMode).setDefaultValue(defaults.uploadMode)
            .setEnumNameProvider(m -> text(((UploadMode) m).title()))
            .setTooltip(text("Where screenshots are sent. Anyone with the link can see them."),
                text("Temporary: Litterbox deletes them after the time below."),
                text("Permanent: Catbox keeps them, and they can't be deleted."))
            .setSaveConsumer(v -> cfg.uploadMode = v).build());
        uploads.add(e.startSelector(text("Temporary uploads last"), UploadMode.LIFETIMES.toArray(String[]::new), cfg.uploadLifetime)
            .setDefaultValue(defaults.uploadLifetime)
            .setTooltip(text("How long Litterbox keeps temporary uploads"))
            .setSaveConsumer(v -> cfg.uploadLifetime = v).build());
        sending.addEntry(uploads.build());

        ConfigCategory sites = builder.getOrCreateCategory(text("Sites"));
        for (SiteCodec c : SiteRegistry.all()) {
            sites.addEntry(e.startBooleanToggle(text(c.title()), cfg.siteEnabled(c.code())).setDefaultValue(defaults.siteEnabled(c.code()))
                .setTooltip(text("Turn off to leave " + c.title() + " tokens as plain text"))
                .setSaveConsumer(v -> cfg.setSiteEnabled(c.code(), v)).build());
        }

        ConfigCategory memory = builder.getOrCreateCategory(text("Memory & downloads"));
        memory.addEntry(e.startIntField(text("Image memory (MB)"), cfg.cacheBudgetMB).setMin(ImgPrevConfig.MIN_CACHE_MB).setMax(ImgPrevConfig.MAX_CACHE_MB)
            .setDefaultValue(defaults.cacheBudgetMB)
            .setTooltip(text("Older previews are dropped when this fills up"))
            .setSaveConsumer(v -> cfg.cacheBudgetMB = v).build());
        memory.addEntry(e.startIntSlider(text("Largest download (MB)"), cfg.maxDownloadMB, ImgPrevConfig.MIN_DOWNLOAD_MB, ImgPrevConfig.MAX_DOWNLOAD_MB)
            .setDefaultValue(defaults.maxDownloadMB)
            .setTooltip(text("Bigger files show \"File too large\" instead of a preview"))
            .setSaveConsumer(v -> cfg.maxDownloadMB = v).build());

        // Cached previews were decoded for the limits in force when they loaded; compared against the last save, not the screen's opening.
        int[] limits = {cfg.cacheBudgetMB, cfg.maxDownloadMB, cfg.maxDrawPx};
        // Chat is laid out again when what decides its image rows changes, so messages already there follow suit.
        Object[] chatLayout = {chatLayout(cfg)};
        builder.setSavingRunnable(() -> {
            cfg.sanitize();
            cfg.save();
            if (!chatLayout[0].equals(chatLayout(cfg))) {
                chatLayout[0] = chatLayout(cfg);
                ChatImages.refreshChat();
            }
            int[] now = {cfg.cacheBudgetMB, cfg.maxDownloadMB, cfg.maxDrawPx};
            if (!java.util.Arrays.equals(now, limits)) {
                ImgPrevClient.CACHE.clear();
                System.arraycopy(now, 0, limits, 0, now.length);
            }
        });
        return builder.build();
    }

    /** The settings that decide which messages get image rows in chat, and how many. */
    private static List<Object> chatLayout(ImgPrevConfig cfg) {
        return List.of(cfg.renderEnabled, cfg.imagesInChat, cfg.chatImageLines, Map.copyOf(cfg.sites));
    }

    private static Component text(String s) { return Component.literal(s); }
}
