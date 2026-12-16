import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;

public class Main {
    public static void main(String[] args) {

        try {
            List<URI> urls = Loader.load(Path.of("urls.txt"));

            System.out.println("Загружено URL: " + urls.size());

            for (URI url : urls) {
                System.out.println(url);
            }
        } catch (IOException e) {
            System.err.println("Ошибка чтения файла: " + e.getMessage());
        }
    }
}
