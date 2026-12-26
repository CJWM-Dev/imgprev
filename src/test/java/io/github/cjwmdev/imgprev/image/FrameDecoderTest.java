package io.github.cjwmdev.imgprev.image;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.junit.jupiter.api.Test;

class FrameDecoderTest {
    static final int RED = 0xFFFF0000, BLUE = 0xFF0000FF, GREEN = 0xFF00FF00, CLEAR = 0;

    record Frame(BufferedImage img, int left, int top, int delayCs, String disposal) {}

    static BufferedImage solid(int w, int h, int argb) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Arrays.fill(((java.awt.image.DataBufferInt) img.getRaster().getDataBuffer()).getData(), argb);   // TYPE_INT_ARGB stores ARGB as is
        return img;
    }

    static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", bos);
        return bos.toByteArray();
    }

    /** Animated GIF via ImageIO's writer; the first frame sets the logical screen size. */
    static byte[] gif(Frame... frames) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bos)) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            for (Frame f : frames) {
                ImageWriteParam p = writer.getDefaultWriteParam();
                IIOMetadata md = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(f.img()), p);
                IIOMetadataNode root = (IIOMetadataNode) md.getAsTree(FrameDecoder.GIF_IMAGE);
                IIOMetadataNode gce = FrameDecoder.child(root, "GraphicControlExtension");
                gce.setAttribute("delayTime", String.valueOf(f.delayCs()));
                gce.setAttribute("disposalMethod", f.disposal());
                IIOMetadataNode desc = FrameDecoder.child(root, "ImageDescriptor");
                desc.setAttribute("imageLeftPosition", String.valueOf(f.left()));
                desc.setAttribute("imageTopPosition", String.valueOf(f.top()));
                md.setFromTree(FrameDecoder.GIF_IMAGE, root);
                writer.writeToSequence(new IIOImage(f.img(), null, md), p);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return bos.toByteArray();
    }

    static int px(FrameDecoder.Frames<int[]> f, int frame, int x, int y) { return f.frames().get(frame)[y * f.w() + x]; }

    @Test void stillImageIsScaledToFit() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(png(solid(600, 300, RED)), 256, 256);
        assertEquals(256, f.w());
        assertEquals(128, f.h());
        assertEquals(1, f.count());
        assertTrue(Arrays.stream(f.frames().getFirst()).allMatch(p -> p == RED));
    }

    @Test void smallImagesAreNotUpscaled() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(png(solid(40, 20, BLUE)), 256, 256);
        assertEquals(40, f.w());
        assertEquals(20, f.h());
    }

    @Test void damagedPngMetadataDoesNotFailTheImage() throws IOException {
        byte[] png = png(solid(4, 4, RED));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(png, 0, 33);   // signature and IHDR
        ApngAnimation.chunk(out, "tIME", new byte[2]);   // should be 7 bytes
        out.write(png, 33, png.length - 33);
        assertEquals(RED, FrameDecoder.decode(out.toByteArray(), 256, 256).frames().getFirst()[0]);
    }

    @Test void fitsTheNarrowerSideOfTheBox() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(png(solid(600, 300, RED)), 1024, 100);
        assertEquals(200, f.w());
        assertEquals(100, f.h());
        assertEquals(600, f.srcW());
        assertEquals(300, f.srcH());
    }

    @Test void largeSourcesAreAccepted() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(png(solid(4000, 3000, RED)), 1024, 1024);   // phone photo size
        assertEquals(1024, f.w());
        assertEquals(768, f.h());
    }

    @Test void bigStillsAreReadSubsampledButComeOutTheSame() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(png(solid(4000, 3000, BLUE)), 256, 256);
        assertEquals(256, f.w());
        assertEquals(192, f.h());
        assertEquals(4000, f.srcW(), "the original size is still reported");
        assertTrue(Arrays.stream(f.frames().getFirst()).allMatch(p -> p == BLUE));
    }

    @Test void subsamplingAlwaysLeavesThreefoldFiltering() {
        assertEquals(2, FrameDecoder.subsampleStep(3840, 1725, 512, 230));
        assertEquals(5, FrameDecoder.subsampleStep(4000, 3000, 256, 192));
        assertEquals(1, FrameDecoder.subsampleStep(4000, 3000, 1024, 768), "under 6× smaller: every pixel is read");
        assertEquals(1, FrameDecoder.subsampleStep(40, 20, 40, 20));
    }

    @Test void oversizeRejectedFromHeader() throws IOException {
        byte[] wide = png(solid(5000, 2, RED));
        MediaException e = assertThrows(MediaException.class, () -> FrameDecoder.decode(wide, 256, 256));
        assertTrue(e.getMessage().startsWith("Image too large"), e.getMessage());
    }

    @Test void zeroSizedImagesAreNotCalledTooLarge() throws IOException {
        byte[] gif = gif(new Frame(solid(1, 1, RED), 0, 0, 10, "none"));
        for (int i = 0; i < gif.length; i++) {
            if (gif[i] != 0x2C) continue;   // the image descriptor: left, top, then width
            gif[i + 5] = 0;
            break;
        }
        MediaException e = assertThrows(MediaException.class, () -> FrameDecoder.decode(gif, 256, 256));
        assertEquals("The image is empty", e.getMessage());
    }

    @Test void garbageRejected() {
        MediaException e = assertThrows(MediaException.class, () -> FrameDecoder.decode("<html>nope</html>".getBytes(), 256, 256));
        assertEquals("Unsupported image format", e.getMessage());
    }

    @Test void gifCompositesOffsetsDelaysAndRestoreToBackground() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(gif(
            new Frame(solid(4, 4, RED), 0, 0, 5, "none"),
            new Frame(solid(2, 2, BLUE), 2, 2, 1, "restoreToBackgroundColor"),
            new Frame(solid(1, 1, GREEN), 0, 0, 20, "none")), 256, 256);
        assertEquals(3, f.count());
        assertEquals(4, f.w());
        assertArrayEquals(new int[] {50, 100, 200}, f.delaysMs());   // 10 ms is too fast: played at 100 ms
        assertEquals(RED, px(f, 0, 3, 3));
        assertEquals(BLUE, px(f, 1, 3, 3));
        assertEquals(RED, px(f, 1, 1, 1));
        assertEquals(CLEAR, px(f, 2, 3, 3));   // frame 1's area was cleared after it showed
        assertEquals(GREEN, px(f, 2, 0, 0));
        assertEquals(RED, px(f, 2, 1, 1));
    }

    @Test void gifRestoreToPrevious() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(gif(
            new Frame(solid(4, 4, RED), 0, 0, 10, "none"),
            new Frame(solid(4, 4, BLUE), 0, 0, 10, "restoreToPrevious"),
            new Frame(solid(1, 1, GREEN), 0, 0, 10, "none")), 256, 256);
        assertEquals(BLUE, px(f, 1, 2, 2));
        assertEquals(RED, px(f, 2, 2, 2));
        assertEquals(GREEN, px(f, 2, 0, 0));
    }

    @Test void longGifsDropFramesButKeepTotalDuration() throws IOException {
        Frame[] frames = new Frame[2 * FrameDecoder.MAX_FRAMES];
        for (int i = 0; i < frames.length; i++) frames[i] = new Frame(solid(2, 2, i % 2 == 0 ? RED : BLUE), 0, 0, 3, "none");
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(gif(frames), 256, 256);
        assertEquals(FrameDecoder.MAX_FRAMES, f.count());   // every 2nd frame
        assertTrue(Arrays.stream(f.delaysMs()).allMatch(d -> d == 60));
        assertEquals(frames.length * 30, Arrays.stream(f.delaysMs()).sum());
    }

    /** 241 frames keep every 2nd, so 121 share the pixel budget: they fit at full size, where 240 wouldn't. */
    @Test void onlyKeptFramesCountTowardsThePixelBudget() throws IOException {
        BufferedImage img = solid(300, 300, RED);
        FrameDecoder.Frames<int[]> f = FrameDecoder.animate(i -> img, 300, 300, FrameDecoder.MAX_FRAMES + 1, 1024, 1024,
            (px, w, h) -> new int[0], i -> new FrameDecoder.Placement(0, 0, 50, FrameDecoder.Dispose.NONE, true));
        assertEquals(121, f.count());
        assertEquals(300, f.w());
        assertEquals(241 * 50, Arrays.stream(f.delaysMs()).sum());
    }

    @Test void largeFramesAreAllKept() throws IOException {
        Frame[] frames = new Frame[40];
        for (int i = 0; i < frames.length; i++) frames[i] = new Frame(solid(300, 300, i % 2 == 0 ? RED : BLUE), 0, 0, 10, "none");
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(gif(frames), 1024, 1024);
        assertEquals(300, f.h());
        assertEquals(40, f.count());
        assertEquals(BLUE, px(f, 39, 299, 299));
    }

    @Test void truncatedAnimationsKeepTheFramesThatDecoded() throws IOException {
        byte[] full = gif(new Frame(solid(8, 8, RED), 0, 0, 10, "none"), new Frame(solid(8, 8, BLUE), 0, 0, 10, "none"),
            new Frame(solid(8, 8, GREEN), 0, 0, 10, "none"));
        byte[] cut = Arrays.copyOf(full, full.length - 12);   // partway through the last frame
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(cut, 256, 256);
        assertTrue(f.count() >= 2 && f.count() <= 3, "frames: " + f.count());
        assertEquals(RED, px(f, 0, 0, 0));
        assertEquals(BLUE, px(f, 1, 0, 0));
    }

    /** A preview with no frames would crash the render thread, so a first frame that won't decode must be a failure. */
    @Test void anyExceptionOnTheFirstFrameIsAFailureAndLaterOnesEndTheAnimation() throws IOException {
        for (RuntimeException e : new RuntimeException[] {new ArrayIndexOutOfBoundsException(), new NullPointerException()}) {
            assertThrows(e.getClass(), () -> animate(2, 2, 3, i -> { throw e; }));
            assertEquals(2, animate(2, 2, 3, i -> { if (i == 2) throw e; return solid(2, 2, RED); }).count());
        }
    }

    static FrameDecoder.Frames<int[]> animate(int cw, int ch, int total, FrameDecoder.SourceFrames source) throws IOException {
        return FrameDecoder.animate(source, cw, ch, total, 256, 256, (px, w, h) -> px,
            i -> new FrameDecoder.Placement(0, 0, 50, FrameDecoder.Dispose.NONE, true));
    }

    @Test void largeCanvasesCompositeFewerFrames() {
        assertEquals(500, FrameDecoder.sourceFrames(500, 480, 270), "a typical GIF keeps them all");
        assertEquals(23, FrameDecoder.sourceFrames(500, 4096, 4096), "400M canvas pixels / 16.7M per frame");
        assertEquals(1, FrameDecoder.sourceFrames(1, 4096, 4096));
        assertEquals(23, FrameDecoder.sourceFrames(-1, 4096, 4096), "unknown length: read up to the budget");
    }

    @Test void framesBiggerThanTheirCanvasCountInFull() throws IOException {
        BufferedImage big = new BufferedImage(4096, 4096, BufferedImage.TYPE_BYTE_BINARY);
        assertEquals(24, animate(1, 1, 100, i -> big).count(), "400M pixels / 16.7M per frame, and the frame that goes over");
        assertEquals(23, animate(4096, 4096, 100, i -> big).count(), "frames that fit are limited by the canvas alone");
    }

    @Test void sixtyFramesASecondIsNotTooFast() {   // GIF can't say it, APNG and WebP can
        assertEquals(16, FrameDecoder.normalizeDelay(16));
        assertEquals(11, FrameDecoder.normalizeDelay(11));
        assertEquals(100, FrameDecoder.normalizeDelay(10));
        assertEquals(100, FrameDecoder.normalizeDelay(0));
    }

    @Test void slowDecodesStop() {
        assertFalse(FrameDecoder.overBudget(FrameDecoder.MAX_COMPOSITE_PIXELS, FrameDecoder.MAX_DECODE_NANOS));
        assertTrue(FrameDecoder.overBudget(0, FrameDecoder.MAX_DECODE_NANOS + 1));
    }

    @Test void bigLongAnimationsShrinkToThePixelBudget() {
        int[] size = FrameDecoder.withinBudget(1000, 500, FrameDecoder.MAX_FRAMES);
        assertTrue((long) size[0] * size[1] * FrameDecoder.MAX_FRAMES <= FrameDecoder.MAX_PIXELS, size[0] + "×" + size[1]);
        assertTrue(size[0] > 300, "still well above the old 256 px cap: " + size[0]);
        assertEquals(2.0, (double) size[0] / size[1], 0.01);
        assertArrayEquals(new int[] {480, 270}, FrameDecoder.withinBudget(480, 270, 100));   // a typical GIF fits as is
    }

    @Test void pixelsMatchGetRgbForEveryLayout() {
        java.util.Random random = new java.util.Random(1);
        for (int type = BufferedImage.TYPE_INT_RGB; type <= BufferedImage.TYPE_BYTE_INDEXED; type++) {
            BufferedImage img = new BufferedImage(37, 11, type);
            for (int i = 0; i < 37 * 11; i++) img.setRGB(i % 37, i / 37, random.nextInt());
            assertArrayEquals(img.getRGB(0, 0, 37, 11, null, 0, 37), FrameDecoder.argb(img), "type " + type);
            BufferedImage part = img.getSubimage(3, 2, 20, 5);   // shares the bigger image's buffer
            assertArrayEquals(part.getRGB(0, 0, 20, 5, null, 0, 20), FrameDecoder.argb(part), "part of type " + type);
        }
    }

    /** Sums over a box this big don't fit an int: one white pixel in 16.7M opaque black ones, then all white. */
    @Test void hugeBoxesDontOverflow() {
        int[] src = new int[4096 * 4096];
        Arrays.fill(src, 0xFF000000);
        src[0] = 0xFFFFFFFF;
        assertArrayEquals(new int[] {0xFF000000}, FrameDecoder.resize(src, 4096, 4096, 1, 1));
        Arrays.fill(src, 0xFFFFFFFF);
        assertArrayEquals(new int[] {0xFFFFFFFF}, FrameDecoder.resize(src, 4096, 4096, 1, 1));
    }

    @Test void downscaleWeightsColourByAlpha() {
        int[] out = FrameDecoder.resize(new int[] {0xFFFFFFFF, 0x00000000}, 2, 1, 1, 1);
        assertEquals(127, out[0] >>> 24);
        assertEquals(0xFFFFFF, out[0] & 0xFFFFFF);   // the transparent black pixel doesn't darken it
    }
}
