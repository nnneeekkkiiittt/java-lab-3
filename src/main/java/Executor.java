
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Executor {
    public static void downloadAll(List<URI> urls, int threadsCount) {
        if (threadsCount <= 0) {
            throw new IllegalArgumentException("Maximum of threads must be positive");
        }

        try (ExecutorService executor =
                     Executors.newFixedThreadPool(threadsCount)) {

            for (URI uri : urls) {
                executor.execute(() -> {
                    try {
                        DownloadTask.download(uri);
                    } catch (IOException e) {
                        System.err.println(
                                "Download failed for " + uri + ": " + e.getMessage()
                        );
                    }
                });
            }
        }
    }
}
