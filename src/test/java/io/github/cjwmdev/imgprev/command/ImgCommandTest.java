package io.github.cjwmdev.imgprev.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.github.cjwmdev.imgprev.ImgPrevClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImgCommandTest {
    static final String GIPHY = "https://media.giphy.com/media/XJtM2nNFCzT3etvzOB/giphy.gif", IMGUR = "https://i.imgur.com/AbC12xY.png";

    @TempDir Path dir;
    CommandHarness commands;

    @BeforeEach void setUp() throws Exception { commands = new CommandHarness(dir); }

    @Test void capitalsInNamesDontMatter() throws Exception {
        assertEquals(1, commands.run("img save FunnyCat " + GIPHY));
        assertTrue(commands.chat.getLast().startsWith("Saved funnycat "), commands.chat.getLast());
        commands.run("img save FUNNYCAT " + IMGUR);
        assertTrue(commands.chat.get(1).startsWith("Replaced funnycat "), commands.chat.get(1));
        assertEquals("It used to be " + GIPHY, commands.chat.getLast());
        assertEquals("Removed funnycat. It was " + IMGUR, commands.say("img remove FunnyCat"));
        assertTrue(ImgPrevClient.SAVED.all().isEmpty());
    }

    @Test void failuresReturnZeroAndSayWhy() throws Exception {
        assertEquals(0, commands.run("img Nope"));
        assertEquals("Nothing is saved as nope. /img list shows your saved images.", commands.chat.getLast());
        assertEquals(0, commands.run("img remove Nope"));
        assertEquals("Nothing is saved as nope.", commands.chat.getLast());
        assertEquals(0, commands.run("img save Upload " + GIPHY));
        assertEquals("\"upload\" is part of the /img command, so pick another name.", commands.chat.getLast());
        assertEquals(0, commands.run("img save cat hello"));
        assertEquals("That isn't a supported image link.", commands.chat.getLast());
        assertEquals(0, commands.run("img save"));
    }

    static List<String> suggested(Path dir, String typed) throws Exception {
        return ImgCommand.suggestImages(dir, new SuggestionsBuilder("img upload " + typed, 11), Runnable::run).get(10, TimeUnit.SECONDS)
            .getList().stream().map(Suggestion::getText).toList();
    }

    @Test void suggestsTheNewestScreenshotsAndOlderOnesByName() throws Exception {
        Path shots = Files.createDirectory(dir.resolve("screenshots"));
        for (int i = 0; i < 40; i++) {
            Path p = Files.createFile(shots.resolve(String.format(Locale.ROOT, "shot %02d.png", i)));
            Files.setLastModifiedTime(p, FileTime.fromMillis(1_000_000L * (i + 1)));
        }
        Files.createFile(shots.resolve("notes.txt"));
        List<String> all = suggested(shots, "");
        assertEquals(ImgCommand.MAX_SUGGESTED, all.size());
        assertEquals("shot 10.png", all.getFirst(), "the oldest ten are left out");
        assertEquals(List.of("shot 03.png"), suggested(shots, "Shot 03"), "until their name is typed, spaces and all");
    }

    @Test void suggestionsFollowTheFolder() throws Exception {
        Path shots = dir.resolve("none yet");
        assertEquals(List.of(), suggested(shots, ""));
        Files.createDirectory(shots);
        Files.createFile(shots.resolve("a.png"));
        assertEquals(List.of("a.png"), suggested(shots, ""));
        Files.createFile(shots.resolve("b.png"));
        Files.setLastModifiedTime(shots, FileTime.fromMillis(5_000_000));   // in case both were made within one clock tick
        assertEquals(List.of("a.png", "b.png"), suggested(shots, ""));
    }
}
