package io.github.cjwmdev.imgprev.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

class ImageTooltipTest {
    /** The preview box for a {@code maxDrawPx} of 256, on a screen big enough not to limit it. */
    static int[] box(double scale) {
        int max = (int) Math.round(256 * scale);
        return new int[] {max, max};
    }

    @Test void theScaleAppliesOnce() {
        assertArrayEquals(new int[] {256, 128}, ImageTooltip.size(1000, 500, 1, box(1)));
        assertArrayEquals(new int[] {128, 64}, ImageTooltip.size(1000, 500, 0.5, box(0.5)), "half the size at 50%, not a quarter");
        assertArrayEquals(new int[] {512, 256}, ImageTooltip.size(1000, 500, 2, box(2)));
    }

    @Test void smallImagesScaleToo() {
        assertArrayEquals(new int[] {100, 40}, ImageTooltip.size(100, 40, 1, box(1)), "never enlarged at 100%");
        assertArrayEquals(new int[] {50, 20}, ImageTooltip.size(100, 40, 0.5, box(0.5)));
        assertArrayEquals(new int[] {200, 80}, ImageTooltip.size(100, 40, 2, box(2)));
        assertArrayEquals(new int[] {1, 1}, ImageTooltip.size(1, 1, 0.25, box(0.25)), "never vanishes");
    }
}
