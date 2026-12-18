import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Loads, validates, and deduplicates HTTP/HTTPS URLs from a classpath resource file.
 */
public class Loader {
    /**
     * Reads valid unique HTTP/HTTPS URIs from the specified resource, skipping blank lines,
     * lines starting with {@code #}, invalid URLs, and duplicates.
     *
     * @param resourceName classpath resource name (for example, {@code "urls.txt"})
     * @return list of unique valid URIs in encounter order
     * @throws IOException if the resource cannot be found or read
     */
    public static List<URI> load(String resourceName) throws IOException {
        String normalized = resourceName.replace('\\', '/');
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }

        Set<URI> uniqueUrls = new LinkedHashSet<>();

        try (InputStream input = Loader.class.getResourceAsStream(normalized)) {
            if (input == null) {
                throw new FileNotFoundException("Resource not found: " + normalized);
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
                            System.err.println("Invalid URL in line " + lineNumber + ": " + line);
                            continue;
                        }

                        if (!uniqueUrls.add(uri)) {
                            System.err.println("Duplicate URL skipped in line " + lineNumber + ": " + line);
                        }
                    } catch (IllegalArgumentException e) {
                        System.err.println("Invalid URL in line " + lineNumber + ": " + line);
                    }
                }
            }
        }

        return new ArrayList<>(uniqueUrls);
    }
}
