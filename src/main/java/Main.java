import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;

/**
 * Entry point for the multi-file HTTP downloader CLI application.
 *
 * <p>Optional arguments: {@code [resourceName] [maxConcurrent] [maxAttempts] [outputDir]}.
 */
public class Main {
    private static final String DEFAULT_RESOURCE = "urls.txt";
    private static final int DEFAULT_MAX_CONCURRENT = 5;
    private static final int DEFAULT_MAX_ATTEMPTS = 3;
    private static final Path DEFAULT_OUTPUT_DIR = Path.of("downloads");

    /**
     * Starts the downloader using CLI arguments or default settings.
     *
     * @param args optional arguments: resource name, concurrency limit, max attempts, output directory
     */
    public static void main(String[] args) {
        String resource = args.length > 0 ? args[0] : DEFAULT_RESOURCE;
        int maxConcurrent = DEFAULT_MAX_CONCURRENT;
        int maxAttempts = DEFAULT_MAX_ATTEMPTS;
        Path outputDir = args.length > 3 ? Path.of(args[3]) : DEFAULT_OUTPUT_DIR;

        try {
            if (args.length > 1) {
                maxConcurrent = Integer.parseInt(args[1]);
            }
            if (args.length > 2) {
                maxAttempts = Integer.parseInt(args[2]);
            }

            List<URI> urls = Loader.load(resource);
            if (urls.isEmpty()) {
                System.out.println("No valid URLs found in " + resource);
                return;
            }

            DownloadManager manager = new DownloadManager(maxConcurrent, maxAttempts, outputDir);
            manager.downloadAll(urls);
        } catch (NumberFormatException e) {
            System.err.println("Invalid numeric argument: " + e.getMessage());
            printUsage();
        } catch (IllegalArgumentException e) {
            System.err.println("Invalid configuration: " + e.getMessage());
            printUsage();
        } catch (IOException e) {
            System.err.println("Failed to read URL list: " + e.getMessage());
        }
    }

    private static void printUsage() {
        System.err.println("Usage: Main [resourceName] [maxConcurrent] [maxAttempts] [outputDir]");
    }
}
