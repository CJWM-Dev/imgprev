package io.github.cjwmdev.imgprev.mixin;

import java.util.List;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Leaving chat for the image viewer resets its scroll; the viewer puts it back to where the player was reading. */
@Mixin(ChatComponent.class)
public interface ChatScrollAccess {
    @Accessor("chatScrollbarPos")
    int imgprev$scrollPos();

    /** Chat's wrapped lines, newest first. */
    @Accessor("trimmedMessages")
    List<GuiMessage.Line> imgprev$lines();

    /** Colours the scroll bar to show that messages have arrived below. */
    @Accessor("newMessageSinceScroll")
    void imgprev$setNewMessages(boolean arrived);
}
