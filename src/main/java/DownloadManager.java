import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Coordinates parallel HTTP downloads with a concurrency limit, periodic progress
 * logging to {@code download.log}, interactive console commands, and final reporting.
 */
public class DownloadManager {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final long PROGRESS_INTERVAL_MS = 1_000L;
    private static final Path DEFAULT_LOG_FILE = Path.of("download.log");
    private static final DateTimeFormatter LOG_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final int maxConcurrent;
    private final int maxAttempts;
    private final Path outputDir;
    private final Path logFile;

    /**
     * Creates a download manager using {@code download.log} in the working directory.
     *
     * @param maxConcurrent maximum number of simultaneous downloads
     * @param maxAttempts   maximum number of attempts per URL (including retries)
     * @param outputDir     directory where downloaded files and {@code report.txt} are saved
     * @throws IllegalArgumentException if {@code maxConcurrent} or {@code maxAttempts} is not positive
     */
    public DownloadManager(int maxConcurrent, int maxAttempts, Path outputDir) {
        this(maxConcurrent, maxAttempts, outputDir, DEFAULT_LOG_FILE);
    }

    /**
     * Creates a download manager with an explicit progress log path.
     *
     * @param maxConcurrent maximum number of simultaneous downloads
     * @param maxAttempts   maximum number of attempts per URL (including retries)
     * @param outputDir     directory where downloaded files and {@code report.txt} are saved
     * @param logFile       path to the file where periodic progress snapshots are written
     * @throws IllegalArgumentException if {@code maxConcurrent} or {@code maxAttempts} is not positive
     */
    public DownloadManager(int maxConcurrent, int maxAttempts, Path outputDir, Path logFile) {
        if (maxConcurrent <= 0) {
            throw new IllegalArgumentException("maxConcurrent must be positive");
        }
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("maxAttempts must be positive");
        }
        this.maxConcurrent = maxConcurrent;
        this.maxAttempts = maxAttempts;
        this.outputDir = outputDir;
        this.logFile = logFile;
    }

    /**
     * Downloads all provided URIs concurrently, logging progress to the log file,
     * listening for interactive console commands, and printing/saving the final report.
     *
     * @param urls list of HTTP/HTTPS URIs to download
     */
    public void downloadAll(List<URI> urls) {
        long batchStartNanos = System.nanoTime();

        List<DownloadStatus> statuses = new ArrayList<>(urls.size());
        Map<Integer, DownloadStatus> statusById = new ConcurrentHashMap<>();
        for (int i = 0; i < urls.size(); i++) {
            DownloadStatus status = new DownloadStatus(i + 1, urls.get(i), maxAttempts);
            statuses.add(status);
            statusById.put(status.getId(), status);
        }

        Set<String> reservedFileNames = ConcurrentHashMap.newKeySet();
        List<Future<DownloadResult>> futures = new ArrayList<>(urls.size());
        AtomicBoolean allFinished = new AtomicBoolean(false);
        AtomicReference<String> lastSnapshot = new AtomicReference<>("");
        Object consoleLock = new Object();
        Object logLock = new Object();

        System.out.printf("Starting %d download(s) (max concurrent: %d, max attempts: %d, output: %s)%n",
                urls.size(), maxConcurrent, maxAttempts, outputDir);
        System.out.println("Progress log: " + logFile.toAbsolutePath());
        System.out.println("Commands: active | status | cancel <id> | cancel all | help");

        ScheduledExecutorService reporter = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "progress-reporter");
            t.setDaemon(true);
            return t;
        });

        Thread commandThread = startCommandListener(statuses, statusById, allFinished, consoleLock);

        BufferedWriter logWriter = openLogWriter(logFile);
        try (HttpClient httpClient = HttpClient.newBuilder()
                     .connectTimeout(CONNECT_TIMEOUT)
                     .followRedirects(HttpClient.Redirect.NORMAL)
                     .build();
             ExecutorService pool = Executors.newFixedThreadPool(maxConcurrent)) {

            writeLogHeader(logWriter, logLock, urls.size());

            for (DownloadStatus status : statuses) {
                DownloadTask task = new DownloadTask(httpClient, status, outputDir, reservedFileNames);
                Future<DownloadResult> future = pool.submit(task::execute);
                status.setWorkerFuture(future);
                futures.add(future);
            }

            logSnapshotIfChanged(statuses, lastSnapshot, logWriter, logLock, true);

            reporter.scheduleAtFixedRate(
                    () -> logSnapshotIfChanged(statuses, lastSnapshot, logWriter, logLock, false),
                    PROGRESS_INTERVAL_MS,
                    PROGRESS_INTERVAL_MS,
                    TimeUnit.MILLISECONDS
            );

            List<DownloadResult> results = new ArrayList<>(statuses.size());
            for (int i = 0; i < futures.size(); i++) {
                DownloadStatus status = statuses.get(i);
                Future<DownloadResult> future = futures.get(i);
                results.add(awaitResult(status, future));
            }

            allFinished.set(true);
            reporter.shutdownNow();
            logSnapshotIfChanged(statuses, lastSnapshot, logWriter, logLock, true);

            Duration totalDuration = Duration.ofNanos(Math.max(0, System.nanoTime() - batchStartNanos));
            String report = ReportGenerator.format(results, totalDuration);

            writeLogText(logWriter, logLock, System.lineSeparator() + report);

            synchronized (consoleLock) {
                System.out.println();
                System.out.print(report);
            }

            try {
                Path reportPath = ReportGenerator.save(report, outputDir);
                synchronized (consoleLock) {
                    System.out.println("Report saved to: " + reportPath.toAbsolutePath());
                }
            } catch (IOException e) {
                synchronized (consoleLock) {
                    System.err.println("Failed to save report: " + e.getMessage());
                }
            }

        } finally {
            allFinished.set(true);
            reporter.shutdownNow();
            commandThread.interrupt();
            if (logWriter != null) {
                try {
                    logWriter.close();
                } catch (IOException ignored) {
                    // Best-effort log cleanup
                }
            }
        }
    }

    private static BufferedWriter openLogWriter(Path logFile) {
        try {
            Path parent = logFile.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            return Files.newBufferedWriter(logFile, StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("Failed to open log file " + logFile + ": " + e.getMessage());
            return null;
        }
    }

    private void writeLogHeader(BufferedWriter logWriter, Object logLock, int totalUrls) {
        String header = String.format("[%s] Starting %d download(s) (max concurrent: %d, max attempts: %d, output: %s)%n",
                LocalDateTime.now().format(LOG_TIME_FORMAT), totalUrls, maxConcurrent, maxAttempts, outputDir);
        writeLogText(logWriter, logLock, header);
    }

    private static void writeLogText(BufferedWriter logWriter, Object logLock, String text) {
        if (logWriter == null) {
            return;
        }
        synchronized (logLock) {
            try {
                logWriter.write(text);
                logWriter.flush();
            } catch (IOException ignored) {
                // Best-effort logging
            }
        }
    }

    private static DownloadResult awaitResult(DownloadStatus status, Future<DownloadResult> future) {
        try {
            return future.get();
        } catch (CancellationException e) {
            status.setState(DownloadState.CANCELLED);
            status.setMessage("Cancelled by user");
            status.markFinished();
            return new DownloadResult(
                    status.getId(),
                    status.getUri(),
                    DownloadState.CANCELLED,
                    status.getLastHttpStatus(),
                    status.getDownloadedBytes(),
                    status.getElapsedDuration(),
                    status.getAttempt(),
                    null,
                    "Cancelled by user"
            );
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            status.cancel();
            status.setState(DownloadState.CANCELLED);
            status.setMessage("Interrupted");
            status.markFinished();
            return new DownloadResult(
                    status.getId(),
                    status.getUri(),
                    DownloadState.CANCELLED,
                    status.getLastHttpStatus(),
                    status.getDownloadedBytes(),
                    status.getElapsedDuration(),
                    status.getAttempt(),
                    null,
                    "Interrupted"
            );
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String errorMessage = cause.getClass().getSimpleName()
                    + (cause.getMessage() != null ? ": " + cause.getMessage() : "");
            status.setState(DownloadState.FAILED);
            status.setMessage(errorMessage);
            status.markFinished();
            return new DownloadResult(
                    status.getId(),
                    status.getUri(),
                    DownloadState.FAILED,
                    status.getLastHttpStatus(),
                    status.getDownloadedBytes(),
                    status.getElapsedDuration(),
                    status.getAttempt(),
                    null,
                    errorMessage
            );
        }
    }

    private static void logSnapshotIfChanged(List<DownloadStatus> statuses,
                                               AtomicReference<String> lastSnapshot,
                                               BufferedWriter logWriter,
                                               Object logLock,
                                               boolean force) {
        StringBuilder body = new StringBuilder();
        for (DownloadStatus status : statuses) {
            body.append(status.formatProgressLine()).append(System.lineSeparator());
        }
        String snapshot = body.toString();

        if (!force && snapshot.equals(lastSnapshot.get())) {
            return;
        }
        lastSnapshot.set(snapshot);

        String entry = String.format("%n[%s] --- Progress ---%n%s",
                LocalDateTime.now().format(LOG_TIME_FORMAT), snapshot);
        writeLogText(logWriter, logLock, entry);
    }

    private static Thread startCommandListener(List<DownloadStatus> statuses,
                                               Map<Integer, DownloadStatus> statusById,
                                               AtomicBoolean allFinished,
                                               Object consoleLock) {
        Thread thread = new Thread(() -> {
            BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            try {
                while (!allFinished.get()) {
                    String line = reader.readLine();
                    if (line == null || allFinished.get()) {
                        break;
                    }
                    handleCommand(line.trim(), statuses, statusById, consoleLock);
                }
            } catch (IOException ignored) {
                // Console stream closed
            }
        }, "command-listener");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void handleCommand(String input,
                                      List<DownloadStatus> statuses,
                                      Map<Integer, DownloadStatus> statusById,
                                      Object consoleLock) {
        if (input.isEmpty()) {
            return;
        }

        String[] parts = input.split("\\s+");
        String cmd = parts[0].toLowerCase();

        switch (cmd) {
            case "active" -> {
                synchronized (consoleLock) {
                    printActive(statuses);
                }
            }
            case "status", "list" -> {
                synchronized (consoleLock) {
                    System.out.println("--- Progress ---");
                    for (DownloadStatus status : statuses) {
                        System.out.println(status.formatProgressLine());
                    }
                }
            }
            case "cancel" -> {
                if (parts.length < 2) {
                    synchronized (consoleLock) {
                        System.out.println("Usage: cancel <id> | cancel all");
                    }
                    return;
                }
                if ("all".equalsIgnoreCase(parts[1])) {
                    int count = 0;
                    for (DownloadStatus status : statuses) {
                        if (status.cancel()) {
                            count++;
                        }
                    }
                    synchronized (consoleLock) {
                        System.out.println("Cancelled " + count + " active/queued download(s).");
                    }
                    return;
                }
                try {
                    int id = Integer.parseInt(parts[1]);
                    DownloadStatus target = statusById.get(id);
                    if (target == null) {
                        synchronized (consoleLock) {
                            System.out.println("No download found with id " + id);
                        }
                    } else if (target.cancel()) {
                        synchronized (consoleLock) {
                            System.out.println("Cancelling [" + id + "] " + target.getUri());
                        }
                    } else {
                        synchronized (consoleLock) {
                            System.out.println("Download [" + id + "] is already " + target.getState());
                        }
                    }
                } catch (NumberFormatException e) {
                    synchronized (consoleLock) {
                        System.out.println("Invalid id: " + parts[1]);
                    }
                }
            }
            case "help" -> {
                synchronized (consoleLock) {
                    System.out.println("Commands: active | status | cancel <id> | cancel all | help");
                }
            }
            default -> {
                synchronized (consoleLock) {
                    System.out.println("Unknown command: " + input + " (try: help)");
                }
            }
        }
    }

    private static void printActive(List<DownloadStatus> statuses) {
        long queued = 0;
        long completed = 0;
        long failed = 0;
        long cancelled = 0;
        int activeCount = 0;

        System.out.println("--- Active Downloads ---");
        for (DownloadStatus status : statuses) {
            switch (status.getState()) {
                case RUNNING, RETRYING -> {
                    System.out.println(status.formatProgressLine());
                    activeCount++;
                }
                case QUEUED -> queued++;
                case COMPLETED -> completed++;
                case FAILED -> failed++;
                case CANCELLED -> cancelled++;
            }
        }
        if (activeCount == 0) {
            System.out.println("(none)");
        }
        System.out.printf("Queued: %d | Completed: %d | Failed: %d | Cancelled: %d%n",
                queued, completed, failed, cancelled);
    }
}
