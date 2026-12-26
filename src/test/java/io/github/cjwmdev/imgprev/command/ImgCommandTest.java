package io.github.cjwmdev.imgprev.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.cjwmdev.imgprev.ImgPrevClient;
import java.nio.file.Path;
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
}
