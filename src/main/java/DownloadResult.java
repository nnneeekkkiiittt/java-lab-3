import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

public record DownloadResult(
        int id,
        URI uri,
        DownloadState state,
        int httpStatus,
        long bytesDownloaded,
        Duration duration,
        int attempts,
        Path savedFile,
        String errorMessage
) {
}
