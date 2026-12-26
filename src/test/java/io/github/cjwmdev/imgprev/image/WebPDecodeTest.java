package io.github.cjwmdev.imgprev.image;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.cjwmdev.imgprev.image.TestWebP.Frame;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import javax.imageio.IIOException;
import org.junit.jupiter.api.Test;

class WebPDecodeTest {
    static final int RED = 0xFFFF0000, BLUE = 0xFF0000FF, HALF_GREEN = 0x8000FF00, CLEAR = 0;

    static int px(FrameDecoder.Frames<int[]> f, int frame, int x, int y) { return f.frames().get(frame)[y * f.w() + x]; }

    static void assertArgbNear(int expected, int actual) {
        for (int shift = 0; shift < 32; shift += 8) {
            int e = (expected >>> shift) & 0xFF, a = (actual >>> shift) & 0xFF;
            assertTrue(Math.abs(e - a) <= 1, String.format("expected %08X, was %08X", expected, actual));
        }
    }

    @Test void stillLosslessIsDecodedAndScaled() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(TestWebP.still(300, 150, RED), 256, 256);
        assertEquals(256, f.w());
        assertEquals(128, f.h());
        assertEquals(1, f.count());
        assertTrue(Arrays.stream(f.frames().getFirst()).allMatch(p -> p == RED));
    }

    @Test void stillKeepsAlpha() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(TestWebP.still(4, 4, HALF_GREEN), 256, 256);
        assertEquals(HALF_GREEN, f.frames().getFirst()[0]);
    }

    @Test void animationChunksAreRead() {
        WebPAnimation a = WebPAnimation.parse(TestWebP.animated(6, 4,
            new Frame(0, 0, 6, 4, RED, 70, true, false), new Frame(2, 2, 2, 2, BLUE, 30, false, true)));
        assertNotNull(a);
        assertEquals(6, a.canvasW());
        assertEquals(4, a.canvasH());
        assertEquals(new WebPAnimation.Frame(2, 2, 2, 2, 30, false, true), a.frames().get(1));
        assertNull(WebPAnimation.parse(TestWebP.still(4, 4, RED)), "a still WebP isn't an animation");
        assertNull(WebPAnimation.parse("GIF89a......".getBytes()));
    }

    @Test void animatedCompositesBlendsAndDisposes() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(TestWebP.animated(4, 4,
            new Frame(0, 0, 4, 4, RED, 50, true, false),
            new Frame(2, 2, 2, 2, BLUE, 10, true, true),          // disposed to transparent after it shows
            new Frame(0, 0, 2, 2, HALF_GREEN, 200, true, false)   // alpha-blended over red
        ), 256, 256);
        assertEquals(3, f.count());
        assertEquals(4, f.w());
        assertArrayEquals(new int[] {50, 100, 200}, f.delaysMs());
        assertEquals(RED, px(f, 0, 3, 3));
        assertEquals(BLUE, px(f, 1, 3, 3));
        assertEquals(CLEAR, px(f, 2, 3, 3));
        assertArgbNear(0xFF7F8000, px(f, 2, 0, 0));   // 50% green over red
        assertEquals(RED, px(f, 2, 2, 0));
    }

    @Test void noBlendReplacesPixels() throws IOException {
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(TestWebP.animated(4, 4,
            new Frame(0, 0, 4, 4, RED, 100, true, false),
            new Frame(0, 0, 2, 2, HALF_GREEN, 100, false, false)), 256, 256);
        assertEquals(HALF_GREEN, px(f, 1, 0, 0));
        assertEquals(RED, px(f, 1, 3, 3));
    }

    @Test void oversizeCanvasRejected() {
        byte[] huge = TestWebP.animated(5000, 8, new Frame(0, 0, 4, 4, RED, 100, true, false));
        MediaException e = assertThrows(MediaException.class, () -> FrameDecoder.decode(huge, 256, 256));
        assertTrue(e.getMessage().startsWith("Image too large"), e.getMessage());
    }

    @Test void truncatedFileFailsCleanly() {
        byte[] full = TestWebP.animated(4, 4, new Frame(0, 0, 4, 4, RED, 100, true, false));
        byte[] cut = Arrays.copyOf(full, full.length - 6);
        assertThrows(IOException.class, () -> FrameDecoder.decode(cut, 256, 256));
    }

    /** A plain EOFException would be reported as a lost connection, and downloaded again every minute. */
    @Test void truncatedStillIsABadImageNotABadConnection() {
        byte[] full = TestWebP.still(4, 4, RED);
        for (int cut = 20; cut < full.length - 1; cut++) {
            byte[] data = Arrays.copyOf(full, cut);
            assertThrows(IIOException.class, () -> FrameDecoder.decode(data, 256, 256), "cut at " + cut);
        }
    }

    /** Found by damaging small WebPs at random: the reader never comes back from it. */
    static final String LOOPING = "524946466400000057454250565038580a000000120000000f00000f0000414e494d06000000000000000000414e4d4638000000000000"
        + "0000000f00000f0000640000005650384c200000002f0fc003045bfab390c281dff660da10892973c64b4dee0f47c4bc861535e02b";
    /** The same for a still that is cut off a byte short, which is allowed to run until its time is up. */
    static final String LOOPING_CUT_OFF = "524946461a000000574542505650384c0d0000002f00000010071063ff8888fe07";

    @Test void aWholeFileThatWouldLoopForeverIsRejectedAtOnce() {
        byte[] data = HexFormat.of().parseHex(LOOPING);
        assertTimeoutPreemptively(Duration.ofSeconds(10),
            () -> assertThrows(IIOException.class, () -> FrameDecoder.decode(data, 256, 256)));
    }

    @Test void interruptingTheThreadEndsALoop() throws InterruptedException {
        byte[] data = HexFormat.of().parseHex(LOOPING_CUT_OFF);
        Thread t = Thread.ofPlatform().daemon().start(() -> assertThrows(IIOException.class, () -> FrameDecoder.decode(data, 256, 256)));
        t.join(300);
        assertTrue(t.isAlive(), "it does loop");
        t.interrupt();
        t.join(10_000);
        assertFalse(t.isAlive());
    }

    /** One colour takes no bits per pixel, so the whole image is read at the very end of the data. */
    @Test void bigSolidImagesAreQuick() {
        byte[] data = TestWebP.still(4096, 4096, RED);
        assertTimeoutPreemptively(Duration.ofSeconds(15), () -> assertEquals(RED, FrameDecoder.decode(data, 256, 256).frames().getFirst()[0]));
    }

    /** The reader throws a NullPointerException for frame data with an ALPH chunk in a file that says it has no alpha. */
    @Test void aFrameTheReaderChokesOnFailsOrEndsTheAnimation() throws IOException {
        Frame good = new Frame(0, 0, 4, 4, RED, 100, true, false);
        byte[] second = withUndeclaredAlpha(TestWebP.animated(4, 4, good, good), 2);
        FrameDecoder.Frames<int[]> f = FrameDecoder.decode(second, 256, 256);
        assertEquals(1, f.count(), "the good frame before it is kept");
        assertEquals(RED, px(f, 0, 0, 0));
        byte[] first = withUndeclaredAlpha(TestWebP.animated(4, 4, good, good), 1);
        assertThrows(IIOException.class, () -> FrameDecoder.decode(first, 256, 256));
    }

    /** Clears VP8X's alpha flag and turns the {@code nth} frame's image data into an ALPH chunk. */
    static byte[] withUndeclaredAlpha(byte[] webp, int nth) {
        webp[20] &= ~0x10;
        for (int i = 0; i < webp.length - 4; i++) {
            if (!new String(webp, i, 4, StandardCharsets.US_ASCII).equals("VP8L") || --nth > 0) continue;
            System.arraycopy("ALPH".getBytes(StandardCharsets.US_ASCII), 0, webp, i, 4);
            webp[i + 8] = 1;   // lossless alpha, which is VP8L without its 5-byte header
            System.arraycopy(webp, i + 13, webp, i + 9, webp[i + 4] - 5);
            break;
        }
        return webp;
    }
}
