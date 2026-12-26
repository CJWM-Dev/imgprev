package io.github.cjwmdev.imgprev.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import io.github.cjwmdev.imgprev.site.Label;
import io.github.cjwmdev.imgprev.site.SiteCodec;
import io.github.cjwmdev.imgprev.site.SiteRegistry;
import io.github.cjwmdev.imgprev.upload.UploadMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.network.chat.TextColor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImgPrevConfigTest {
    static ImgPrevConfig parse(String json) { return new Gson().fromJson(json, ImgPrevConfig.class); }

    @Test void oldDefaultsMoveToTheNewOnes() {
        ImgPrevConfig cfg = parse("{\"cacheBudgetMB\": 128, \"maxDownloadMB\": 8, \"maxDrawPx\": 300}");   // as 0.1.x wrote it
        assertTrue(cfg.migrate());
        assertEquals(32, cfg.maxDownloadMB);
        assertEquals(256, cfg.cacheBudgetMB);
        assertEquals(300, cfg.maxDrawPx);
        assertEquals(ImgPrevConfig.VERSION, cfg.configVersion);
        assertFalse(cfg.migrate(), "only once");
    }

    @Test void chosenValuesStay() {
        ImgPrevConfig cfg = parse("{\"cacheBudgetMB\": 64, \"maxDownloadMB\": 4}");
        assertTrue(cfg.migrate());
        assertEquals(4, cfg.maxDownloadMB);
        assertEquals(64, cfg.cacheBudgetMB);
    }

    @Test void currentFilesAreLeftAlone() {
        ImgPrevConfig cfg = parse("{\"configVersion\": " + ImgPrevConfig.VERSION + ", \"maxDownloadMB\": 8}");
        assertFalse(cfg.migrate());
        assertEquals(8, cfg.maxDownloadMB);
    }

    @Test void coloursAcceptNamesPresetsAndHex() {
        assertEquals(TextColor.GOLD, ImgPrevConfig.parseColor("gold").orElseThrow());
        assertEquals(TextColor.DARK_RED, ImgPrevConfig.parseColor(" Dark Red ").orElseThrow());
        assertEquals(0xFF8800, ImgPrevConfig.parseColor("orange").orElseThrow().getValue());
        assertEquals(0x87CEEB, ImgPrevConfig.parseColor("Sky Blue").orElseThrow().getValue());
        assertEquals(0x123456, ImgPrevConfig.parseColor("#123456").orElseThrow().getValue());
        assertEquals(0x123456, ImgPrevConfig.parseColor("123456").orElseThrow().getValue());
        for (String bad : new String[] {"", "rainbow", "#ff88", "#ff88001", "#gg0000", "§c"}) assertTrue(ImgPrevConfig.parseColor(bad).isEmpty(), bad);
    }

    @Test void badUploadSettingsFallBack() {
        ImgPrevConfig cfg = parse("{\"uploadMode\": \"SIDEWAYS\", \"uploadLifetime\": \"5y\"}");
        cfg.sanitize();
        assertEquals(UploadMode.TEMPORARY, cfg.uploadMode);
        assertEquals("24h", cfg.uploadLifetime);
        ImgPrevConfig chosen = parse("{\"uploadMode\": \"PERMANENT\", \"uploadLifetime\": \"1h\"}");
        chosen.sanitize();
        assertEquals(UploadMode.PERMANENT, chosen.uploadMode);
        assertEquals("1h", chosen.uploadLifetime);
    }

    @Test void nullsInTheFileFallBack() {
        ImgPrevConfig cfg = parse("{\"uploadLifetime\": null, \"autoConvertCommands\": [\"/PC\", null, \"\"], \"sites\": {\"g\": null, \"?\": null, \"t\": false}}");
        cfg.sanitize();
        assertEquals("24h", cfg.uploadLifetime);
        assertEquals(List.of("pc"), cfg.autoConvertCommands);
        assertTrue(cfg.siteEnabled('g'));
        assertFalse(cfg.siteEnabled('t'), "other choices stay");
        assertFalse(cfg.sites.containsValue(null), "the settings screen copies this map, which can't hold nulls");
    }

    @Test void imagesInChatAreOffAndTheirHeightIsClamped() {
        ImgPrevConfig cfg = parse("{}");
        cfg.sanitize();
        assertFalse(cfg.imagesInChat);
        assertEquals(5, cfg.chatImageLines);
        ImgPrevConfig tall = parse("{\"imagesInChat\": true, \"chatImageLines\": 99}"), flat = parse("{\"chatImageLines\": 0}");
        tall.sanitize();
        flat.sanitize();
        assertTrue(tall.imagesInChat);
        assertEquals(ImgPrevConfig.MAX_CHAT_IMAGE_LINES, tall.chatImageLines);
        assertEquals(ImgPrevConfig.MIN_CHAT_IMAGE_LINES, flat.chatImageLines);
    }

    @Test void eachKindOfLabelHasItsOwnDefault() {
        ImgPrevConfig cfg = parse("{}");
        cfg.sanitize();
        assertEquals(TextColor.AQUA, cfg.labelColor(Label.GIF));
        assertEquals(TextColor.GREEN, cfg.labelColor(Label.IMAGE));
        assertEquals(TextColor.YELLOW, cfg.labelColor(Label.EMOJI));
        assertEquals(0x7289DA, cfg.labelColor(Label.DISCORD).getValue());
    }

    @Test void labelColoursAreSavedReadably() {
        ImgPrevConfig cfg = parse("{\"labelColors\": {\"GIF\": \"#ff8800\", \"Image\": \"Light Purple\", \"Emoji\": \"mint\"}}");
        cfg.sanitize();
        assertEquals("#FF8800", cfg.labelColors.get("GIF"));
        assertEquals("light_purple", cfg.labelColors.get("Image"));
        assertEquals("#98FF98", cfg.labelColors.get("Emoji"));
        assertEquals("#7289DA", cfg.labelColors.get("Discord"), "missing kinds get their default");
    }

    @Test void badLabelColoursFallBackPerKind() {
        for (String json : new String[] {"{\"labelColors\": null}", "{\"labelColors\": {\"GIF\": \"rainbow\", \"Image\": null}}"}) {
            ImgPrevConfig cfg = parse(json);
            cfg.sanitize();
            assertEquals("aqua", cfg.labelColors.get("GIF"), json);
            assertEquals("green", cfg.labelColors.get("Image"), json);
        }
    }

    @Test void colourNamesReadNaturally() {
        assertEquals("Dark aqua", ImgPrevConfig.colorName(TextColor.DARK_AQUA));
        assertEquals("Orange", ImgPrevConfig.colorName(TextColor.fromRgb(0xFF8800)));
        assertEquals("Sky blue", ImgPrevConfig.colorName(TextColor.fromRgb(0x87CEEB)));
        assertEquals("#123456", ImgPrevConfig.colorName(TextColor.fromRgb(0x123456)));
    }

    @Test void removedKlipyKeySettingsAreDropped() {
        ImgPrevConfig cfg = parse("{\"klipyApiKey\": \"abcd1234efgh5678\", \"sites\": {\"k\": true, \"g\": false}}");   // as 0.2.0 wrote it
        cfg.sanitize();
        assertFalse(cfg.sites.containsKey("k"));
        assertFalse(cfg.siteEnabled('g'), "other choices stay");
        assertFalse(new Gson().toJson(cfg).contains("klipy"), "not written back");
    }

    @Test void downloadLimitIsClamped() {
        ImgPrevConfig cfg = parse("{\"maxDownloadMB\": 1000}");
        cfg.sanitize();
        assertEquals(ImgPrevConfig.MAX_DOWNLOAD_MB, cfg.maxDownloadMB);
    }

    @Test void everySiteIsOnByDefault() {
        ImgPrevConfig cfg = new ImgPrevConfig();
        for (SiteCodec c : SiteRegistry.all()) assertTrue(cfg.sites.get(String.valueOf(c.code())), c.name());
        assertEquals(SiteRegistry.all().size(), cfg.sites.size());
    }

    @Test void changedLabelColoursApplyStraightAway() {
        ImgPrevConfig cfg = new ImgPrevConfig();
        assertEquals(TextColor.AQUA, cfg.labelColor(Label.GIF));
        cfg.setLabelColor(Label.GIF, TextColor.GOLD);
        assertEquals(TextColor.GOLD, cfg.labelColor(Label.GIF));
        cfg.labelColors.put("GIF", "rainbow");
        assertEquals(TextColor.AQUA, cfg.labelColor(Label.GIF), "unreadable text falls back to the default");
    }

    // --- The file itself ---

    @Test void aMissingFileIsCreated(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("sub/imgprev.json");
        ImgPrevConfig cfg = ImgPrevConfig.load(file);
        assertTrue(Files.exists(file));
        assertEquals(ImgPrevConfig.VERSION, cfg.configVersion);
        assertFalse(Files.exists(dir.resolve("sub/imgprev.json.tmp")), "no temporary file left behind");
    }

    @Test void anUnreadableFileIsNeverOverwritten(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("imgprev.json");
        Files.writeString(file, "{ \"renderEnabled\": fals");   // a hand edit gone wrong
        ImgPrevConfig cfg = ImgPrevConfig.load(file);
        assertTrue(cfg.renderEnabled, "defaults are used");
        assertEquals("{ \"renderEnabled\": fals", Files.readString(file), "the file is left for the player to fix");
    }

    @Test void anUnreadableFileIsKeptAside(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("imgprev.json");
        Files.writeString(file, "{ \"renderEnabled\": fals");
        ImgPrevConfig cfg = ImgPrevConfig.load(file);
        cfg.maxDrawPx = 99;
        cfg.save(file);
        assertEquals("{ \"renderEnabled\": fals", Files.readString(dir.resolve("imgprev.json.broken")), "changing a setting can't lose the old file");
        assertEquals(99, ImgPrevConfig.load(file).maxDrawPx, "saving afterwards works");
    }

    @Test void anEarlierCopyIsNotReplaced(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("imgprev.json");
        for (String text : new String[] {"{ first", "{ second", "{ first"}) {
            Files.writeString(file, text);
            ImgPrevConfig.load(file);
        }
        assertEquals("{ first", Files.readString(dir.resolve("imgprev.json.broken")));
        assertEquals("{ second", Files.readString(dir.resolve("imgprev.json.broken2")));
        assertFalse(Files.exists(dir.resolve("imgprev.json.broken3")), "the same text isn't copied twice");
    }

    @Test void reloadingAnUnreadableFileKeepsTheSettings(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("imgprev.json");
        ImgPrevConfig cfg = ImgPrevConfig.load(file);
        cfg.maxDrawPx = 99;
        Files.writeString(file, "{ \"maxDrawPx\": 64.5 }");
        assertFalse(cfg.reload(file));
        assertEquals(99, cfg.maxDrawPx);
        Files.writeString(file, "{ \"maxDrawPx\": \"64\" }");
        assertTrue(cfg.reload(file), "a number in quotes is fine");
        assertEquals(64, cfg.maxDrawPx);
    }

    @Test void oldFilesAreMigratedOnDisk(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("imgprev.json");
        Files.writeString(file, "{\"maxDownloadMB\": 8}");
        ImgPrevConfig.load(file);
        assertEquals(32, ImgPrevConfig.load(file).maxDownloadMB);
        assertTrue(Files.readString(file).contains("\"configVersion\": " + ImgPrevConfig.VERSION));
    }

    @Test void currentFilesAreNotRewritten(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("imgprev.json");
        String json = "{\"configVersion\": " + ImgPrevConfig.VERSION + ", \"maxDrawPx\": 64}";
        Files.writeString(file, json);
        assertEquals(64, ImgPrevConfig.load(file).maxDrawPx);
        assertEquals(json, Files.readString(file));
    }

    @Test void savingReplacesTheWholeFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("imgprev.json");
        Files.writeString(file, "x".repeat(10_000));
        ImgPrevConfig cfg = new ImgPrevConfig();
        cfg.maxDrawPx = 99;
        cfg.save(file);
        assertEquals(99, ImgPrevConfig.load(file).maxDrawPx);
        assertFalse(Files.readString(file).contains("xxx"));
    }

    @Test void reloadingKeepsTheSameObject() {
        ImgPrevConfig held = new ImgPrevConfig(), fresh = new ImgPrevConfig();
        fresh.maxDrawPx = 64;
        fresh.autoConvertLinks = true;
        fresh.setLabelColor(Label.EMOJI, TextColor.RED);
        held.copyFrom(fresh);
        assertEquals(64, held.maxDrawPx);
        assertTrue(held.autoConvertLinks);
        assertEquals(TextColor.RED, held.labelColor(Label.EMOJI));
    }
}
