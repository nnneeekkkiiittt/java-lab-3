import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

public class ReportGenerator {
    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static String format(List<DownloadResult> results, Duration totalDuration) {
        long completed = results.stream().filter(r -> r.state() == DownloadState.COMPLETED).count();
        long failed = results.stream().filter(r -> r.state() == DownloadState.FAILED).count();
        long cancelled = results.stream().filter(r -> r.state() == DownloadState.CANCELLED).count();
        long totalBytes = results.stream()
                .filter(r -> r.state() == DownloadState.COMPLETED)
                .mapToLong(DownloadResult::bytesDownloaded)
                .sum();

        StringBuilder sb = new StringBuilder();
        sb.append("=== Download Report (")
                .append(LocalDateTime.now().format(TIMESTAMP_FORMAT))
                .append(") ===").append(System.lineSeparator());
        sb.append(String.format(
                "Total: %d | Completed: %d | Failed: %d | Cancelled: %d | Downloaded: %s | Elapsed: %s%n",
                results.size(),
                completed,
                failed,
                cancelled,
                DownloadStatus.formatBytes(totalBytes),
                formatDuration(totalDuration)
        ));
        sb.append("-".repeat(80)).append(System.lineSeparator());

        for (DownloadResult r : results) {
            String httpPart = r.httpStatus() > 0 ? String.valueOf(r.httpStatus()) : "-";
            String detail = switch (r.state()) {
                case COMPLETED -> r.savedFile() != null ? "-> " + r.savedFile() : "saved";
                case FAILED, CANCELLED -> r.errorMessage() != null ? r.errorMessage() : r.state().name();
                default -> r.state().name();
            };

            sb.append(String.format(
                    "[%d] %-9s | HTTP %-3s | tries: %d | %-9s | %-7s | %s | %s%n",
                    r.id(),
                    r.state(),
                    httpPart,
                    r.attempts(),
                    DownloadStatus.formatBytes(r.bytesDownloaded()),
                    formatDuration(r.duration()),
                    r.uri(),
                    detail
            ));
        }

        sb.append("-".repeat(80)).append(System.lineSeparator());
        return sb.toString();
    }

    public static Path save(String report, Path outputDir) throws IOException {
        Files.createDirectories(outputDir);
        Path reportPath = outputDir.resolve("report.txt");
        Files.writeString(reportPath, report, StandardCharsets.UTF_8);
        return reportPath;
    }

    private static String formatDuration(Duration duration) {
        long millis = duration.toMillis();
        if (millis < 1000) {
            return millis + " ms";
        }
        return String.format("%.2f s", millis / 1000.0);
    }
}
