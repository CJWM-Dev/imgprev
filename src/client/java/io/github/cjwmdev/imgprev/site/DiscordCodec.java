package io.github.cjwmdev.imgprev.site;

import io.github.cjwmdev.imgprev.token.Base62;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** What Discord's links have in common: the two hosts they're copied from, and snowflake ids. */
abstract class DiscordCodec extends BaseCodec {
    static final Set<String> HOSTS = Set.of("cdn.discordapp.com", "media.discordapp.net");
    static final Pattern SNOWFLAKE = Pattern.compile("\\d{15,21}");

    DiscordCodec(char code, String name, String title, Label label, Set<String> downloadHosts) { super(code, name, title, label, HOSTS, downloadHosts); }

    @Override public final String siteName() { return "Discord"; }

    /** The id in a payload field; throws for a number that can't be one. */
    static String snowflake(String b62) {
        String id = Base62.decode(b62).toString();
        if (!SNOWFLAKE.matcher(id).matches()) throw new IllegalArgumentException("snowflake");
        return id;
    }

    static Map<String, String> query(URI u) {
        Map<String, String> out = new HashMap<>();
        if (u.getRawQuery() == null) return out;
        for (String part : u.getRawQuery().split("&")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            try { out.putIfAbsent(URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8), URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8)); }
            catch (IllegalArgumentException ignored) { /* malformed %-escape: skip the pair */ }
        }
        return out;
    }
}
