package io.github.cjwmdev.imgprev.render;

import java.util.List;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.jspecify.annotations.Nullable;

/**
 * Where a player had scrolled chat to: the message at the bottom of the view, and which of its lines (0 = its last).
 * Kept by message because the scroll position counts lines up from the newest, so every line that arrives moves it.
 */
record ReadingPlace(@Nullable GuiMessage message, int line) {
    private static final ReadingPlace NEWEST = new ReadingPlace(null, 0);

    /** {@code lines} are chat's wrapped lines, newest first; {@code scroll} is how many of them are below the view. */
    static ReadingPlace at(List<GuiMessage.Line> lines, int scroll) {
        if (scroll <= 0 || scroll >= lines.size()) return NEWEST;
        GuiMessage message = lines.get(scroll).parent();
        return new ReadingPlace(message, scroll - lastLine(lines, message));
    }

    /** The scroll position that shows the same place now; past the oldest line if the message has dropped out of chat. */
    int scroll(List<GuiMessage.Line> lines) { return message == null ? 0 : lastLine(lines, message) + line; }

    private static int lastLine(List<GuiMessage.Line> lines, GuiMessage message) {
        for (int i = 0; i < lines.size(); i++) if (lines.get(i).parent() == message) return i;
        return lines.size();
    }
}
