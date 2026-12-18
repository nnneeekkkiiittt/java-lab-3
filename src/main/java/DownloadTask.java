import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import javax.net.ssl.SSLException;

/**
 * Executes a single HTTP download using {@link HttpClient}, with retry backoff
 * on transient
 * errors, atomic {@code .part} file handling, and cancellation support.
 */
public class DownloadTask {
    private static final String USER_AGENT = "Mozilla/5.0 (compatible; Lab3Downloader/1.0)";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    private static final long BASE_BACKOFF_MS = 1_000L;
    private static final long MAX_BACKOFF_MS = 30_000L;
    private static final int BUFFER_SIZE = 8192;
    private static final Set<Integer> RETRYABLE_STATUS_CODES = Set.of(408, 429, 500, 502, 503, 504);

    private final HttpClient httpClient;
    private final DownloadStatus status;
    private final Path outputDir;
    private final Set<String> reservedFileNames;

    /**
     * Creates a task for downloading a single URI tracked by {@code status}.
     *
     * @param httpClient        shared HTTP client instance
     * @param status            live progress and cancellation handle
     * @param outputDir         destination directory for downloaded files
     * @param reservedFileNames thread-safe set used to avoid file name collisions
     */
    public DownloadTask(HttpClient httpClient,
            DownloadStatus status,
            Path outputDir,
            Set<String> reservedFileNames) {
        this.httpClient = httpClient;
        this.status = status;
        this.outputDir = outputDir;
        this.reservedFileNames = reservedFileNames;
    }

    /**
     * Runs the download with retries until completion, permanent failure, or
     * cancellation.
     *
     * @return immutable result summary for the task
     */
    public DownloadResult execute() {
        status.markStarted();

        if (status.isCancelled() || Thread.currentThread().isInterrupted()) {
            return finish(DownloadState.CANCELLED, "Cancelled by user", null);
        }

        try {
            Files.createDirectories(outputDir);
        } catch (IOException e) {
            return finish(DownloadState.FAILED, "Failed to create output directory: " + e.getMessage(), null);
        }

        String fileName = FileNames.reserveUnique(status.getUri(), reservedFileNames);
        Path destination = outputDir.resolve(fileName);
        Path partFile = outputDir.resolve(fileName + ".part");

        int maxAttempts = status.getMaxAttempts();
        String lastError = "Unknown error";

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            if (status.isCancelled() || Thread.currentThread().isInterrupted()) {
                return finish(DownloadState.CANCELLED, "Cancelled by user", null);
            }

            status.setAttempt(attempt);
            status.setDownloadedBytes(0);
            status.setTotalBytes(-1);
            status.setState(DownloadState.RUNNING);
            status.setMessage(attempt > 1 ? "Retrying..." : "");

            InputStream bodyStream = null;
            boolean completed = false;

            try {
                HttpRequest request = HttpRequest.newBuilder(status.getUri())
                        .GET()
                        .timeout(REQUEST_TIMEOUT)
                        .header("User-Agent", USER_AGENT)
                        .build();

                CompletableFuture<HttpResponse<InputStream>> httpFuture = httpClient.sendAsync(request,
                        HttpResponse.BodyHandlers.ofInputStream());
                status.setActiveFuture(httpFuture);

                if (status.isCancelled()) {
                    httpFuture.cancel(true);
                    return finish(DownloadState.CANCELLED, "Cancelled by user", null);
                }

                HttpResponse<InputStream> response = httpFuture.get();
                int statusCode = response.statusCode();
                status.setLastHttpStatus(statusCode);
                bodyStream = response.body();

                if (statusCode < 200 || statusCode >= 300) {
                    bodyStream = null;
                    lastError = "HTTP " + statusCode;
                    String retryAfter = response.headers().firstValue("Retry-After").orElse(null);
                    if (RETRYABLE_STATUS_CODES.contains(statusCode) && attempt < maxAttempts) {
                        long delayMs = resolveRetryDelayMs(retryAfter, attempt);
                        if (sleepBeforeRetry(delayMs, lastError)) {
                            continue;
                        }
                        return finish(DownloadState.CANCELLED, "Cancelled by user", null);
                    }
                    return finish(DownloadState.FAILED, lastError, null);
                }

                status.setTotalBytes(response.headers().firstValueAsLong("Content-Length").orElse(-1L));
                status.setActiveStream(bodyStream);

                if (status.isCancelled()) {
                    return finish(DownloadState.CANCELLED, "Cancelled by user", null);
                }

                try (InputStream in = bodyStream;
                        OutputStream out = Files.newOutputStream(partFile)) {
                    bodyStream = null;
                    byte[] buffer = new byte[BUFFER_SIZE];
                    int bytesRead;

                    while ((bytesRead = in.read(buffer)) != -1) {
                        if (status.isCancelled() || Thread.currentThread().isInterrupted()) {
                            return finish(DownloadState.CANCELLED, "Cancelled by user", null);
                        }
                        out.write(buffer, 0, bytesRead);
                        status.addDownloadedBytes(bytesRead);
                    }
                }

                if (status.isCancelled() || Thread.currentThread().isInterrupted()) {
                    return finish(DownloadState.CANCELLED, "Cancelled by user", null);
                }

                try {
                    Files.move(partFile, destination, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(partFile, destination, StandardCopyOption.REPLACE_EXISTING);
                }
                completed = true;
                return finish(DownloadState.COMPLETED, "Saved: " + destination.getFileName(), destination);

            } catch (CancellationException | InterruptedException e) {
                if (status.isCancelled() || Thread.currentThread().isInterrupted()
                        || e instanceof CancellationException) {
                    return finish(DownloadState.CANCELLED, "Cancelled by user", null);
                }
                return finish(DownloadState.FAILED, "Interrupted: " + describeError(e), null);

            } catch (ExecutionException | IOException e) {
                Throwable cause = (e instanceof ExecutionException && e.getCause() != null) ? e.getCause() : e;
                if (status.isCancelled()
                        || Thread.currentThread().isInterrupted()
                        || cause instanceof CancellationException
                        || cause instanceof InterruptedException) {
                    return finish(DownloadState.CANCELLED, "Cancelled by user", null);
                }

                lastError = describeError(cause);
                boolean transientError = cause instanceof IOException
                        && !(cause instanceof SSLException)
                        && !(cause instanceof UnknownHostException);
                if (transientError && attempt < maxAttempts) {
                    long delayMs = resolveRetryDelayMs(null, attempt);
                    if (sleepBeforeRetry(delayMs, lastError)) {
                        continue;
                    }
                    return finish(DownloadState.CANCELLED, "Cancelled by user", null);
                }
                return finish(DownloadState.FAILED, lastError, null);

            } catch (RuntimeException e) {
                return status.isCancelled()
                        ? finish(DownloadState.CANCELLED, "Cancelled by user", null)
                        : finish(DownloadState.FAILED, describeError(e), null);

            } finally {
                status.setActiveStream(null);
                status.setActiveFuture(null);
                if (bodyStream != null) {
                    try {
                        bodyStream.close();
                    } catch (IOException ignored) {
                    }
                }
                if (!completed) {
                    try {
                        Files.deleteIfExists(partFile);
                    } catch (IOException ignored) {
                    }
                }
            }
        }

        return finish(DownloadState.FAILED, lastError, null);
    }

    private DownloadResult finish(DownloadState state, String message, Path savedFile) {
        String finalMessage = message;
        if (state == DownloadState.CANCELLED && Thread.interrupted()) {
            // Clear interrupt flag so the worker thread returns cleanly to the pool
            finalMessage = "Cancelled (interrupted)";
        }

        status.setState(state);
        status.setMessage(finalMessage);
        status.markFinished();

        return new DownloadResult(
                status.getId(),
                status.getUri(),
                state,
                status.getLastHttpStatus(),
                status.getDownloadedBytes(),
                status.getElapsedDuration(),
                status.getAttempt(),
                savedFile,
                state == DownloadState.COMPLETED ? null : finalMessage);
    }

    private boolean sleepBeforeRetry(long delayMs, String reason) {
        status.setState(DownloadState.RETRYING);
        status.setMessage(String.format("%s, retry in %.1fs", reason, delayMs / 1000.0));
        try {
            Thread.sleep(delayMs);
            return !status.isCancelled();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static long resolveRetryDelayMs(String retryAfterHeader, int attempt) {
        if (retryAfterHeader != null && !retryAfterHeader.isBlank()) {
            String raw = retryAfterHeader.trim();
            try {
                return Math.clamp(Long.parseLong(raw) * 1000L, 0L, MAX_BACKOFF_MS);
            } catch (NumberFormatException ignored) {
                try {
                    Instant retryAt = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                    return Math.clamp(Duration.between(Instant.now(), retryAt).toMillis(), 0L, MAX_BACKOFF_MS);
                } catch (DateTimeParseException ignoredDate) {
                    // Fallback to exponential backoff
                }
            }
        }

        long exponential = BASE_BACKOFF_MS * (1L << Math.min(attempt - 1, 5));
        double jitterFactor = ThreadLocalRandom.current().nextDouble(0.8, 1.2);
        return Math.clamp(Math.round(exponential * jitterFactor), 100L, MAX_BACKOFF_MS);
    }

    private static String describeError(Throwable error) {
        String message = error.getMessage();
        return (message == null || message.isBlank())
                ? error.getClass().getSimpleName()
                : error.getClass().getSimpleName() + ": " + message;
    }
}
