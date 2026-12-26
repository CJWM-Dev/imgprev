package io.github.cjwmdev.imgprev.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.junit.jupiter.api.Test;

class ReadingPlaceTest {
    static GuiMessage message(String text) { return new GuiMessage(0, Component.literal(text), null, GuiMessageSource.SYSTEM_SERVER, null); }

    /** As chat does: each wrapped line goes in at the front, so a message's last line comes first. */
    static void add(List<GuiMessage.Line> lines, GuiMessage m, int wrapped) {
        for (int i = 0; i < wrapped; i++) lines.addFirst(new GuiMessage.Line(m, FormattedCharSequence.EMPTY, i == wrapped - 1));
    }

    /** {@code count} three-line messages. */
    static List<GuiMessage.Line> chat(int count) {
        List<GuiMessage.Line> lines = new ArrayList<>();
        for (int i = 0; i < count; i++) add(lines, message("m" + i), 3);
        return lines;
    }

    @Test void staysPutWhenNothingArrives() {
        List<GuiMessage.Line> lines = chat(10);
        for (int scroll = 0; scroll < lines.size(); scroll++) assertEquals(scroll, ReadingPlace.at(lines, scroll).scroll(lines));
    }

    @Test void newMessagesBelowMoveIt() {
        List<GuiMessage.Line> lines = chat(10);
        GuiMessage.Line reading = lines.get(7);
        ReadingPlace place = ReadingPlace.at(lines, 7);
        add(lines, message("new"), 2);
        add(lines, message("newer"), 5);
        assertEquals(14, place.scroll(lines));
        assertSame(reading, lines.get(14));
    }

    @Test void atTheBottomItFollowsNewMessages() {
        List<GuiMessage.Line> lines = chat(10);
        ReadingPlace place = ReadingPlace.at(lines, 0);
        add(lines, message("new"), 2);
        assertEquals(0, place.scroll(lines));
    }

    @Test void foundAgainAfterChatIsLaidOutAgain() {
        List<GuiMessage.Line> lines = chat(10);
        ReadingPlace place = ReadingPlace.at(lines, 7);
        List<GuiMessage.Line> again = new ArrayList<>(lines.stream().map(l -> new GuiMessage.Line(l.parent(), l.content(), l.endOfEntry())).toList());
        assertEquals(7, place.scroll(again));
    }

    @Test void aMessageThatDroppedOutOfChatGoesToTheOldest() {
        List<GuiMessage.Line> lines = chat(10);
        ReadingPlace place = ReadingPlace.at(lines, 25);
        assertTrue(place.scroll(chat(10)) >= 30, "chat stops at its oldest line");
    }
}
