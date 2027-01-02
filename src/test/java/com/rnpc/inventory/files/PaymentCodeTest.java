package com.rnpc.inventory.files;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.service.ProfilePhotoService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shop's payment code is given out only where app.payments.live is true. No database. */
class PaymentCodeTest {

    private static final Path REAL = Path.of("public/images/maribank-qr.png");

    @TempDir
    Path volume;

    @Test
    void unlessPaymentsAreLiveTheCodeIsAPlaceholderWhereverItIsStored() throws IOException {
        // a copy of the real code on the upload folder must not get through either
        Files.copy(REAL, volume.resolve("maribank-qr.png"));
        StoredFiles files = new StoredFiles(volume.toString(), "public/images", false);

        for (String name : new String[]{"maribank-qr.png", "MARIBANK-QR.PNG"}) {
            ResponseEntity<Resource> answer = files.serve(name, false);

            assertArrayEquals(placeholder(), bytes(answer), name);
            assertEquals("image/png", String.valueOf(answer.getHeaders().getContentType()));
            assertEquals("no-store", answer.getHeaders().getCacheControl());
        }
    }

    @Test
    void liveServesTheRealCode() throws IOException {
        StoredFiles files = new StoredFiles(volume.toString(), "public/images", true);

        assertArrayEquals(Files.readAllBytes(REAL), bytes(files.serve("maribank-qr.png", false)));
    }

    @Test
    void otherPicturesAreNotTouched() throws IOException {
        Files.write(volume.resolve("part.png"), placeholder());
        Files.write(volume.resolve("part2.png"), new byte[]{(byte) 0x89, 'P', 'N', 'G'});
        StoredFiles files = new StoredFiles(volume.toString(), "public/images", false);

        assertEquals(4, bytes(files.serve("part2.png", false)).length);
        assertFalse(PublicImages.isPaymentCode("part.png"));
        assertFalse(PublicImages.isPaymentCode(null));
    }

    @Test
    void thePlaceholderIsARealPictureAndNotTheCode() throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(StoredFiles.PLACEHOLDER)) {
            assertNotNull(ImageIO.read(in));
        }
        assertFalse(java.util.Arrays.equals(Files.readAllBytes(REAL), placeholder()));
    }

    /** Off when unset; the host switches it on with APP_PAYMENTS_LIVE. */
    @Test
    void thePagesSeeTheSameSwitch() {
        assertFalse(paymentsLive(Map.of()));
        assertTrue(paymentsLive(Map.of("app.payments.live", "true")));

        var environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        Map.of("APP_PAYMENTS_LIVE", "true")));
        ConfigurationPropertySources.attach(environment);
        assertEquals("true", environment.resolvePlaceholders("${app.payments.live:false}"));
    }

    private static boolean paymentsLive(Map<String, Object> properties) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", properties));
            context.getBeanFactory().registerSingleton("users", Mockito.mock(UserService.class));
            context.getBeanFactory().registerSingleton("photos", Mockito.mock(ProfilePhotoService.class));
            context.register(GlobalNavAttributes.class);
            context.refresh();
            return context.getBean(GlobalNavAttributes.class).paymentsLive();
        }
    }

    private byte[] placeholder() throws IOException {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(StoredFiles.PLACEHOLDER)) {
            return in.readAllBytes();
        }
    }

    private static byte[] bytes(ResponseEntity<Resource> answer) throws IOException {
        try (InputStream in = answer.getBody().getInputStream()) {
            return in.readAllBytes();
        }
    }
}
