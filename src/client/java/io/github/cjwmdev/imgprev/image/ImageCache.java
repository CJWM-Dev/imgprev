package io.github.cjwmdev.imgprev.image;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.cjwmdev.imgprev.ImgPrevClient;
import io.github.cjwmdev.imgprev.token.ResolvedMedia;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import javax.imageio.IIOException;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

/**
 * Hover-driven image cache bounded by a byte budget (LRU). Render thread only: downloads and decodes run on
 * background pools and post their results back to the render thread.
 */
public final class ImageCache {
    public enum State { LOADING, READY, FAILED }

    /** A failure that might clear up (timeouts, connection trouble, server errors) is tried again after this long. */
    public static final long RETRY_MS = 60_000;
    /** A load taking longer than this shows a "still loading" message instead of the plain one. */
    public static final long SLOW_MS = 5_000;
    /** Loads (download + decode) running at once. More hovers wait for a slot, so sweeping the cursor over chat can't queue them all. */
    static final int MAX_LOADING = 4;
    /** An image asked for this recently is probably still on screen. */
    static final long ON_SCREEN_MS = 1_000;
    /** Entries kept without a texture (failed links) before the oldest are forgotten. */
    static final int MAX_EMPTY = 256;
    /** A preview is loaded again at the bigger size once its pixel box has grown this much (GUI scale, window size). */
    static final double UPGRADE_RATIO = 1.25;
    /**
     * A decode still going after 30 s is given up on; the largest GIFs allowed take about 6 s. This is the backstop:
     * FrameDecoder has a 20 s limit of its own, which comes first where it can and keeps the frames decoded so far.
     */
    static final DecodeThread DECODE = new DecodeThread(30_000);

    public static final class Entry {
        private State state = State.LOADING;
        private @Nullable AnimatedTexture texture;
        private String error = "";
        private long failedAt;
        /** When its load started; -1 for {@link #WAITING}, which hasn't. */
        private long startedAt = -1;
        /** When it was last wanted, and whether ever by a hover or the viewer rather than just images in chat. */
        private long askedAt;
        private boolean hovered;
        /** Source size, and the box it was loaded to fit. */
        private int srcW, srcH;
        private @Nullable Box box;
        private boolean upgrading;
        /** After loading it bigger failed: when to try that again. */
        private long upgradeAfter = Long.MIN_VALUE;
        /** Whether a failure is worth trying again; and which try this is, from 1. */
        private boolean retryable;
        /** Failed only because the images on screen had used up the memory budget. */
        private boolean noRoom;
        private int attempt = 1;

        public State state() { return state; }
        public @Nullable AnimatedTexture texture() { return texture; }
        public String error() { return error; }
        public int attempt() { return attempt; }
        /** The image's own size in pixels, before it was scaled to fit; 0 until it's loaded. */
        public int srcW() { return srcW; }
        public int srcH() { return srcH; }
    }

    /** The space an image is shown in: {@code w×h} GUI units, at {@code scale} pixels per unit. */
    record Box(int w, int h, int scale) {
        int pxW() { return w * scale; }
        int pxH() { return h * scale; }
    }

    /** Why a load failed, in words for the player, and whether trying again later might work. */
    record Failure(String message, boolean retry) {
        static Failure retry(String message) { return new Failure(message, true); }
        static Failure permanent(String message) { return new Failure(message, false); }
    }

    /** Handed out while every load slot is busy; the next frame's hover asks again. */
    static final Entry WAITING = new Entry();

    /** One load's result: frame sizes and timings, with the pixels already in native memory. */
    public record Decoded(int w, int h, int srcW, int srcH, int[] delaysMs, NativeImage[] images) {}

    @FunctionalInterface
    public interface Loader { CompletableFuture<Decoded> load(ResolvedMedia m, int pxW, int pxH); }

    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();   // least recently hovered first
    private final Loader loader;
    private final Executor renderThread;
    private final LongSupplier clock, budget;
    private long usedBytes;
    private int loading;

    public ImageCache() {
        this(ImageCache::download, r -> Minecraft.getInstance().execute(r), Util::getMillis, () -> ImgPrevClient.CONFIG.cacheBudgetBytes());
    }

    ImageCache(Loader loader, Executor renderThread, LongSupplier clock, LongSupplier budget) {
        this.loader = loader;
        this.renderThread = renderThread;
        this.clock = clock;
        this.budget = budget;
    }

    /**
     * Called every frame while a preview is hovered. FAILED entries are kept so dead links aren't refetched each frame;
     * a failure that might clear up is tried again once {@link #RETRY_MS} has passed, by itself if the preview is still
     * hovered, otherwise the next time it is (nothing downloads in the background unasked). A new load fits the image
     * in {@code boxW×boxH} GUI units, decoded at {@code guiScale} pixels per unit.
     */
    public Entry getOrStart(ResolvedMedia m, int boxW, int boxH, int guiScale) { return getOrStart(m, boxW, boxH, guiScale, true); }

    /**
     * {@code upgrade} false: a loaded image is used at whatever size it has, never re-decoded for this box. Images in
     * chat ask this way, so they and the hover preview (a different box) don't keep replacing each other's texture. Nor
     * do they take memory from other images on screen: chat asks for all of its images every frame, so if they didn't
     * all fit, each one loaded would push out another, to be downloaded again next frame. Those that don't fit fail.
     */
    public Entry getOrStart(ResolvedMedia m, int boxW, int boxH, int guiScale, boolean upgrade) {
        String key = m.key();
        Box box = new Box(boxW, boxH, guiScale);
        Entry e = entries.get(key);
        if (e != null) {
            entries.putLast(key, e);   // now the most recently hovered
            e.askedAt = clock.getAsLong();
            e.hovered |= upgrade;
            boolean retry = secondsUntilRetry(e) == 0 || upgrade && e.noRoom;
            if (!retry) {
                if (upgrade && loading < MAX_LOADING && wantsUpgrade(e, box) && e.askedAt >= e.upgradeAfter) {
                    e.upgrading = true;
                    start(m, new Entry(), e, box, true);
                }
                return e;
            }
            if (loading >= MAX_LOADING) return e;
        } else if (loading >= MAX_LOADING) {
            return WAITING;
        }
        Entry fresh = new Entry();
        if (e != null) fresh.attempt = e.attempt + 1;
        entries.put(key, fresh);
        start(m, fresh, null, box, upgrade);
        trimEmpty();
        return fresh;
    }

    /** Read-only: unlike {@link #getOrStart}, doesn't count as a hover. */
    public @Nullable Entry peek(String key) { return entries.get(key); }
    public int size() { return entries.size(); }
    public long usedBytes() { return usedBytes; }
    int loading() { return loading; }

    public void clear() {
        for (Entry e : entries.values()) if (e.texture != null) e.texture.release();
        entries.clear();
        usedBytes = 0;
    }

    /** Bigger box than it was decoded for, which the image would fill better, and the pixel budget wasn't what limited it. */
    static boolean wantsUpgrade(Entry e, Box box) {
        if (e.state != State.READY || e.upgrading || e.texture == null || e.box == null) return false;
        if (box.pxW() < e.box.pxW() * UPGRADE_RATIO && box.pxH() < e.box.pxH() * UPGRADE_RATIO) return false;
        int[] fitted = FrameDecoder.fit(e.srcW, e.srcH, e.box.pxW(), e.box.pxH());
        int[] bigger = FrameDecoder.fit(e.srcW, e.srcH, box.pxW(), box.pxH());   // smaller if only the other side of the box grew
        return (bigger[0] > fitted[0] || bigger[1] > fitted[1]) && e.texture.textureW() == fitted[0];
    }

    /** Whole seconds until a failed load is tried again (0: now); -1 when it failed for good or hasn't failed. */
    public long secondsUntilRetry(Entry e) {
        if (e.state != State.FAILED || !e.retryable) return -1;
        return Math.max(0, Math.ceilDiv(RETRY_MS - (clock.getAsLong() - e.failedAt), 1000));
    }

    /** Still loading after {@link #SLOW_MS}: the tooltip says so, so a slow site doesn't look stuck. */
    public boolean isSlow(Entry e) {
        return e.state == State.LOADING && e.startedAt >= 0 && clock.getAsLong() - e.startedAt > SLOW_MS;
    }

    private void start(ResolvedMedia m, Entry target, @Nullable Entry replacing, Box box, boolean hovered) {
        loading++;
        target.box = box;
        target.hovered = hovered;
        target.startedAt = target.askedAt = clock.getAsLong();
        CompletableFuture<Decoded> f;
        try { f = loader.load(m, box.pxW(), box.pxH()); } catch (RuntimeException ex) { f = CompletableFuture.failedFuture(ex); }
        f.whenComplete((d, err) -> renderThread.execute(() -> finish(m, target, replacing, d, err)));
    }

    private void finish(ResolvedMedia m, Entry target, @Nullable Entry replacing, @Nullable Decoded d, @Nullable Throwable err) {
        loading--;
        Entry current = entries.get(m.key());
        if (current != (replacing != null ? replacing : target)) {   // cleared or replaced while loading
            if (d != null) AnimatedTexture.close(d.images());
            return;
        }
        if (err != null || d == null) {
            Failure failure = describe(m, err);
            if (replacing != null) {   // keep the smaller preview
                replacing.upgrading = false;
                replacing.upgradeAfter = failure.retry() ? clock.getAsLong() + RETRY_MS : Long.MAX_VALUE;
                return;
            }
            fail(target, failure);
            ImgPrevClient.LOG.debug("Preview {} failed: {}", m.key(), String.valueOf(err));
            return;
        }
        int[] display = FrameDecoder.fit(d.srcW(), d.srcH(), target.box.w(), target.box.h());   // GUI units; the texture has up to scale× the pixels
        target.texture = new AnimatedTexture(m.key(), d.w(), d.h(), d.delaysMs(), d.images(), display[0], display[1]);
        target.state = State.READY;
        target.srcW = d.srcW();
        target.srcH = d.srcH();
        usedBytes += target.texture.bytes();
        if (replacing != null) {
            target.askedAt = replacing.askedAt;
            entries.replace(m.key(), target);
            AnimatedTexture old = replacing.texture;
            if (old != null) {
                old.release();
                usedBytes -= old.bytes();
            }
        }
        evictOverBudget(target);
    }

    private void fail(Entry e, Failure why) {
        e.state = State.FAILED;
        e.error = why.message();
        e.retryable = why.retry();
        e.failedAt = clock.getAsLong();
    }

    /**
     * Releases least-recently-hovered textures until under budget. The one just loaded stays if it was hovered or is the
     * only one; if it's just for chat, it makes way for the images already on screen (see {@link #getOrStart}).
     */
    private void evictOverBudget(Entry keep) {
        long limit = budget.getAsLong(), now = clock.getAsLong();
        Iterator<Entry> it = entries.values().iterator();
        while (usedBytes > limit && it.hasNext()) {
            Entry old = it.next();
            if (old == keep || old.texture == null || !keep.hovered && now - old.askedAt < ON_SCREEN_MS) continue;
            old.texture.release();
            usedBytes -= old.texture.bytes();
            it.remove();
        }
        AnimatedTexture added = keep.texture;
        if (keep.hovered || added == null || usedBytes <= limit || usedBytes == added.bytes()) return;
        added.release();
        usedBytes -= added.bytes();
        keep.texture = null;
        keep.noRoom = true;
        fail(keep, Failure.retry("Image memory is full"));
    }

    /** Forgets the oldest failed entries once there are more than {@link #MAX_EMPTY}. */
    private void trimEmpty() {
        int empty = 0;
        for (Entry e : entries.values()) if (e.state == State.FAILED) empty++;
        Iterator<Entry> it = entries.values().iterator();
        while (empty > MAX_EMPTY && it.hasNext()) {
            if (it.next().state == State.FAILED) {
                it.remove();
                empty--;
            }
        }
    }

    /** Download, decode, and copy into native memory; runs on the download pool and the decode thread. */
    static CompletableFuture<Decoded> download(ResolvedMedia m, int pxW, int pxH) {
        int maxBytes = ImgPrevClient.CONFIG.maxDownloadBytes();
        URI uri;
        try { uri = m.codec().mediaUri(m.payload()); } catch (RuntimeException ex) { return CompletableFuture.failedFuture(ex); }
        return SafeHttp.get(uri, m.codec().allowedDownloadHosts(), maxBytes, "image/")
            .thenCompose(bytes -> DECODE.submit(() -> decode(bytes, pxW, pxH), d -> AnimatedTexture.close(d.images())));
    }

    /** Decodes straight into native images, one frame at a time; nothing is left allocated if it fails partway. */
    static Decoded decode(byte[] bytes, int maxW, int maxH) {
        List<NativeImage> made = new ArrayList<>();
        try {
            FrameDecoder.Frames<NativeImage> f = FrameDecoder.decode(bytes, maxW, maxH, (px, w, h) -> {
                NativeImage img = toImage(px, w, h);
                made.add(img);
                return img;
            });
            return new Decoded(f.w(), f.h(), f.srcW(), f.srcH(), f.delaysMs(), f.frames().toArray(NativeImage[]::new));
        } catch (IOException ex) {
            made.forEach(NativeImage::close);
            throw new CompletionException(ex);
        } catch (RuntimeException | Error ex) {
            made.forEach(NativeImage::close);
            throw ex;
        }
    }

    /**
     * ARGB pixels into a native RGBA image. A bulk copy through the raw pointer measured no faster (about 4 ms per
     * 2048×2048 frame either way), so this keeps NativeImage's bounds-checked setPixel.
     */
    static NativeImage toImage(int[] argb, int w, int h) {
        NativeImage img = new NativeImage(w, h, false);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) img.setPixel(x, y, argb[y * w + x]);   // ARGB in
        return img;
    }

    static Failure describe(ResolvedMedia m, @Nullable Throwable err) {
        String site = m.codec().siteName();
        return switch (err == null ? null : SafeHttp.unwrap(err)) {
            case MediaException e -> Failure.permanent(e.getMessage());
            case SafeHttp.HttpStatusException e -> status(m, site, e.status);
            case HttpConnectTimeoutException e -> Failure.retry("Couldn't connect to " + site + " in time");
            case HttpTimeoutException e when SafeHttp.STALLED.equals(e.getMessage()) -> Failure.retry(site + " stopped sending the image");
            case HttpTimeoutException e when SafeHttp.TOO_LONG.equals(e.getMessage()) -> Failure.retry(site + " took too long to send the image");
            case HttpTimeoutException e -> Failure.retry(site + " took too long to answer");
            case UnknownHostException e -> Failure.retry("Couldn't find " + site + ". Check your connection");
            case ConnectException e -> Failure.retry("Couldn't connect to " + site + ". Check your connection");
            case IIOException e -> Failure.permanent("Couldn't read the image");
            case TimeoutException e -> Failure.permanent("Couldn't read the image");   // the decoder got stuck, and would again
            case RejectedExecutionException e -> Failure.retry("Couldn't start loading the image");
            case OutOfMemoryError e -> Failure.retry("Not enough memory to load the image");   // for its thread or its pixels
            case IOException e -> Failure.retry("Lost the connection to " + site);
            case InterruptedException e -> Failure.retry("Loading was interrupted");
            case null, default -> Failure.permanent("Couldn't load the image");
        };
    }

    private static Failure status(ResolvedMedia m, String site, int status) {
        return m.codec().statusMessage(status).map(Failure::permanent).orElseGet(() -> switch (status) {
            case 404, 410 -> Failure.permanent("Image not found");
            case 429 -> Failure.retry(site + " is limiting requests");
            default -> status >= 500 ? Failure.retry(site + " is having problems (HTTP " + status + ")")
                : Failure.permanent(site + " refused the image (HTTP " + status + ")");
        });
    }
}
