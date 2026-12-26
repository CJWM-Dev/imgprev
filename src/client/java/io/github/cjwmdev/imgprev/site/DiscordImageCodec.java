package io.github.cjwmdev.imgprev.site;

import io.github.cjwmdev.imgprev.token.Base62;
import io.github.cjwmdev.imgprev.token.Mixed;
import java.math.BigInteger;
import java.net.URI;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Emoji and stickers: {@code {host}/{emojis|stickers}/{snowflake}.{ext}}, unsigned, so they don't expire. Payload: one
 * character for a GIF or a still ({@code a|s} for emoji, {@code g|p} for stickers) + Base62(snowflake).
 */
final class DiscordImageCodec extends DiscordCodec {
    private final String host, folder;
    private final char gif, still;
    private final int size;
    private final Pattern path, payload;

    private DiscordImageCodec(char code, String name, String title, Label label, String host, String folder, char gif, char still, int size) {
        super(code, name, title, label, Set.of(host));
        this.host = host;
        this.folder = folder;
        this.gif = gif;
        this.still = still;
        this.size = size;
        path = Pattern.compile("^/" + folder + "/(" + SNOWFLAKE + ")\\.(?i:(gif|png|webp))$");
        payload = Pattern.compile("[" + gif + still + "][0-9A-Za-z]{1,11}");
    }

    static DiscordImageCodec emoji() {
        return new DiscordImageCodec('e', "emoji", "Discord emoji", Label.EMOJI, "cdn.discordapp.com", "emojis", 'a', 's', 128);
    }

    /**
     * PNG and APNG stickers are both {@code .png}, and APNG comes back animated whatever {@code size} asks for; the
     * {@code .webp} rendition is always a still, so it's read as {@code .png}. GIF stickers are only served from
     * media.discordapp.net (cdn.discordapp.com 404s them). Lottie stickers are JSON, with no image to preview.
     * 320 px is the size Discord makes stickers at; larger custom ones are scaled down to it.
     */
    static DiscordImageCodec sticker() {
        return new DiscordImageCodec('s', "sticker", "Discord stickers", Label.STICKER, "media.discordapp.net", "stickers", 'g', 'p', 320);
    }

    @Override public Pattern payloadPattern() { return payload; }

    @Override public Optional<String> payloadFrom(URI u) {
        Matcher m = path.matcher(u.getPath());
        if (!m.matches()) return Optional.empty();
        // The Discord client links animated emoji as .webp?animated=true. A sticker's .webp is a still even with it.
        boolean isGif = m.group(2).equalsIgnoreCase("gif") || label() == Label.EMOJI && "true".equals(query(u).get("animated"));
        return Optional.of((isGif ? gif : still) + Base62.encode(new BigInteger(m.group(1))));
    }

    /** Snowflake and GIF flag in one number. */
    @Override public String compact(String p) {
        return new Mixed().putBits(Base62.decode(p.substring(1)), 64).put(p.charAt(0) == gif ? 1 : 0, 2).toBase62();
    }

    @Override public Optional<String> expand(String s) {
        return unpack(s, m -> (m.take(2) == 1 ? gif : still) + Base62.encode(m.takeBits(64)));
    }

    @Override public URI mediaUri(String p) {
        String ext = p.charAt(0) == gif ? "gif" : "png";
        return URI.create("https://" + host + "/" + folder + "/" + snowflake(p.substring(1)) + "." + ext + "?size=" + size);
    }
}
