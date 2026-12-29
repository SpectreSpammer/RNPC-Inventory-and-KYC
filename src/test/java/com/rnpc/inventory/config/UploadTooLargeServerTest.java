package com.rnpc.inventory.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.thymeleaf.ThymeleafAutoConfiguration;
import org.springframework.boot.autoconfigure.web.embedded.EmbeddedWebServerFactoryCustomizerAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.MultipartAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.error.ErrorMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real uploads against a real Tomcat with the project's application.properties and error page, but
 * no database, security or app services. A mock request cannot show this: the limits, and how much of
 * a refused upload is still read, belong to the server.
 */
@SpringBootTest(classes = UploadTooLargeServerTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "logging.file.name=target/upload-too-large-test.log")
class UploadTooLargeServerTest {

    private static final int MB = 1024 * 1024;

    @LocalServerPort
    private int port;

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class,
            EmbeddedWebServerFactoryCustomizerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, ErrorMvcAutoConfiguration.class, MultipartAutoConfiguration.class,
            ThymeleafAutoConfiguration.class})
    @Import({WebConfig.class, UploadTooLargeAdvice.class, Uploads.class})
    static class App {
    }

    @Controller
    static class Uploads {
        @PostMapping("/upload")
        @ResponseBody
        String post(@RequestParam("file") MultipartFile file) {
            return "got " + file.getSize();
        }

        @PutMapping("/upload")
        @ResponseBody
        String put(@RequestParam("file") MultipartFile file) {
            return "put " + file.getSize();
        }
    }

    @Test
    void aFileWithinTheLimitArrives() throws Exception {
        HttpResponse<String> response = send(6 * MB, null);
        assertEquals(200, response.statusCode());
        assertEquals("got " + 6 * MB, response.body());
    }

    @Test
    void justOverTheLimitShowsThePage() throws Exception {
        assertTooLargePage(send(11 * MB, null));
    }

    /** The size of a short video picked by mistake: past Tomcat's 2 MB default, this would be a reset. */
    @Test
    void farOverTheLimitStillShowsThePage() throws Exception {
        assertTooLargePage(send(45 * MB, null));
    }

    /** The forms that tunnel PUT through a hidden _method field, such as "Upload Receipt". */
    @Test
    void aTunnelledPutShowsThePageToo() throws Exception {
        assertTooLargePage(send(11 * MB, "put"));
    }

    private static void assertTooLargePage(HttpResponse<String> response) {
        assertEquals(413, response.statusCode());
        assertTrue(response.body().contains("That file is too large"), response.body());
        assertTrue(response.body().contains("Nothing was saved."), response.body());
    }

    private HttpResponse<String> send(int size, String method) throws IOException, InterruptedException {
        String boundary = "rnpc-upload-test";
        ByteArrayOutputStream body = new ByteArrayOutputStream(size + 1024);
        if (method != null) {
            write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"_method\"\r\n\r\n"
                    + method + "\r\n");
        }
        write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"f.bin\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n");
        body.write(new byte[size]);
        write(body, "\r\n--" + boundary + "--\r\n");

        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/upload"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("Accept", "text/html")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
                .send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void write(ByteArrayOutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }
}
