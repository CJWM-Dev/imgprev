package io.github.cjwmdev.imgprev.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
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
        assertInstanceOf(TimeoutException.class, failure(stuck));
        assertEquals("after", decodes.submit(() -> "after", r -> {}).get(10, TimeUnit.SECONDS));
        release.countDown();
        assertEquals("late", discarded.get(10, TimeUnit.SECONDS), "a result after the limit is handed over to be freed");
    }

    @Test void withTooManyStuckTheRestFailAtOnceUntilOneEnds() throws Exception {
        DecodeThread decodes = new DecodeThread(200);
        List<CountDownLatch> releases = new ArrayList<>();
        List<CompletableFuture<String>> stuck = new ArrayList<>(), late = new ArrayList<>();
        for (int i = 0; i < DecodeThread.MAX_STUCK; i++) {
            CountDownLatch release = new CountDownLatch(1);
            CompletableFuture<String> discarded = new CompletableFuture<>();
            releases.add(release);
            late.add(discarded);
            stuck.add(decodes.submit(() -> stuckUntil(release), discarded::complete));
        }
        CompletableFuture<String> behind = decodes.submit(() -> "behind", r -> {});
        assertInstanceOf(RejectedExecutionException.class, failure(behind), "one waiting when the last thread got stuck");
        for (CompletableFuture<String> f : stuck) assertInstanceOf(TimeoutException.class, failure(f));
        CompletableFuture<String> refused = decodes.submit(() -> "refused", r -> {});
        assertTrue(refused.isCompletedExceptionally(), "refused straight away");

        for (int i = 0; i < DecodeThread.MAX_STUCK; i++) {
            releases.get(i).countDown();
            late.get(i).get(10, TimeUnit.SECONDS);
            assertEquals("again", decodes.submit(() -> "again", r -> {}).get(10, TimeUnit.SECONDS), "its place is free");
        }
    }

    static Throwable failure(CompletableFuture<?> f) {
        return assertThrows(ExecutionException.class, () -> f.get(10, TimeUnit.SECONDS)).getCause();
    }

    @Test void errorsReachTheCaller() {
        assertInstanceOf(OutOfMemoryError.class, failure(new DecodeThread(10_000).submit(() -> { throw new OutOfMemoryError("test"); }, r -> {})));
    }
}
