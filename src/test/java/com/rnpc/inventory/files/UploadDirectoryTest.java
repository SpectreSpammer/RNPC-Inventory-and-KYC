package com.rnpc.inventory.files;

import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.CasePartsService;
import com.rnpc.inventory.service.CellphonePartsService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.CoolerPartsService;
import com.rnpc.inventory.service.CpuPartsService;
import com.rnpc.inventory.service.GpuPartsService;
import com.rnpc.inventory.service.LaptopPartsService;
import com.rnpc.inventory.service.MotherboardPartsService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.ProfilePhotoService;
import com.rnpc.inventory.service.PsuPartsService;
import com.rnpc.inventory.service.RamPartsService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.StoragePartsService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Uploads can be moved to a volume: every service writes and deletes in app.upload-directory, and
 * StoredFiles still finds the files committed in public/images. No database.
 */
class UploadDirectoryTest {

    /** Every service that writes an upload. A new one belongs here. */
    private static final List<Class<?>> SERVICES = List.of(
            AppointmentService.class, CasePartsService.class, CellphonePartsService.class, ClientService.class,
            CoolerPartsService.class, CpuPartsService.class, GpuPartsService.class, LaptopPartsService.class,
            MotherboardPartsService.class, OrderService.class, PsuPartsService.class, RamPartsService.class,
            RepairRecordService.class, StoragePartsService.class);

    @TempDir
    Path volume;

    @TempDir
    Path committed;

    /** Each service built by Spring with the property set, its collaborators mocked. */
    @Test
    void everyServiceWritesAndDeletesInTheConfiguredFolder() throws Exception {
        Path uploads = volume.resolve("images");
        for (Class<?> type : SERVICES) {
            try (var context = new AnnotationConfigApplicationContext()) {
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test",
                        Map.of("app.upload-directory", uploads.toString())));
                Constructor<?> constructor = type.getConstructors()[0];
                for (Class<?> collaborator : constructor.getParameterTypes()) {
                    context.getBeanFactory().registerSingleton(collaborator.getName(), Mockito.mock(collaborator));
                }
                context.register(type);
                context.refresh();
                Object service = context.getBean(type);

                String name = ReflectionTestUtils.invokeMethod(service, "handleFileUpload", picture());

                assertNotNull(name, type.getSimpleName() + " stored nothing");
                assertTrue(Files.isRegularFile(uploads.resolve(name)), type.getSimpleName() + " wrote elsewhere");
                assertFalse(Files.exists(Path.of("public/images", name)),
                        type.getSimpleName() + " wrote into public/images");

                ReflectionTestUtils.invokeMethod(service, "deleteImageFile", name);

                assertFalse(Files.exists(uploads.resolve(name)), type.getSimpleName() + " did not delete");
            }
        }
    }

    @Test
    void noServiceNamesTheFolderItself() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java/com/rnpc/inventory/service"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                assertFalse(source.contains("\"public/images/"), file.getFileName() + " hard-codes the folder");
            }
        }
    }

    @Test
    void readsTheUploadFolderFirstAndThenTheCommittedFiles() throws IOException {
        Files.write(committed.resolve("shop.png"), picture().getBytes());
        Files.write(committed.resolve("both.png"), new byte[]{1});
        Files.write(volume.resolve("both.png"), picture().getBytes());
        Files.write(volume.resolve("upload.png"), picture().getBytes());
        StoredFiles files = new StoredFiles(volume.toString(), committed.toString(), false);

        assertEquals(HttpStatus.OK, files.serve("upload.png", false).getStatusCode());
        assertEquals(HttpStatus.OK, files.serve("shop.png", false).getStatusCode());
        assertTrue(files.serve("both.png", false).getBody().getFile().toPath().startsWith(volume.toAbsolutePath()));
        assertEquals(HttpStatus.NOT_FOUND, files.serve("neither.png", false).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, files.serve("../shop.png", false).getStatusCode());
    }

    /** The names to set on the host, resolved the way Spring Boot resolves environment variables. */
    @Test
    void theHostSetsBothFoldersByEnvironmentVariable() {
        var environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        Map.of("APP_UPLOADDIRECTORY", "/data/images",
                                "APP_PROFILEPHOTODIRECTORY", "/data/profile-photos")));
        ConfigurationPropertySources.attach(environment);

        assertEquals("/data/images", environment.resolvePlaceholders("${app.upload-directory:public/images}"));
        assertEquals("/data/profile-photos",
                environment.resolvePlaceholders("${app.profile-photo-directory:./private/profile-photos}"));
        assertTrue(Arrays.stream(ProfilePhotoService.class.getConstructors()[0].getParameters()[0]
                        .getAnnotationsByType(org.springframework.beans.factory.annotation.Value.class))
                .anyMatch(v -> v.value().startsWith("${app.profile-photo-directory:")));
    }

    private static MockMultipartFile picture() throws IOException {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return new MockMultipartFile("imageFile", "upload-directory-test.png", "image/png", bytes.toByteArray());
    }
}
