package io.github.cjwmdev.imgprev.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.cjwmdev.imgprev.ImgPrevClient;
import io.github.cjwmdev.imgprev.config.ImgPrevConfig;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code on}/{@code off}, {@code chatimages} and {@code site} lay the game's chat out again, so the game tests cover those. */
class ImgPrevCommandTest {
    @TempDir Path dir;
    CommandHarness commands;

    @BeforeEach void setUp() throws Exception { commands = new CommandHarness(dir); }

    /** Runs {@code command on} then {@code off}, checking what each says and that it's in the file. */
    void checkToggle(String command, Predicate<ImgPrevConfig> setting, String on, String off) throws Exception {
        assertEquals(1, commands.run(command + " on"));
        assertEquals(on, commands.chat.getLast());
        assertTrue(setting.test(ImgPrevClient.CONFIG) && setting.test(ImgPrevConfig.load()), command + " on");
        assertEquals(1, commands.run(command + " off"));
        assertEquals(off, commands.chat.getLast());
        assertFalse(setting.test(ImgPrevClient.CONFIG) || setting.test(ImgPrevConfig.load()), command + " off");
    }

    @Test void togglesSetSaveAndSaySo() throws Exception {
        checkToggle("imgprev shift", c -> c.requireShift, "Previews need Shift held", "Previews show on hover");
        checkToggle("imgprev autoconvert", c -> c.autoConvertLinks, "Image links in messages you send become tokens", "Links are sent as typed");
        checkToggle("imgprev shortcuts", c -> c.savedNameShortcuts, ":name: in messages you send becomes that saved image", ":name: is sent as typed");
        checkToggle("imgprev instantsend", c -> c.sendSavedImmediately,
            "/img <name> sends the image straight away", "/img <name> puts the image in the chat box");
        checkToggle("imgprev uploads auto", c -> c.autoUploadScreenshots,
            "Every screenshot is uploaded to Litterbox (deleted after 24h) and its link copied. Anyone with the link can see it",
            "Screenshots are only uploaded when you click [Share] or use /img upload");
    }

    @Test void statusReadsTheSameInEveryLanguage() throws Exception {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertEquals("Cache: 0 images, 0.0 of 256 MB. Saved images: 0 (/img list)", commands.say("imgprev"));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test void nothingRunsUnattended() {
        for (String c : new String[] {"imgprev", "imgprev on", "img", "img upload", "img save cat", "imglink", "imglink chat"}) {
            assertTrue(commands.dispatcher.parse(c, commands.source(false)).getContext().getNodes().isEmpty(), c);
            assertFalse(commands.dispatcher.parse(c, commands.source(true)).getContext().getNodes().isEmpty(), c);
        }
    }
}
