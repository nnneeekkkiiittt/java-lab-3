import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Generates collision-free, Windows-safe file names for downloaded URIs.
 */
public final class FileNames {
    private static final Pattern ILLEGAL_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");

    private FileNames() {
    }

    /**
     * Builds a sanitized file name for {@code uri} and reserves it in {@code reservedNames},
     * appending {@code _1}, {@code _2}, etc. before the extension if needed.
     *
     * @param uri           source URI
     * @param reservedNames thread-safe set tracking already reserved file names (lowercased)
     * @return unique sanitized file name
     */
    public static String reserveUnique(URI uri, Set<String> reservedNames) {
        String path = uri.getPath();
        String baseName = "index.html";

        if (path != null && !path.isBlank()) {
            String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            String segment = trimmed.substring(trimmed.lastIndexOf('/') + 1);
            if (!segment.isBlank() && !".".equals(segment) && !"..".equals(segment)) {
                baseName = segment;
            }
        }

        String host = uri.getHost() == null ? "unknown" : uri.getHost();
        if (uri.getPort() > 0) {
            host += "_" + uri.getPort();
        }

        String sanitized = ILLEGAL_CHARS.matcher(host + "_" + baseName)
                .replaceAll("_")
                .replaceAll("[. ]+$", "")
                .trim();
        if (sanitized.isBlank()) {
            sanitized = "download.bin";
        }

        String candidate = sanitized;
        int counter = 1;
        while (!reservedNames.add(candidate.toLowerCase(Locale.ROOT))) {
            int dot = sanitized.lastIndexOf('.');
            candidate = (dot > 0 && dot < sanitized.length() - 1)
                    ? sanitized.substring(0, dot) + "_" + counter + sanitized.substring(dot)
                    : sanitized + "_" + counter;
            counter++;
        }
        return candidate;
    }
}
