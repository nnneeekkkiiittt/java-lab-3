import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class Loader {
    public static List<URI> load(Path path) throws IOException {
        List<URI> urls = new ArrayList<>();

        InputStream input = Loader.class.getResourceAsStream("/urls.txt");

        if (input == null) {
            throw new FileNotFoundException("urls.txt not found");
        }

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {

            String line;
            int lineNumber = 0;

            while ((line = reader.readLine()) != null) {
                lineNumber++;
                line = line.trim();

                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }

                try {
                    URI uri = URI.create(line);
                    String scheme = uri.getScheme();

                    if (uri.getHost() == null ||
                            (!"http".equalsIgnoreCase(scheme) &&
                                    !"https".equalsIgnoreCase(scheme))) {
                        System.err.println("Некорректный URL в строке " + lineNumber + ": " + line);
                        continue;
                    }

                    urls.add(uri);
                } catch (IllegalArgumentException e) {
                    System.err.println("Некорректный URL в строке " + lineNumber + ": " + line);
                }
            }
        }

        return urls;
    }
}

