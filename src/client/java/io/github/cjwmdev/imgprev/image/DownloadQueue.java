package io.github.cjwmdev.imgprev.image;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/**
 * Decides which downloads run, so one slow site can't hold up the others. While more than one site has downloads
 * waiting or running, each site gets one at a time and the oldest download from an idle site goes next: with Discord
 * running and both Discord and Tenor waiting, Tenor starts first. A site loading on its own may run two at once;
 * more would invite the burst limits some hosts have (ImgBB answers bursts with 503).
 */
final class DownloadQueue {
    static final int MAX_RUNNING = 4;
    static final int MAX_PER_SITE_ALONE = 2;

    /** {@code run} does the download and then frees its turn; {@code fail} is for one that never got a thread. */
    private record Job(String host, Runnable run, Consumer<Throwable> fail) {}

    private final Executor executor;
    private final Deque<Job> waiting = new ArrayDeque<>();   // oldest first
    private final Map<String, Integer> running = new HashMap<>();
    private int total;

    DownloadQueue(Executor executor) { this.executor = executor; }

    /** Runs {@code task} when {@code host}'s turn comes; the future completes with its result or exception. */
    <T> CompletableFuture<T> submit(String host, Callable<T> task) {
        CompletableFuture<T> f = new CompletableFuture<>();
        Job job = new Job(host, () -> {
            try {
                f.complete(task.call());
            } catch (Throwable t) {
                if (t instanceof InterruptedException) Thread.currentThread().interrupt();
                f.completeExceptionally(t);
            } finally {
                release(host);
                startWhatCan();
            }
        }, f::completeExceptionally);
        synchronized (this) { waiting.add(job); }
        startWhatCan();
        return f;
    }

    synchronized int running() { return total; }
    synchronized int waiting() { return waiting.size(); }

    private void startWhatCan() {
        for (Job j; (j = take()) != null; ) {
            try {
                executor.execute(j.run());
            } catch (RuntimeException | Error e) {   // no thread to be had: without this its turn would never come free
                release(j.host());
                j.fail().accept(e);
            }
        }
    }

    /** Takes the next download that may start off the queue and counts it as running. */
    private synchronized @Nullable Job take() {
        Job j = total < MAX_RUNNING ? next() : null;
        if (j == null) return null;
        waiting.remove(j);
        running.merge(j.host(), 1, Integer::sum);
        total++;
        return j;
    }

    private synchronized void release(String host) {
        total--;
        running.computeIfPresent(host, (h, n) -> n > 1 ? n - 1 : null);
    }

    /** The oldest waiting download whose site is idle; or, when only one site is loading at all, its next one. */
    private @Nullable Job next() {
        for (Job j : waiting) if (!running.containsKey(j.host())) return j;
        // Every waiting download's site is running by now, so if only one site is running, it's the only one waiting too.
        Job first = waiting.peekFirst();
        return first != null && running.size() == 1 && running.get(first.host()) < MAX_PER_SITE_ALONE ? first : null;
    }
}
