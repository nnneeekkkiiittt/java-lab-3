import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class FileNames {
    private static final Pattern ILLEGAL_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");

    private FileNames() {
    }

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
