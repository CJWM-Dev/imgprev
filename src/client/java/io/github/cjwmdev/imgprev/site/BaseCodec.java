package io.github.cjwmdev.imgprev.site;

import io.github.cjwmdev.imgprev.token.Mixed;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** The fixed facts about a site; each codec adds what its links and payloads look like. */
abstract class BaseCodec implements SiteCodec {
    static final String BASE64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    private final char code;
    private final String name, title;
    private final Label label;
    private final Set<String> acceptedHosts, downloadHosts;

    BaseCodec(char code, String name, String title, Label label, Set<String> acceptedHosts, Set<String> downloadHosts) {
        this.code = code;
        this.name = name;
        this.title = title;
        this.label = label;
        this.acceptedHosts = acceptedHosts;
        this.downloadHosts = downloadHosts;
    }

    @Override public final char code() { return code; }
    @Override public final String name() { return name; }
    @Override public final String title() { return title; }
    @Override public final Label label() { return label; }
    @Override public final Set<String> acceptedHosts() { return acceptedHosts; }
    @Override public final Set<String> allowedDownloadHosts() { return downloadHosts; }

    /** The file extension a payload's ext code stands for; a letter means the same on every site that uses it. */
    static String extension(char code) {
        return switch (code) { case 'j' -> "jpg"; case 'e' -> "jpeg"; case 'g' -> "gif"; case 'w' -> "webp"; default -> "png"; };
    }

    /** {@link #expand} for one packed number: the payload {@code read} takes from it, or empty when digits are left over. */
    static Optional<String> unpack(String s, Function<Mixed, String> read) {
        return Mixed.fromBase62(s).flatMap(m -> {
            String payload = read.apply(m);
            return m.isEmpty() ? Optional.of(payload) : Optional.empty();
        });
    }
}
