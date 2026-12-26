package io.github.cjwmdev.imgprev.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class DecodeThreadTest {
    /** Ignores interrupts, like a decoder stuck in a loop. */
    static String stuckUntil(CountDownLatch latch) {
        while (true) {
            try {
                latch.await();
                return "late";
            } catch (InterruptedException e) { /* keep going */ }
        }
    }

    @Test void aStuckDecodeFailsAndTheOnesBehindItStillRun() throws Exception {
        DecodeThread decodes = new DecodeThread(200);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<String> discarded = new CompletableFuture<>();
        CompletableFuture<String> stuck = decodes.submit(() -> stuckUntil(release), discarded::complete);
        CompletableFuture<String> behind = decodes.submit(() -> "behind", r -> {});
        assertEquals("behind", behind.get(10, TimeUnit.SECONDS));
        assertInstanceOf(TimeoutException.class, assertThrows(ExecutionException.class, stuck::get).getCause());
        assertEquals("after", decodes.submit(() -> "after", r -> {}).get(10, TimeUnit.SECONDS));
        release.countDown();
        assertEquals("late", discarded.get(10, TimeUnit.SECONDS), "a result after the limit is handed over to be freed");
    }

    @Test void errorsReachTheCaller() {
        CompletableFuture<String> f = new DecodeThread(10_000).submit(() -> { throw new OutOfMemoryError("test"); }, r -> {});
        assertInstanceOf(OutOfMemoryError.class, assertThrows(ExecutionException.class, () -> f.get(10, TimeUnit.SECONDS)).getCause());
    }
}
