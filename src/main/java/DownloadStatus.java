import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe progress snapshot and cancellation handle for a single download task.
 */
public class DownloadStatus {
    private final int id;
    private final URI uri;
    private final int maxAttempts;

    private final AtomicReference<DownloadState> state = new AtomicReference<>(DownloadState.QUEUED);
    private final AtomicLong downloadedBytes = new AtomicLong(0);
    private final AtomicLong totalBytes = new AtomicLong(-1);
    private final AtomicInteger attempt = new AtomicInteger(0);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    private volatile int lastHttpStatus = -1;
    private volatile String message = "";
    private volatile long startTimeNanos = 0;
    private volatile long endTimeNanos = 0;

    private volatile Future<?> workerFuture;
    private volatile CompletableFuture<HttpResponse<InputStream>> activeFuture;
    private volatile InputStream activeStream;

    /**
     * Creates a new status handle in the {@link DownloadState#QUEUED} state.
     *
     * @param id          1-based task identifier
     * @param uri         target URI
     * @param maxAttempts maximum number of download attempts
     */
    public DownloadStatus(int id, URI uri, int maxAttempts) {
        this.id = id;
        this.uri = uri;
        this.maxAttempts = maxAttempts;
    }

    public int getId() {
        return id;
    }

    public URI getUri() {
        return uri;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public DownloadState getState() {
        return state.get();
    }

    public void setState(DownloadState newState) {
        state.set(newState);
    }

    public long getDownloadedBytes() {
        return downloadedBytes.get();
    }

    public void setDownloadedBytes(long bytes) {
        downloadedBytes.set(bytes);
    }

    public void addDownloadedBytes(long delta) {
        downloadedBytes.addAndGet(delta);
    }

    public long getTotalBytes() {
        return totalBytes.get();
    }

    public void setTotalBytes(long total) {
        totalBytes.set(total);
    }

    public int getAttempt() {
        return attempt.get();
    }

    public void setAttempt(int currentAttempt) {
        attempt.set(currentAttempt);
    }

    public int getLastHttpStatus() {
        return lastHttpStatus;
    }

    public void setLastHttpStatus(int status) {
        this.lastHttpStatus = status;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message == null ? "" : message;
    }

    public void markStarted() {
        if (startTimeNanos == 0) {
            startTimeNanos = System.nanoTime();
        }
    }

    public void markFinished() {
        long now = System.nanoTime();
        if (startTimeNanos == 0) {
            startTimeNanos = now;
        }
        endTimeNanos = now;
    }

    public Duration getElapsedDuration() {
        if (startTimeNanos == 0) {
            return Duration.ZERO;
        }
        long end = endTimeNanos == 0 ? System.nanoTime() : endTimeNanos;
        return Duration.ofNanos(Math.max(0, end - startTimeNanos));
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public void setWorkerFuture(Future<?> future) {
        this.workerFuture = future;
        if (cancelled.get() && future != null) {
            future.cancel(true);
        }
    }

    public void setActiveFuture(CompletableFuture<HttpResponse<InputStream>> future) {
        this.activeFuture = future;
        if (cancelled.get() && future != null) {
            future.cancel(true);
        }
    }

    public void setActiveStream(InputStream stream) {
        this.activeStream = stream;
        if (cancelled.get() && stream != null) {
            closeQuietly(stream);
        }
    }

    /**
     * Requests cancellation of this download, aborting any active HTTP request, stream read,
     * or queued worker task.
     *
     * @return {@code true} if cancellation was initiated, {@code false} if already finished or cancelled
     */
    public boolean cancel() {
        if (state.get().isTerminal()) {
            return false;
        }
        if (!cancelled.compareAndSet(false, true)) {
            return false;
        }

        message = "Cancelled by user";

        // If task hasn't started yet, mark it cancelled right away
        state.compareAndSet(DownloadState.QUEUED, DownloadState.CANCELLED);

        CompletableFuture<HttpResponse<InputStream>> httpFuture = this.activeFuture;
        if (httpFuture != null) {
            httpFuture.cancel(true);
        }

        InputStream stream = this.activeStream;
        if (stream != null) {
            closeQuietly(stream);
        }

        Future<?> taskFuture = this.workerFuture;
        if (taskFuture != null) {
            taskFuture.cancel(true);
        }

        return true;
    }

    /**
     * Formats a single-line summary of the task's current progress and state.
     *
     * @return formatted progress line
     */
    public String formatProgressLine() {
        DownloadState currentState = state.get();
        long downloaded = downloadedBytes.get();
        long total = totalBytes.get();

        String progressPart;
        if (total > 0) {
            double percent = Math.min(100.0, (downloaded * 100.0) / total);
            progressPart = String.format("%5.1f%% (%s / %s)",
                    percent, formatBytes(downloaded), formatBytes(total));
        } else if (downloaded > 0 || currentState == DownloadState.RUNNING) {
            progressPart = String.format("%s / ?", formatBytes(downloaded));
        } else {
            progressPart = "-";
        }

        String speedPart = "";
        Duration elapsed = getElapsedDuration();
        if (currentState == DownloadState.RUNNING && downloaded > 0 && elapsed.toMillis() > 0) {
            double bytesPerSec = downloaded / (elapsed.toMillis() / 1000.0);
            speedPart = " @ " + formatBytes((long) bytesPerSec) + "/s";
        }

        String attemptPart = attempt.get() > 0
                ? String.format("try %d/%d", attempt.get(), maxAttempts)
                : "-";

        String extra = message.isBlank() ? "" : " | " + message;

        return String.format("[%d] %-9s | %-7s | %s%s | %s%s",
                id, currentState, attemptPart, progressPart, speedPart, uri, extra);
    }

    /**
     * Formats a byte count using B, KB, MB, or GB units.
     *
     * @param bytes size in bytes
     * @return human-readable byte size string
     */
    public static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format("%.2f MB", mb);
        }
        return String.format("%.2f GB", mb / 1024.0);
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
        }
    }
}
