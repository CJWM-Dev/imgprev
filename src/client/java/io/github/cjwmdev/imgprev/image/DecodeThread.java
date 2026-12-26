package io.github.cjwmdev.imgprev.image;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Runs decodes one at a time, each for a limited time: some malformed WebPs send the reader into an endless loop, and
 * without a limit one of those would stop every later image from loading. Java can't stop a thread, so a stuck one is
 * interrupted and abandoned, and the decodes waiting behind it move to a new thread. An abandoned thread may keep a
 * core busy, so with {@link #MAX_STUCK} of them still running, decodes fail at once until one of those ends.
 */
final class DecodeThread {
    static final int MAX_STUCK = 2;

    private final long limitMs;
    private int stuck;
    private @Nullable ExecutorService thread = start();   // null: too many stuck

    DecodeThread(long limitMs) { this.limitMs = limitMs; }

    private static ExecutorService start() { return Executors.newSingleThreadExecutor(SafeHttp.daemon("imgprev-decode")); }

    /**
     * Fails with a {@link TimeoutException} at the limit, or a {@link RejectedExecutionException} if too many are stuck;
     * a result that turns up after the limit goes to {@code discard}.
     */
    <T> CompletableFuture<T> submit(Supplier<T> decode, Consumer<T> discard) {
        Job<T> job = new Job<>(decode, discard);
        execute(job);
        return job.result;
    }

    private synchronized void execute(Job<?> job) {
        try {
            if (thread == null) throw new RejectedExecutionException("too many decodes are stuck");
            thread.execute(job);
        } catch (RejectedExecutionException | OutOfMemoryError e) {   // or no thread can be had
            job.result.completeExceptionally(e);
        }
    }

    /** {@code job} has run too long: carries on without its thread. */
    private synchronized void abandon(Job<?> job) {
        Thread runner = job.runner;
        if (runner == null || thread == null) return;   // it has just finished after all
        job.abandoned = true;
        runner.setPriority(Thread.MIN_PRIORITY);
        List<Runnable> waiting = thread.shutdownNow();
        thread = ++stuck < MAX_STUCK ? start() : null;
        for (Runnable r : waiting) execute((Job<?>) r);
    }

    private synchronized void finished(Job<?> job) {
        job.runner = null;
        if (!job.abandoned) return;
        stuck--;
        if (thread == null) thread = start();
    }

    private final class Job<T> implements Runnable {
        final CompletableFuture<T> result = new CompletableFuture<>();
        private final Supplier<T> decode;
        private final Consumer<T> discard;
        /** Guarded by the DecodeThread: set while the decode is running. */
        private @Nullable Thread runner;
        private boolean abandoned;

        Job(Supplier<T> decode, Consumer<T> discard) {
            this.decode = decode;
            this.discard = discard;
        }

        @Override public void run() {
            synchronized (DecodeThread.this) { runner = Thread.currentThread(); }
            result.whenComplete((r, err) -> { if (err instanceof TimeoutException) abandon(this); });
            result.orTimeout(limitMs, TimeUnit.MILLISECONDS);   // from here, so waiting for a turn doesn't count
            T r = null;
            Throwable failure = null;
            try { r = decode.get(); } catch (Throwable t) { failure = t; }
            finished(this);   // first, so its place is free by the time the result is out
            if (failure != null) result.completeExceptionally(failure);
            else if (!result.complete(r)) discard.accept(r);
        }
    }
}
