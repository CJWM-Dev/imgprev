package io.github.cjwmdev.imgprev.image;

import com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import javax.imageio.IIOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.spi.IIORegistry;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.jspecify.annotations.Nullable;

/**
 * GIF/PNG/APNG/JPEG/WebP bytes → frames scaled to fit a {@code maxW × maxH} box. Runs off-thread.
 * Pure Java: javax.imageio (+ the bundled TwelveMonkeys WebP reader) for decoding, plain int[] for
 * compositing/scaling (no AWT drawing, no Toolkit).
 */
public final class FrameDecoder {
    public static final int MAX_SOURCE_PX = 4096;
    /** Longer animations keep every n-th frame. */
    static final int MAX_FRAMES = 240;
    /** Pixels kept per image over all its frames (64 MB once uploaded); large, long animations are scaled down to fit. */
    static final long MAX_PIXELS = 16L << 20;
    /** Bounds compositing work for long, large animations (frames × canvas pixels). */
    static final long MAX_COMPOSITE_PIXELS = 400_000_000L;
    /**
     * An animation that takes longer than this to decode ends there, so one file can't hold up every other preview. It
     * leaves time for one more slow frame before a whole decode is given up on at 30 s, which would lose every frame.
     */
    static final long MAX_DECODE_NANOS = 20_000_000_000L;
    static final int MIN_DELAY_MS = 11, SLOW_DELAY_MS = 100;
    /** Longest a frame shows (dropped frames included), so 240 frames of end times stay well inside an int. */
    static final int MAX_DELAY_MS = 600_000;
    static final String GIF_STREAM = "javax_imageio_gif_stream_1.0", GIF_IMAGE = "javax_imageio_gif_image_1.0";

    static {
        // ImageIO's own plugin scan can't be relied on to see jars nested in a Fabric mod, so register by hand.
        IIORegistry.getDefaultInstance().registerServiceProvider(new WebPImageReaderSpi());
    }

    private FrameDecoder() {}

    /** Frames of {@code w×h} pixels, scaled from a {@code srcW×srcH} original; frame i shows for {@code delaysMs[i]}. */
    public record Frames<T>(int w, int h, int srcW, int srcH, List<T> frames, int[] delaysMs) {
        public int count() { return frames.size(); }
    }

    /**
     * Takes each finished frame as it's made, so a caller can move it elsewhere (native memory) without the decoder
     * holding every frame at once. {@code argb} is a fresh array the sink may keep or overwrite.
     */
    @FunctionalInterface
    public interface FrameSink<T> { T accept(int[] argb, int w, int h); }

    /**
     * Large stills are read subsampled, keeping at least this much box filtering on top. Measured on a 3840×1725 photo
     * into a 512 px box: 3 is 2.2× faster with 3.6× less memory and looks the same (39 dB PSNR against a full decode);
     * 2 starts to lose fine detail (34 dB), 1 aliases badly.
     */
    static final int STILL_FILTER = 3;

    enum Dispose { NONE, BACKGROUND, PREVIOUS }

    /** Where a source frame goes on the canvas, how long it shows, and what happens to it afterwards. */
    record Placement(int left, int top, int delayMs, Dispose dispose, boolean blend) {}

    @FunctionalInterface
    interface Placements { Placement at(int index) throws IOException; }

    /** Source frame {@code index}, checked with {@link #checkSize} before its pixels are decoded. */
    @FunctionalInterface
    interface SourceFrames { BufferedImage read(int index) throws IOException; }

    /**
     * The data as the readers see it. Damaged files can send a reader into a loop that Java can't stop from outside, but
     * one that keeps reading is stopped from here once the decode is out of time or its thread is interrupted.
     */
    static final class Input extends MemoryCacheImageInputStream {
        private final boolean failAtEnd;
        private final long started = System.nanoTime();
        private int reads;

        Input(InputStream data, boolean failAtEnd) {
            super(data);
            this.failAtEnd = failAtEnd;
        }

        /**
         * TwelveMonkeys' bit reader ignores the EOFException at the end of the data and hands out old bits instead, for
         * ever if need be. A whole file never needs more than it has, so running out of it is an error (one that isn't
         * ignored) once there are spare bytes for looking ahead. A cut-off file may show what's there, so it has only
         * the time limit.
         */
        static Input webp(byte[] data) {
            InputStream in = new ByteArrayInputStream(data);
            long size = 8 + Integer.toUnsignedLong(ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(4));   // from the RIFF header
            return data.length < size ? new Input(in, false) : new Input(new SequenceInputStream(in, new ByteArrayInputStream(new byte[16])), true);
        }

        @Override public int read() throws IOException { return check(super.read()); }
        @Override public int read(byte[] b, int off, int len) throws IOException { return check(super.read(b, off, len)); }

        private int check(int n) throws IIOException {
            if (n < 0 && failAtEnd) throw new IIOException("The image data ends too soon");
            if ((++reads & 0xFF) == 0 && (Thread.currentThread().isInterrupted() || System.nanoTime() - started > MAX_DECODE_NANOS))
                throw new IIOException("Decoding took too long");
            return n;
        }
    }

    /** Frames as ARGB {@code int[]}s. */
    public static Frames<int[]> decode(byte[] data, int maxW, int maxH) throws IOException {
        return decode(data, maxW, maxH, (px, w, h) -> px);
    }

    /** Fails only with a {@link MediaException} or an {@link IIOException}, however broken the data is. */
    public static <T> Frames<T> decode(byte[] data, int maxW, int maxH, FrameSink<T> sink) throws IOException {
        try (ImageInputStream in = new Input(new ByteArrayInputStream(data), false)) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new MediaException("Unsupported image format");
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                // Only GIF's metadata is needed. PNG's would be read (and unzipped) first, and any damage there would fail the image.
                reader.setInput(format.equals("webp") ? Input.webp(data) : in, false, !format.equals("gif"));
                checkSize(reader.getWidth(0), reader.getHeight(0));   // header only, before any pixels are decoded
                return switch (format) {
                    case "gif" -> gif(reader, maxW, maxH, sink);
                    case "webp" -> {
                        WebPAnimation anim = WebPAnimation.parse(data);
                        yield anim == null ? still(reader, maxW, maxH, sink) : webp(reader, anim, maxW, maxH, sink);
                    }
                    case "png" -> {
                        ApngAnimation anim = ApngAnimation.parse(data);
                        yield anim == null ? still(reader, maxW, maxH, sink) : apng(reader, anim, maxW, maxH, sink);
                    }
                    default -> still(reader, maxW, maxH, sink);
                };
            } finally {
                reader.dispose();
            }
        } catch (MediaException | IIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {   // there's no real I/O here: whatever went wrong, it was the data
            throw new IIOException("Couldn't decode the image", e);
        }
    }

    /** Large sources are read subsampled, so a phone photo never sits in memory at full size. */
    static <T> Frames<T> still(ImageReader reader, int maxW, int maxH, FrameSink<T> sink) throws IOException {
        int w = reader.getWidth(0), h = reader.getHeight(0);
        int[] size = fit(w, h, maxW, maxH);
        ImageReadParam param = reader.getDefaultReadParam();
        int step = subsampleStep(w, h, size[0], size[1]);
        if (step > 1) param.setSourceSubsampling(step, step, 0, 0);
        BufferedImage img = reader.read(0, param);
        int iw = img.getWidth(), ih = img.getHeight();
        int[] px = resize(argb(img), iw, ih, size[0], size[1]);
        return new Frames<>(size[0], size[1], w, h, List.of(sink.accept(px, size[0], size[1])), new int[] {0});
    }

    /** How many source pixels to step over when reading, leaving {@link #STILL_FILTER}× box filtering on top. */
    static int subsampleStep(int srcW, int srcH, int dstW, int dstH) {
        return Math.max(1, Math.min(srcW / dstW, srcH / dstH) / STILL_FILTER);
    }

    static <T> Frames<T> gif(ImageReader reader, int maxW, int maxH, FrameSink<T> sink) throws IOException {
        int[] screen = logicalScreen(reader);
        int total;
        try { total = reader.getNumImages(true); } catch (IOException e) { total = -1; }   // -1: unknown, read until it stops
        return animate(frames(reader), screen[0], screen[1], total, maxW, maxH, sink,
            i -> gifPlacement((IIOMetadataNode) reader.getImageMetadata(i).getAsTree(GIF_IMAGE)));
    }

    static <T> Frames<T> webp(ImageReader reader, WebPAnimation anim, int maxW, int maxH, FrameSink<T> sink) throws IOException {
        List<WebPAnimation.Frame> frames = anim.frames();
        return animate(frames(reader), anim.canvasW(), anim.canvasH(), frames.size(), maxW, maxH, sink, i -> {
            WebPAnimation.Frame f = frames.get(i);
            return new Placement(f.x(), f.y(), normalizeDelay(f.durationMs()), f.dispose() ? Dispose.BACKGROUND : Dispose.NONE, f.blend());
        });
    }

    /** Each frame is decoded as a PNG of its own; ImageIO's reader only sees an APNG's default image. */
    static <T> Frames<T> apng(ImageReader reader, ApngAnimation anim, int maxW, int maxH, FrameSink<T> sink) throws IOException {
        List<ApngAnimation.Frame> frames = anim.frames();
        SourceFrames source = i -> {
            ApngAnimation.Frame f = frames.get(i);
            checkSize(f.w(), f.h());
            // Not ImageIO.read, which copies every frame through a temporary file.
            reader.setInput(new MemoryCacheImageInputStream(new ByteArrayInputStream(anim.png(i))), true, true);
            return reader.read(0);
        };
        return animate(source, anim.canvasW(), anim.canvasH(), frames.size(), maxW, maxH, sink, i -> {
            ApngAnimation.Frame f = frames.get(i);
            Dispose dispose = switch (f.dispose()) {
                case 1 -> Dispose.BACKGROUND;
                // The spec reads a first frame's "previous" as "background": there is nothing before it to go back to.
                case 2 -> i == 0 ? Dispose.BACKGROUND : Dispose.PREVIOUS;
                default -> Dispose.NONE;
            };
            return new Placement(f.x(), f.y(), normalizeDelay(f.delayMs()), dispose, f.blend() == 1);
        });
    }

    static SourceFrames frames(ImageReader reader) {
        return i -> {
            checkSize(reader.getWidth(i), reader.getHeight(i));
            return reader.read(i);
        };
    }

    /** Composites source frames on a canvas; long animations keep every step-th frame and fold in the dropped frames' time. */
    static <T> Frames<T> animate(SourceFrames source, int cw, int ch, int total, int maxW, int maxH, FrameSink<T> sink,
                                 Placements placements) throws IOException {
        checkSize(cw, ch);
        int sourceFrames = sourceFrames(total, cw, ch);
        int step = total > 0 ? Math.ceilDiv(sourceFrames, MAX_FRAMES) : 1;
        int keep = Math.min(Math.ceilDiv(sourceFrames, step), MAX_FRAMES);
        int[] fitted = fit(cw, ch, maxW, maxH);
        int[] out = withinBudget(fitted[0], fitted[1], keep);

        int[] canvas = new int[cw * ch];
        int[] saved = null;   // the canvas before a restoreToPrevious frame
        List<T> frames = new ArrayList<>();
        int[] delays = new int[keep];
        long started = System.nanoTime(), decoded = 0;
        for (int i = 0; i < sourceFrames && !overBudget(decoded, System.nanoTime() - started); i++) {
            BufferedImage img;
            Placement p;
            try {
                img = source.read(i);
                p = placements.at(i);
            } catch (IOException | RuntimeException e) {   // the readers throw all sorts on corrupt data, and past the last frame
                if (i == 0) throw e;
                break;   // the end, or a damaged file: keep what decoded
            }
            decoded += (long) img.getWidth() * img.getHeight();
            if (p.dispose() == Dispose.PREVIOUS) {
                if (saved == null) saved = new int[canvas.length];
                System.arraycopy(canvas, 0, saved, 0, canvas.length);
            }

            paint(canvas, cw, ch, img, p.left(), p.top(), p.blend());
            if (i % step == 0) {
                if (frames.size() == keep) break;
                frames.add(sink.accept(resize(canvas, cw, ch, out[0], out[1]), out[0], out[1]));
            }
            int last = frames.size() - 1;
            delays[last] = Math.min(MAX_DELAY_MS, delays[last] + p.delayMs());   // dropped frames add to the shown one

            if (p.dispose() == Dispose.BACKGROUND) clear(canvas, cw, ch, p.left(), p.top(), img.getWidth(), img.getHeight());
            else if (p.dispose() == Dispose.PREVIOUS) System.arraycopy(saved, 0, canvas, 0, canvas.length);
        }

        return new Frames<>(out[0], out[1], cw, ch, frames, Arrays.copyOf(delays, frames.size()));
    }

    /** Source frames composited: all of them, unless a large canvas makes that more than {@link #MAX_COMPOSITE_PIXELS}. */
    static int sourceFrames(int total, int cw, int ch) {
        int budget = (int) Math.max(1, Math.min(Integer.MAX_VALUE, MAX_COMPOSITE_PIXELS / ((long) cw * ch)));
        return total > 0 ? Math.min(total, budget) : budget;   // total <= 0: unknown, read until it stops
    }

    /**
     * Stops files made to be slow, whose frames cost far more than the canvas suggests. Frames that fit their canvas
     * can't use up the pixels, as {@link #sourceFrames} has already limited them.
     */
    static boolean overBudget(long decodedPixels, long nanos) { return decodedPixels > MAX_COMPOSITE_PIXELS || nanos > MAX_DECODE_NANOS; }

    /** GIF transparency is 1-bit, so blending reduces to copying opaque pixels. */
    static Placement gifPlacement(IIOMetadataNode md) {
        IIOMetadataNode desc = child(md, "ImageDescriptor"), gce = child(md, "GraphicControlExtension");
        Dispose dispose = switch (gce == null ? "none" : gce.getAttribute("disposalMethod")) {
            case "restoreToBackgroundColor" -> Dispose.BACKGROUND;
            case "restoreToPrevious" -> Dispose.PREVIOUS;
            default -> Dispose.NONE;
        };
        return new Placement(intAttr(desc, "imageLeftPosition"), intAttr(desc, "imageTopPosition"), delayMs(gce), dispose, true);
    }

    /** GIF delays are in 1/100 s. */
    static int delayMs(IIOMetadataNode gce) { return normalizeDelay(gce == null ? 0 : intAttr(gce, "delayTime") * 10); }

    /** Like browsers, delays of 10 ms or less play at 100 ms (60 fps is 16 ms); WebP allows 4.6 hours, capped here. */
    static int normalizeDelay(int ms) { return ms < MIN_DELAY_MS ? SLOW_DELAY_MS : Math.min(ms, MAX_DELAY_MS); }

    static int[] logicalScreen(ImageReader reader) throws IOException {
        int w = 0, h = 0;
        IIOMetadata sm = reader.getStreamMetadata();
        if (sm != null) {
            IIOMetadataNode lsd = child((IIOMetadataNode) sm.getAsTree(GIF_STREAM), "LogicalScreenDescriptor");
            if (lsd != null) { w = intAttr(lsd, "logicalScreenWidth"); h = intAttr(lsd, "logicalScreenHeight"); }
        }
        // Some encoders write a screen smaller than the first frame; grow to fit it.
        return new int[] {Math.max(w, reader.getWidth(0)), Math.max(h, reader.getHeight(0))};
    }

    /**
     * The image's pixels as non-premultiplied ARGB. {@code getRGB} asks the colour model about every pixel, so the
     * layouts ImageIO's readers really return (and nothing with a padded or shared buffer) are unpacked directly.
     */
    static int[] argb(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight(), n = w * h, type = img.getType();
        byte[] b = img.getRaster().getDataBuffer() instanceof DataBufferByte buf ? buf.getData() : new byte[0];
        if (type == BufferedImage.TYPE_3BYTE_BGR && b.length == 3 * n) {
            int[] px = new int[n];
            for (int i = 0, at = 0; i < n; i++, at += 3) px[i] = 0xFF000000 | (b[at + 2] & 0xFF) << 16 | (b[at + 1] & 0xFF) << 8 | b[at] & 0xFF;
            return px;
        }
        if (type == BufferedImage.TYPE_4BYTE_ABGR && b.length == 4 * n) {
            int[] px = new int[n];
            for (int i = 0, at = 0; i < n; i++, at += 4) px[i] = b[at] << 24 | (b[at + 3] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | b[at + 1] & 0xFF;
            return px;
        }
        if (type == BufferedImage.TYPE_BYTE_INDEXED && b.length == n) {
            int[] palette = new int[256], px = new int[n];
            for (int i = 0; i < 256; i++) palette[i] = img.getColorModel().getRGB(i);
            for (int i = 0; i < n; i++) px[i] = palette[b[i] & 0xFF];
            return px;
        }
        return img.getRGB(0, 0, w, h, null, 0, w);
    }

    /** Draws a frame onto the canvas: alpha-blended (source-over) or, with {@code blend} off, replacing pixels outright. */
    static void paint(int[] canvas, int cw, int ch, BufferedImage img, int left, int top, boolean blend) {
        int w = img.getWidth(), h = img.getHeight();
        int[] px = argb(img);
        int x0 = onCanvas(left, cw), x1 = onCanvas((long) left + w, cw), y0 = onCanvas(top, ch), y1 = onCanvas((long) top + h, ch);
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int i = y * cw + x, p = px[(y - top) * w + x - left];
                canvas[i] = blend ? over(p, canvas[i]) : p;
            }
        }
    }

    /** Source-over in non-premultiplied ARGB. */
    static int over(int src, int dst) {
        int sa = src >>> 24;
        if (sa == 255) return src;
        if (sa == 0) return dst;
        int dw = (dst >>> 24) * (255 - sa) / 255;   // how much of dst shows through
        int a = sa + dw;
        int r = (((src >> 16) & 0xFF) * sa + ((dst >> 16) & 0xFF) * dw) / a;
        int g = (((src >> 8) & 0xFF) * sa + ((dst >> 8) & 0xFF) * dw) / a;
        int b = ((src & 0xFF) * sa + (dst & 0xFF) * dw) / a;
        return a << 24 | r << 16 | g << 8 | b;
    }

    static void clear(int[] canvas, int cw, int ch, int left, int top, int w, int h) {
        int x0 = onCanvas(left, cw), x1 = onCanvas((long) left + w, cw), y0 = onCanvas(top, ch), y1 = onCanvas((long) top + h, ch);
        for (int y = y0; y < y1; y++) Arrays.fill(canvas, y * cw + x0, y * cw + x1, 0);
    }

    /** A frame's edge moved onto the canvas. Edges are summed as longs: APNG offsets are any int, so adding a size can overflow. */
    static int onCanvas(long edge, int size) { return Math.clamp(edge, 0, size); }

    static void checkSize(int w, int h) throws MediaException {
        if (w == 0 || h == 0) throw new MediaException("The image is empty");
        if (w < 0 || h < 0 || w > MAX_SOURCE_PX || h > MAX_SOURCE_PX) throw new MediaException("Image too large (" + w + "×" + h + ")");
    }

    /** {@code w×h} shrunk (never enlarged) to fit inside {@code maxW×maxH}, keeping its shape. */
    public static int[] fit(int w, int h, int maxW, int maxH) {
        if (w <= maxW && h <= maxH) return new int[] {w, h};
        double s = Math.min((double) maxW / w, (double) maxH / h);
        return new int[] {Math.max(1, (int) Math.round(w * s)), Math.max(1, (int) Math.round(h * s))};
    }

    /** {@code w×h} shrunk until {@code frames} of it fit in {@link #MAX_PIXELS}. */
    static int[] withinBudget(int w, int h, int frames) {
        long pixels = (long) w * h * frames;
        if (pixels <= MAX_PIXELS) return new int[] {w, h};
        double s = Math.sqrt((double) MAX_PIXELS / pixels);
        return new int[] {Math.max(1, (int) (w * s)), Math.max(1, (int) (h * s))};
    }

    /** Box-filter downscale with alpha-weighted colour (transparent pixels don't darken edges). */
    static int[] resize(int[] src, int sw, int sh, int dw, int dh) {
        if (sw == dw && sh == dh) return src.clone();
        int[] dst = new int[dw * dh], xs = new int[dw + 1];   // output column dx starts at source column xs[dx]
        for (int dx = 0; dx <= dw; dx++) xs[dx] = (int) ((long) dx * sw / dw);
        for (int dy = 0; dy < dh; dy++) {
            int y0 = (int) ((long) dy * sh / dh), y1 = Math.max(y0 + 1, (int) ((long) (dy + 1) * sh / dh));
            for (int dx = 0; dx < dw; dx++) {
                int x0 = xs[dx], x1 = Math.max(x0 + 1, xs[dx + 1]);
                long a = 0, r = 0, g = 0, b = 0;
                for (int y = y0; y < y1; y++) {
                    for (int x = x0; x < x1; x++) {
                        int p = src[y * sw + x], pa = p >>> 24;
                        a += pa; r += (long) ((p >> 16) & 0xFF) * pa; g += (long) ((p >> 8) & 0xFF) * pa; b += (long) (p & 0xFF) * pa;
                    }
                }
                if (a == 0) continue;
                int n = (y1 - y0) * (x1 - x0);
                dst[dy * dw + dx] = div(a, n) << 24 | div(r, a) << 16 | div(g, a) << 8 | div(b, a);
            }
        }
        return dst;
    }

    /** {@code x / y}, neither negative. An int division is several times faster than a long one, and nearly every box fits. */
    static int div(long x, long y) { return (x | y) <= Integer.MAX_VALUE ? (int) x / (int) y : (int) (x / y); }

    static @Nullable IIOMetadataNode child(IIOMetadataNode parent, String name) {
        for (var n = parent.getFirstChild(); n != null; n = n.getNextSibling()) if (name.equals(n.getNodeName())) return (IIOMetadataNode) n;
        return null;
    }

    static int intAttr(@Nullable IIOMetadataNode node, String name) {
        if (node == null) return 0;
        try { return Integer.parseInt(node.getAttribute(name)); } catch (NumberFormatException e) { return 0; }
    }
}
