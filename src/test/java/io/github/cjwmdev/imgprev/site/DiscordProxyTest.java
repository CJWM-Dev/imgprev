package io.github.cjwmdev.imgprev.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.cjwmdev.imgprev.token.TokenCodec;
import java.net.URI;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DiscordProxyTest {
    static final String PROXY = "https://images-ext-1.discordapp.net/external/sig/https/";

    @Test void unwrapsTheOriginalLink() {
        assertEquals(Optional.of(URI.create("https://i.imgur.com/AbC12xY.png")), DiscordProxy.unwrap(URI.create(PROXY + "I.IMGUR.com/AbC12xY.png?width=400")));
    }

    /** {@link URI} accepts these but gives them no host, which every caller relies on having. */
    @ParameterizedTest
    @ValueSource(strings = {"-/a.png", "a..b/a.png", "1.2.3/a.png", "i.imgur.com-/AbC12xY.png"})
    void linksWithoutARealHostAreNotUnwrapped(String original) {
        assertTrue(DiscordProxy.unwrap(URI.create(PROXY + original)).isEmpty(), original);
        assertTrue(TokenCodec.encode(PROXY + original).isEmpty(), original);
    }
}
