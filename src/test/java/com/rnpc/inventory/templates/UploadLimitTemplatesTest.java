package com.rnpc.inventory.templates;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every upload box has a browser-side size check. The script itself is not run here; this only reads
 * the templates, so a new upload form with the wrong limit, or no script, fails the build.
 */
class UploadLimitTemplatesTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");
    private static final Pattern FILE_INPUT = Pattern.compile("<input[^>]*type=\"file\"[^>]*>");

    @Test
    void partsUseTheTenMegabyteDefaultAndEveryOtherUploadSaysWhichCheckItHas() throws IOException {
        int checked = 0;
        for (Path file : templates()) {
            String name = TEMPLATES.relativize(file).toString().replace('\\', '/');
            Matcher input = FILE_INPUT.matcher(Files.readString(file));
            while (input.find()) {
                String tag = input.group();
                boolean fiveMegabytes = tag.contains("data-max-mb=\"5\"");
                boolean ownCheck = tag.contains("data-own-size-check");
                if (name.startsWith("products/")) {
                    assertTrue(!tag.contains("data-max-mb") && !ownCheck, name + ": " + tag);
                } else if (name.equals("support/index.html") || name.equals("profile/profileEdit.html")) {
                    assertTrue(ownCheck, name + ": " + tag);
                } else {
                    assertTrue(fiveMegabytes, name + ": " + tag);
                }
                checked++;
            }
        }
        assertTrue(checked > 60, "only " + checked + " upload boxes found");
    }

    @Test
    void everyPageWithAnUploadBoxLoadsTheScript() throws IOException {
        String layout = Files.readString(TEMPLATES.resolve("fragments/layout-app.html"));
        assertTrue(layout.contains("@{/js/upload-limit.js}"), "the shared layout");
        for (Path file : templates()) {
            String html = Files.readString(file);
            if (FILE_INPUT.matcher(html).find()) {
                assertTrue(html.contains("fragments/layout-app :: scripts") || html.contains("@{/js/upload-limit.js}"),
                        file.toString());
            }
        }
    }

    /**
     * These popups load record pages, so they need the script even with no upload box of their own.
     * The page gets it from the shared layout, and must not load a second copy.
     */
    @Test
    void theNotificationsPageLoadsItOnceForItsPopup() throws IOException {
        String html = Files.readString(TEMPLATES.resolve("notifications/notificationIndex.html"));
        assertTrue(html.contains("fragments/layout-app :: scripts"));
        assertFalse(html.contains("@{/js/upload-limit.js}"));
    }

    private static List<Path> templates() throws IOException {
        try (Stream<Path> files = Files.walk(TEMPLATES)) {
            return files.filter(p -> p.toString().endsWith(".html")).toList();
        }
    }
}
