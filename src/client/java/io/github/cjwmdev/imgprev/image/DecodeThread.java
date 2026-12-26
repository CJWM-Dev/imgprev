package io.github.cjwmdev.imgprev.image;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs decodes one at a time, each for a limited time: some malformed WebPs send the reader into an endless loop, and
 * without a limit one of those would stop every later image from loading. Java can't stop a thread, so a stuck one is
 * interrupted and abandoned, and the decodes waiting behind it move to a new thread.
 */
final class DecodeThread {
    private final long limitMs;
    private ExecutorService thread = start();

    DecodeThread(long limitMs) { this.limitMs = limitMs; }

    private static ExecutorService start() { return Executors.newSingleThreadExecutor(SafeHttp.daemon("imgprev-decode")); }

    /** Fails with a {@link TimeoutException} at the limit; a result that turns up after that goes to {@code discard}. */
    synchronized <T> CompletableFuture<T> submit(Supplier<T> decode, Consumer<T> discard) {
        CompletableFuture<T> result = new CompletableFuture<>();
        thread.execute(() -> {
            ExecutorService mine = current();
            result.whenComplete((r, err) -> { if (err instanceof TimeoutException) replace(mine); });
            result.orTimeout(limitMs, TimeUnit.MILLISECONDS);   // from here, so waiting for a turn doesn't count
            try {
                T r = decode.get();
                if (!result.complete(r)) discard.accept(r);
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        return result;
    }

    private synchronized ExecutorService current() { return thread; }

    private synchronized void replace(ExecutorService stuck) {
        if (thread != stuck) return;
        thread = start();
        stuck.shutdownNow().forEach(thread::execute);
    }
}
