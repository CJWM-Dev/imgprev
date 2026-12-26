package io.github.cjwmdev.imgprev.token;

import io.github.cjwmdev.imgprev.site.SiteCodec;

/** What a decoded token stands for: one image or GIF, as its site and that site's payload for it. */
public record ResolvedMedia(SiteCodec codec, String payload) {
    /** What the image cache knows it by; a v1 and a v2 token with the same payload share it. */
    public String key() { return codec.code() + payload; }
}
