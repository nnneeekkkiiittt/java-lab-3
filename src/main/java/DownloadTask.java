
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

public class DownloadTask {

    public static void download(URI uri) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();

        connection.setRequestMethod("GET");
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);

        try {
            int status = connection.getResponseCode();

            if (status < 200 || status >= 300) {
                throw new IOException("HTTP error " + status + "occurred");
            }

            String fileName = Path.of(uri.getPath()).getFileName() == null
                    ? "index.html"
                    : Path.of(uri.getPath()).getFileName().toString();

            if (fileName.isBlank()) {
                fileName = "index.html";
            }

            // чтоб не перезаписывать страницы
            fileName = uri.getHost() + "_" + fileName;

            Path directory = Path.of("downloads");
            Files.createDirectories(directory);

            Path destination = directory.resolve(fileName);

            long totalBytes = connection.getContentLengthLong();
            long downloadedBytes = 0;
            long lastUpdate = 0;

            try (InputStream input = connection.getInputStream();
                 OutputStream output = Files.newOutputStream(destination)) {

                byte[] buffer = new byte[8192];
                int bytesRead;

                while ((bytesRead = input.read(buffer)) != -1) {
                    output.write(buffer, 0, bytesRead);
                    downloadedBytes += bytesRead;
                }
            }

            System.out.printf("Downloaded: %s (%.2f MB)%n",
                    fileName, downloadedBytes / (1024.0 * 1024.0));

        } catch (IOException e) {
            System.out.println();
            throw e;
        } finally {
            connection.disconnect();
        }
    }
    }
