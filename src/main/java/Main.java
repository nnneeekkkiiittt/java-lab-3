import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;

public class Main {
    public static void main() {

        try {
            List<URI> urls = Loader.load(Path.of("urls.txt"));

            Executor.downloadAll(urls, 5);
        } catch (IOException e) {
            System.err.println("Failed to read URL list: " + e.getMessage());
        }
    }
}
