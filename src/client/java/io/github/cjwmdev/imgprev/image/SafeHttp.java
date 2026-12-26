package io.github.cjwmdev.imgprev.image;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.loader.api.FabricLoader;
import org.jspecify.annotations.Nullable;

/**
 * HTTPS GETs that never leave a site's host allowlist. Pure Java (java.net.http). Every download is bounded in time by
 * limits kept here, not by HttpRequest.timeout: that stops at the headers on Java 25 but covers the body too on Java 26.
 */
public final class SafeHttp {
    public static final String USER_AGENT = "ImgPrev/" + modVersion() + " (Minecraft mod)";
    static final String BLOCKED = "Blocked: download left the site's servers";
    static final int MAX_REDIRECTS = 3;
    /** Bodies of redirects and errors are read up to this much, then dropped. */
    static final int DISCARD_BYTES = 64 << 10;
    /** The most set aside for a body on its Content-Length alone; beyond this, room is made as bytes arrive. */
    static final int FIRST_BYTES = 1 << 20;
    /** Each wait gets 30 s before the download counts as failed; image CDNs have been seen taking 20 s or more just to connect. */
    static final Duration WAIT = Duration.ofSeconds(30);
    /** The wait for headers includes connecting, so it gets a second more: a connect timeout then always reports itself. */
    static final Timeouts TIMEOUTS = new Timeouts(WAIT.plusSeconds(1), WAIT, Duration.ofSeconds(120));
    static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(WAIT).build();
    /** Shares the download threads out between sites; see {@link DownloadQueue}. */
    static final DownloadQueue QUEUE = new DownloadQueue(Executors.newCachedThreadPool(daemon("imgprev-dl")));
    /** Messages of the {@link HttpTimeoutException}s for a body that stops arriving, or that takes too long in all. */
    static final String STALLED = "download stalled", TOO_LONG = "download took too long";

    private SafeHttp() {}

    /**
     * {@code response}: from sending the request to its headers. {@code idle}: longest gap while the body arrives.
     * {@code total}: the whole download, redirects included.
     */
    record Timeouts(Duration response, Duration idle, Duration total) {}

    /** Throws when a hop isn't allowed. */
    @FunctionalInterface
    interface HostCheck { void check(URI u) throws MediaException; }

    public static final class HttpStatusException extends IOException {
        public final int status;
        public HttpStatusException(int status) { super("HTTP " + status); this.status = status; }
    }

    /** Redirects are followed by hand and every hop must be HTTPS on {@code allowedHosts}. */
    public static CompletableFuture<byte[]> get(URI uri, Set<String> allowedHosts, int maxBytes, String contentTypePrefix) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return QUEUE.submit(host, () -> fetch(HTTP, u -> checkHost(u, allowedHosts), uri, maxBytes, contentTypePrefix, TIMEOUTS));
    }

    static byte[] fetch(HttpClient client, HostCheck hosts, URI uri, int maxBytes, String contentTypePrefix, Timeouts limits)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + limits.total().toNanos();
        URI cur = uri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            hosts.check(cur);
            HttpRequest req = HttpRequest.newBuilder(cur).header("User-Agent", USER_AGENT).GET().build();
            AtomicReference<CappedBody> body = new AtomicReference<>();
            HttpResponse<byte[]> r = await(client.sendAsync(req, info -> {
                body.set(CappedBody.forResponse(info, maxBytes, contentTypePrefix));
                return body.get();
            }), body, limits, deadline);
            int status = r.statusCode();
            if (status / 100 == 3) {
                try {
                    cur = cur.resolve(r.headers().firstValue("location").orElseThrow(() -> new MediaException("Bad redirect")));
                } catch (IllegalArgumentException e) {   // not a URI at all
                    throw new MediaException("Bad redirect");
                }
                continue;
            }
            if (status != 200) throw new HttpStatusException(status);
            return r.body();
        }
        throw new MediaException("Too many redirects");
    }

    /**
     * Waits for the response, giving up when its headers take too long, its body stalls or the deadline passes. A
     * redirect or error whose body stalls still counts: only its status and headers matter.
     */
    private static <T> HttpResponse<T> await(CompletableFuture<HttpResponse<T>> f, AtomicReference<CappedBody> body, Timeouts limits,
                                             long deadline) throws IOException, InterruptedException {
        long idle = limits.idle().toNanos(), headersBy = System.nanoTime() + limits.response().toNanos();
        try {
            while (true) {
                CappedBody b = body.get();
                long now = System.nanoTime();
                // With no body yet, a full idle period is safe to sleep: one that starts meanwhile can't have stalled by then.
                long left = b == null ? Math.min(idle, headersBy - now) : idle - (now - b.lastProgress);
                if (deadline - now <= 0) throw new HttpTimeoutException(TOO_LONG);
                if (left <= 0) {
                    if (b == null) throw new HttpTimeoutException("no answer");
                    if (b.keep) throw new HttpTimeoutException(STALLED);
                    b.discard();
                    left = idle;
                }
                try {
                    return f.get(Math.min(left, deadline - now), TimeUnit.NANOSECONDS);
                } catch (TimeoutException e) {
                    // look again: bytes may have arrived since
                }
            }
        } catch (ExecutionException e) {
            Throwable t = unwrap(e);
            throw t instanceof IOException io ? io : new IOException(t);
        } finally {
            if (!f.isDone()) f.cancel(true);   // closes the connection, also when this thread is interrupted
        }
    }

    /** The cause under any {@link CompletionException}/{@link ExecutionException} wrappers. */
    public static Throwable unwrap(Throwable err) {
        Throwable t = err;
        while ((t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null) t = t.getCause();
        return t;
    }

    static void checkHost(URI u, Set<String> allowedHosts) throws MediaException {
        String host = u.getHost() == null ? null : u.getHost().toLowerCase(Locale.ROOT);
        boolean ok = "https".equalsIgnoreCase(u.getScheme()) && host != null && allowedHosts.contains(host)
            && (u.getPort() == -1 || u.getPort() == 443) && u.getRawUserInfo() == null;
        if (!ok) throw new MediaException(BLOCKED);
    }

    static MediaException tooLarge(int maxBytes) { return new MediaException("File too large (over " + Math.ceilDiv(maxBytes, 1 << 20) + " MB)"); }

    public static ThreadFactory daemon(String name) {
        AtomicInteger n = new AtomicInteger();
        return r -> { Thread t = new Thread(r, name + "-" + n.incrementAndGet()); t.setDaemon(true); return t; };
    }

    private static String modVersion() {
        try {
            return FabricLoader.getInstance().getModContainer("imgprev").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
        } catch (RuntimeException | LinkageError e) {
            return "dev";   // unit tests run without a loader
        }
    }

    /**
     * Collects a body up to a cap, noting when bytes last arrived. A 200 with the wrong type or a declared length over
     * the cap fails before any of the body is read; the bodies of redirects and errors are dropped.
     */
    static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int max;
        private final boolean keep;
        private final @Nullable IOException failure;
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        /** The Content-Length, or {@code max} when there isn't a usable one: where {@code buf} stops growing if it was true. */
        private final int expected;
        private byte[] buf;
        private volatile Flow.@Nullable Subscription subscription;
        private int total;
        volatile long lastProgress = System.nanoTime();

        private CappedBody(int max, boolean keep, @Nullable IOException failure, long length) {
            this.max = max;
            this.keep = keep;
            this.failure = failure;
            this.expected = length > 0 && length <= max ? (int) length : max;
            this.buf = new byte[keep && failure == null ? Math.min(expected, length > 0 ? FIRST_BYTES : 1 << 16) : 0];
        }

        static CappedBody forResponse(HttpResponse.ResponseInfo info, int maxBytes, String contentTypePrefix) {
            if (info.statusCode() != 200) return new CappedBody(DISCARD_BYTES, false, null, 0);
            String type = info.headers().firstValue("content-type").orElse("").toLowerCase(Locale.ROOT);
            long length = info.headers().firstValueAsLong("content-length").orElse(-1);
            IOException bad = !type.startsWith(contentTypePrefix) ? new MediaException(contentTypePrefix.equals("image/") ? "Not an image" : "Unexpected response")
                : length > maxBytes ? tooLarge(maxBytes) : null;
            return new CappedBody(maxBytes, true, bad, length);
        }

        @Override public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            if (failure != null) fail(failure);
            else s.request(1);
        }

        @Override public void onNext(List<ByteBuffer> items) {
            lastProgress = System.nanoTime();
            for (ByteBuffer b : items) {
                int n = b.remaining();
                if (n > max - total) {
                    if (keep) fail(tooLarge(max));
                    else discard();
                    return;
                }
                if (keep) {
                    if (n > buf.length - total) buf = Arrays.copyOf(buf, capacity(total + n));
                    b.get(buf, total, n);
                }
                total += n;
            }
            Flow.@Nullable Subscription s = subscription;
            if (s != null) s.request(1);
        }

        /** Doubles, but stops at the declared length, so a body that keeps to it ends up in an array of exactly its size. */
        private int capacity(int needed) {
            int doubled = (int) Math.min(max, 2L * buf.length);
            return Math.max(needed, needed <= expected ? Math.min(doubled, expected) : doubled);
        }

        @Override public void onError(Throwable t) {
            if (keep) result.completeExceptionally(t);
            else result.complete(null);   // the status is what counts, not how the rest of its page went
        }

        @Override public void onComplete() { result.complete(!keep ? null : total == buf.length ? buf : Arrays.copyOf(buf, total)); }
        @Override public CompletionStage<byte[]> getBody() { return result; }

        void fail(Throwable t) {
            if (result.completeExceptionally(t)) cancel();
        }

        /** Enough of an unwanted body: stop reading it. */
        private void discard() {
            if (result.complete(null)) cancel();
        }

        private void cancel() {
            Flow.@Nullable Subscription s = subscription;
            if (s != null) s.cancel();
        }
    }
}
