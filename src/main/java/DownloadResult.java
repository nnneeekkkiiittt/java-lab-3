import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Immutable summary of a finished download task.
 *
 * @param id              1-based task identifier
 * @param uri             downloaded URI
 * @param state           terminal state ({@code COMPLETED}, {@code FAILED}, or {@code CANCELLED})
 * @param httpStatus      last received HTTP status code, or {@code -1} if none
 * @param bytesDownloaded number of bytes downloaded in the final attempt
 * @param duration        total elapsed wall time including retries
 * @param attempts        total number of attempts executed
 * @param savedFile       path to the saved file if completed, otherwise {@code null}
 * @param errorMessage    error or cancellation reason, or {@code null} if completed
 */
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
