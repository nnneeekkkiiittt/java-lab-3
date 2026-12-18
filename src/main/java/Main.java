import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;

public class Main {
    public static void main() {

        try {
            List<URI> urls = Loader.load(Path.of("urls.txt"));

            if (urls.isEmpty()) {
                System.out.println("URLs list is empty");
                return;
            }

            for (URI url : urls) {
                try {
                    System.out.println("Downloading: " + url);

                    Path file = DownloadTask.download(url);

                    System.out.println("Downloaded: " + file);
                } catch (IOException e) {
                    System.err.println("Download failed for " + url + ": " + e.getMessage());
                }
            }


            System.out.println("URLs downloaded: " + urls.size());
        } catch (IOException e) {
            System.err.println("An error while reading file occurred: " + e.getMessage());
        }
    }
}
