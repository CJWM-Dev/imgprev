package io.github.cjwmdev.imgprev.image;

import java.io.IOException;

/** A failure whose message is shown to the player as-is: where the image would be, or in chat for a page lookup or an upload. */
public final class MediaException extends IOException {
    public MediaException(String userMessage) { super(userMessage); }
}
