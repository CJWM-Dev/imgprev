package io.github.cjwmdev.imgprev.token;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.cjwmdev.imgprev.site.SiteCodec;
import io.github.cjwmdev.imgprev.site.SiteRegistry;
import io.github.cjwmdev.imgprev.site.TestTokens;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TokenCodecTest {
    /** Builds a token with a correct checksum around an arbitrary body. */
    static String craft(String body) { return "<~" + body + TokenCodec.check(body) + "~>"; }

    @Test void craftedValidTokenDecodes() {
        assertTrue(TokenCodec.decode(craft("1gkj8RVuDxh4x7W")).isPresent());
    }

    @Test void wrongChecksumRejected() {
        assertTrue(TokenCodec.decode(TestTokens.withBadCheck(craft("1gkj8RVuDxh4x7W"))).isEmpty());
    }

    @Test void otherVersionRejected() {
        assertTrue(TokenCodec.decode(craft("2gkj8RVuDxh4x7W")).isEmpty());
    }

    @Test void unknownSiteCodeRejected() {
        assertTrue(TokenCodec.decode(craft("1qkj8RVuDxh4x7W")).isEmpty());
        assertTrue(TokenCodec.decode(craft("Qkj8RVuDxh4x7W")).isEmpty());
    }

    @Test void headerCaseMustMatchVersion() {
        assertTrue(TokenCodec.decode(craft("Gkj8RVuDxh4x7W")).isPresent());
        assertTrue(TokenCodec.decode(craft("gkj8RVuDxh4x7W")).isEmpty());
        assertTrue(TokenCodec.decode(craft("1Gkj8RVuDxh4x7W")).isEmpty());
    }

    @Test void v2PayloadsHaveNoDashes() {
        assertTrue(TokenCodec.decode(craft("Gkj8RV-uDxh4x7W")).isEmpty());
    }

    /** Tokens from 0.1.x stay readable and share the cache entry of the same image's new token. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        1gkj8RVuDxh4x7W    | https://i.giphy.com/media/kj8RVuDxh4x7W/giphy.gif
        1t6n0lkxsBEQkAAAAC | https://media.tenor.com/6n0lkxsBEQkAAAAC/x.gif
        1cpsa4ue3          | https://files.catbox.moe/sa4ue3.png
        """)
    void v1TokensStillDecode(String v1Body, String url) {
        ResolvedMedia v1 = TokenCodec.decode(craft(v1Body)).orElseThrow(() -> new AssertionError(v1Body));
        ResolvedMedia v2 = TokenCodec.decode(TokenCodec.encode(url).orElseThrow()).orElseThrow();
        assertEquals(v2.key(), v1.key());
    }

    /** A Tenor MP4 link (what Discord's proxy carries) previews as its post's full-size GIF. */
    @Test void tenorMp4BecomesFullSizeGif() {
        String gif = TokenCodec.encode("https://media.tenor.com/wQnHMN5pJXAAAAAC/x.gif").orElseThrow();
        assertEquals(gif, TokenCodec.encode("https://media.tenor.com/wQnHMN5pJXAAAAPo/mynameisgus-gusfring.mp4").orElseThrow());
    }

    @Test void discordProxyLinkUnwraps() {
        String direct = TokenCodec.encode("https://media.tenor.com/wQnHMN5pJXAAAAPo/mynameisgus-gusfring.mp4").orElseThrow();
        assertEquals(direct, TokenCodec.encode(
            "https://images-ext-1.discordapp.net/external/D5PqpD_DY0rKsf78ftptjAK41ixXHdszruMpBrTXNsI/https/media.tenor.com/wQnHMN5pJXAAAAPo/mynameisgus-gusfring.mp4").orElseThrow());
        assertEquals(TokenCodec.encode("https://i.imgur.com/AbC12xY.png").orElseThrow(), TokenCodec.encode(
            "https://images-ext-2.discordapp.net/external/sig/https/i.imgur.com/AbC12xY.png?width=400&height=300").orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "1gabc",            // giphy id < 5
        "1ixAbC12xY",       // imgur ext code not p/j/g
        "1ipAbC",           // imgur hash too short
        "1tshort",          // tenor key < 8
        "1es",              // emoji without snowflake
        "1d1-2-3",          // discord attachment needs 6 fields
        "1zx123",           // gyazo ext code not p/j/g
        "1pAbC",            // postimages id < 6
        "1bAbC12-xY",       // imgbb id with '-'
        "1cxsa4ue3",        // catbox ext code not p/j/e/g/w
        "1cpSA4UE3",        // catbox ids are lowercase
    })
    void payloadPatternMismatchRejected(String body) {
        assertTrue(TokenCodec.decode(craft(body)).isEmpty(), body);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://i.imgur.com/AbC12xY.png",
        "ftp://i.imgur.com/AbC12xY.png",
        "https://example.com/AbC12xY.png",
        "https://evil.com/i.imgur.com/AbC12xY.png",
        "https://i.imgur.com.evil.com/AbC12xY.png",
        "https://imgur.com/a/AbC12xY",
        "https://imgur.com/gallery/AbC12xY",
        "https://tenor.com/view/cat-gif-123456",
        "https://media.tenor.com/1S3s5iesWX0AAAAC/x.mp4",     // only the MP4 rendition maps to a GIF
        "https://images-ext-1.discordapp.net/external/sig/https/example.com/a.png",
        "https://images-ext-1.discordapp.net/external/sig/http/media.tenor.com/1S3s5iesWX0AAAAC/x.gif",
        "https://images-ext-1.discordapp.net.evil.com/external/sig/https/media.tenor.com/1S3s5iesWX0AAAAC/x.gif",
        "https://images-ext-1.discordapp.net/attachments/1/2/x.png",
        "https://images-ext-1.discordapp.net/external/sig/https/a..b/x.png",   // not host names, so the unwrapped link has no host
        "https://images-ext-1.discordapp.net/external/sig/https/-/x.png",
        "https://giphy.com/explore/cat",
        "https://cdn.discordapp.com/attachments/1100000000000000001/1300000000000000002/image.png",
        "https://i.gyazo.com/0123.png",
        "https://postimg.cc/PCDc5McC",               // page links need a lookup
        "https://ibb.co/S7csSRwd",
        "https://i.ibb.co/M5f2dMkG/",
        "https://i.ibb.co/M5f2dMkG/a/b.png",
        "https://files.catbox.moe/sa4ue3.PNG",       // catbox 404s on a different case
        "https://files.catbox.moe/SA4UE3.png",
        "https://files.catbox.moe/sa4ue3.mp4",
        "https://files.catbox.moe/sa4ue3",
        "https://litter.catbox.moe/sa4ue3.mp4",
        "javascript:alert(1)",
        "not a url",
        "https://",
        "",
    })
    void encodeRejects(String url) {
        assertTrue(TokenCodec.encode(url).isEmpty(), url);
    }

    /** Anyone can type a token with a correct check character: decoding never throws, and the address stays on the site's own host. */
    @Test void handMadeTokensNeverThrowOrLeaveTheSite() {
        Random rnd = new Random(1);
        for (SiteCodec c : SiteRegistry.all()) {
            int addresses = 0;
            for (int i = 0; i < 4000; i++) {
                boolean v1 = i % 2 == 0;
                String payload = v1 ? v1Payload(c.code(), rnd) : randomBase62(rnd, 1 + rnd.nextInt(i % 5 == 0 ? 200 : 40));
                String token = craft((v1 ? "1" + c.code() : "" + Character.toUpperCase(c.code())) + payload);
                Optional<ResolvedMedia> m = assertDoesNotThrow(() -> TokenCodec.decode(token), token);
                if (m.isEmpty()) continue;
                assertDoesNotThrow(() -> c.expiresAtEpochSec(m.get().payload()), token);
                URI uri;
                try { uri = c.mediaUri(m.get().payload()); } catch (IllegalArgumentException e) { continue; }   // allowed: shown as a failed image
                assertEquals("https", uri.getScheme(), token);
                assertTrue(c.allowedDownloadHosts().contains(uri.getHost()), token);
                addresses++;
            }
            // Random fields almost never make a Discord attachment's filename; DiscordAttachmentCodecTest covers those.
            if (c.code() != 'd') assertTrue(addresses > 0, c.name());
        }
    }

    /** Random fields in the shape of the sites whose v1 payloads have several, else one random field. */
    static String v1Payload(char code, Random rnd) {
        int[] lengths = switch (code) { case 'd' -> new int[] {11, 11, 6, 6, 43, 20}; case 'y' -> new int[] {22, 3, 20}; default -> new int[] {12}; };
        return Arrays.stream(lengths).mapToObj(max -> randomBase62(rnd, 1 + rnd.nextInt(max))).collect(Collectors.joining("-"));
    }

    static String randomBase62(Random rnd, int length) {
        return rnd.ints(length, 0, 62).mapToObj(i -> String.valueOf(Base62.A.charAt(i))).collect(Collectors.joining());
    }

    @Test void encodeIgnoresSchemeAndHostCase() {
        assertEquals(TokenCodec.encode("https://i.imgur.com/AbC12xY.png"), TokenCodec.encode("HTTPS://I.IMGUR.COM/AbC12xY.png"));
        assertTrue(TokenCodec.encode("https://i.imgur.com/AbC12xY.png").isPresent());
    }

    @Test void findsEveryTokenInSurroundingText() {
        String a = TokenCodec.encode("https://i.imgur.com/AbC12xY.png").orElseThrow();
        String b = TokenCodec.encode("https://media4.giphy.com/media/kj8RVuDxh4x7W/giphy.gif").orElseThrow();
        Matcher m = TokenCodec.TOKEN.matcher("look " + a + "and" + b + " ok");
        List<String> found = new ArrayList<>();
        while (m.find()) { found.add(m.group()); assertTrue(TokenCodec.decode(m).isPresent()); }
        assertEquals(List.of(a, b), found);
    }
}
