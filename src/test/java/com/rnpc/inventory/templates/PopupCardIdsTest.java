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
 * A card the shared popup fetches can carry the same ids as the page under it, so the popup's handler
 * prefixes them. The script is not run here - the clicks are checked in a browser. This reads the
 * templates for what the script relies on.
 */
class PopupCardIdsTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");

    /** The templates holding a card the popup can fetch. */
    private static final List<String> CARDS = List.of("orders/orderConfirmation.html",
            "appointments/appointmentView.html", "repairs/repairDetail.html", "support/detail.html");

    @Test
    void theSharedHandlerPrefixesACardsIdsAsSoonAsItIsInserted() throws IOException {
        String layout = read("fragments/layout-app.html").replace("\r\n", "\n");
        assertTrue(layout.contains("el.id = 'popup-' + id;"));
        assertTrue(layout.contains("notifDetailModalBody.innerHTML = html;\n"
                + "                        keepCardIdsApart(notifDetailModalBody);"));
    }

    @Test
    void everyPageWithThePopupLoadsTheHandler() throws IOException {
        int pages = 0;
        try (Stream<Path> files = Files.walk(TEMPLATES)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".html")).toList()) {
                String html = Files.readString(file);
                if (html.contains("fragments/layout-app :: notifDetailModal}")) {
                    assertTrue(html.contains("fragments/layout-app :: app-script}"), file.toString());
                    pages++;
                }
            }
        }
        assertTrue(pages > 80, "only " + pages + " pages with the popup found");
    }

    /**
     * The handler follows a card's ids through {@code for} and {@code data-bs-target} only. A card
     * that points at one of its own ids any other way needs the handler taught that way first.
     */
    @Test
    void cardsPointAtTheirOwnIdsOnlyInWaysTheHandlerFollows() throws IOException {
        Pattern other = Pattern.compile("\\s(?:th:)?(?:aria-labelledby|aria-describedby|aria-controls"
                + "|data-bs-parent|list|form)=\"[^\"]*\"|\\s(?:th:)?href=\"#[^\"]+\"");
        for (String card : CARDS) {
            Matcher found = other.matcher(read(card));
            assertFalse(found.find(), () -> card + ": " + found.group());
        }
    }

    private static String read(String template) throws IOException {
        return Files.readString(TEMPLATES.resolve(template));
    }
}
