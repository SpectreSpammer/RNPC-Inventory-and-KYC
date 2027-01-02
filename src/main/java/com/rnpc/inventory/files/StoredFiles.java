package com.rnpc.inventory.files;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Turns a stored file name into a response (batch S1). Reads the folder the upload handlers write to
 * ({@code app.upload-directory}, public/images/ unless set), then the files committed in
 * public/images/: the payment QR and catalogue photos. Without that second look, pointing uploads at
 * an empty volume would hide them.
 *
 * The content type comes from the file's own first bytes. Receipts are screened on upload, but ones
 * stored before that were not, so only pictures are ever shown inline: anything else is sent as a
 * download, which stops an uploaded HTML or SVG file running as a page of this site.
 *
 * The shop's payment codes are given out only where {@code app.payments.live} is true. Everywhere
 * else, unset included, the same address answers with a placeholder that cannot be paid, so a test
 * site never shows a working code. Only production sets it.
 */
@Component
public class StoredFiles {

    /** Shown in place of a payment code. On the classpath, so no upload or volume can replace it. */
    static final String PLACEHOLDER = "payments/test-site-qr.png";

    private final Path directory;
    private final Path bundled;
    private final boolean paymentsLive;

    @Autowired
    public StoredFiles(@Value("${app.upload-directory:public/images}") String directory,
                       @Value("${app.payments.live:false}") boolean paymentsLive) {
        this(directory, "public/images", paymentsLive);
    }

    StoredFiles(String directory, String bundled, boolean paymentsLive) {
        this.paymentsLive = paymentsLive;
        this.directory = Paths.get(directory).toAbsolutePath().normalize();
        this.bundled = Paths.get(bundled).toAbsolutePath().normalize();
    }

    /**
     * @param name        a bare file name as stored on a record
     * @param privateFile true to forbid shared and browser caching
     * @return the file, or 404 when the name is blank, unknown or points outside the folder
     */
    public ResponseEntity<Resource> serve(String name, boolean privateFile) {
        if (!paymentsLive && PublicImages.isPaymentCode(name)) {
            return placeholder();
        }
        Path file = resolve(name);
        if (file == null) {
            return ResponseEntity.notFound().build();
        }
        MediaType type = imageType(file);
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Content-Type-Options", "nosniff");
        if (privateFile) {
            headers.setCacheControl("private, no-store");
        }
        if (type == null) {
            type = MediaType.APPLICATION_OCTET_STREAM;
            headers.setContentDisposition(ContentDisposition.attachment().filename(file.getFileName().toString()).build());
        }
        headers.setContentType(type);
        return ResponseEntity.ok().headers(headers).body(new FileSystemResource(file));
    }

    private static ResponseEntity<Resource> placeholder() {
        return ResponseEntity.ok()
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.IMAGE_PNG)
                .body(new ClassPathResource(PLACEHOLDER));
    }

    /** The uploaded file of that name, else the committed one, else null. */
    private Path resolve(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        Path uploaded = resolveIn(directory, name);
        return uploaded != null ? uploaded : resolveIn(bundled, name);
    }

    /** The file of that name directly inside the folder, or null. */
    private static Path resolveIn(Path directory, String name) {
        try {
            Path file = directory.resolve(name).normalize();
            return directory.equals(file.getParent()) && Files.isRegularFile(file) ? file : null;
        } catch (InvalidPathException ex) {
            return null;
        }
    }

    /** The picture type of a file, from its bytes and failing that its extension; null if not a picture. */
    private static MediaType imageType(Path file) {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(12);
        } catch (IOException ex) {
            return null;
        }
        if (startsWith(head, 0, 0x89, 'P', 'N', 'G')) {
            return MediaType.IMAGE_PNG;
        }
        if (startsWith(head, 0, 0xFF, 0xD8, 0xFF)) {
            return MediaType.IMAGE_JPEG;
        }
        if (startsWith(head, 0, 'G', 'I', 'F', '8')) {
            return MediaType.IMAGE_GIF;
        }
        if (startsWith(head, 0, 'R', 'I', 'F', 'F') && startsWith(head, 8, 'W', 'E', 'B', 'P')) {
            return MediaType.parseMediaType("image/webp");
        }
        return MediaTypeFactory.getMediaType(file.getFileName().toString())
                .filter(t -> t.getType().equals("image") && !t.getSubtype().contains("svg"))
                .orElse(null);
    }

    private static boolean startsWith(byte[] head, int offset, int... expected) {
        if (head.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((head[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
