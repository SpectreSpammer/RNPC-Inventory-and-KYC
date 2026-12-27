package com.rnpc.inventory.templates;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The phone menu lives in fragments/layout-app and nowhere else: two scripts on one menu button
 * would open and close it in the same tap. Reads the templates as files; the behaviour itself is
 * checked in a browser.
 */
class SlideOverMenuTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates");
    private static final String SHELL = "fragments/layout-app.html";

    /** Every template by its path under templates/, comments stripped. */
    private static Map<String, String> templates() throws IOException {
        Map<String, String> all = new LinkedHashMap<>();
        try (Stream<Path> paths = Files.walk(TEMPLATES)) {
            for (Path path : paths.filter(p -> p.toString().endsWith(".html")).sorted().collect(Collectors.toList())) {
                all.put(TEMPLATES.relativize(path).toString().replace('\\', '/'),
                        Files.readString(path, StandardCharsets.UTF_8).replaceAll("(?s)<!--.*?-->", ""));
            }
        }
        return all;
    }

    private static List<String> matching(Map<String, String> templates, String regex) {
        Pattern pattern = Pattern.compile(regex);
        return templates.entrySet().stream().filter(e -> pattern.matcher(e.getValue()).find())
                .map(Map.Entry::getKey).collect(Collectors.toList());
    }

    @Test
    void onlyTheSharedShellStylesOrScriptsTheSidebar() throws IOException {
        Map<String, String> all = templates();

        assertEquals(List.of(SHELL), matching(all, "nav-open"));
        assertEquals(List.of(SHELL), matching(all, "sidebar\\.inert"));
        assertEquals(List.of(SHELL), matching(all, "getElementById\\('sidebarToggle'\\)"));
        // nav.html is the old layout's own sidebar, on the unconverted pages; it has no menu button.
        assertEquals(List.of(SHELL, "fragments/nav.html"), matching(all, "\\.sidebar\\s*[{,.]"));
    }

    @Test
    void everyPageWithTheSidebarAlsoGetsItsStylesAndScript() throws IOException {
        Map<String, String> all = templates();
        List<String> pages = matching(all, "layout-app :: sidebar\\(").stream()
                .filter(name -> !name.startsWith("fragments/")).collect(Collectors.toList());

        assertFalse(pages.isEmpty());
        for (String page : pages) {
            assertTrue(all.get(page).contains("layout-app :: app-styles"), page);
            assertTrue(all.get(page).contains("layout-app :: app-script"), page);
        }
    }

    @Test
    void everyPageWithTheSidebarDeclaresTheViewport() throws IOException {
        Map<String, String> all = templates();

        for (String page : matching(all, "layout-app :: sidebar\\(")) {
            // preview.html is the developers' look at the shell, not a page anyone uses.
            if (page.startsWith("fragments/") || page.equals("preview.html")) continue;
            assertTrue(all.get(page).contains("<meta name=\"viewport\""), page);
        }
    }

    @Test
    void bothOrdersTablesScrollInsideTheirCard() throws IOException {
        Map<String, String> all = templates();

        for (String page : List.of("orders/adminOrderIndex.html", "orders/orderIndex.html")) {
            assertTrue(Pattern.compile("<div class=\"table-scroll\">\\s*<table class=\"rn-table\" id=\"ordersTable\">")
                    .matcher(all.get(page)).find(), page);
        }
        assertTrue(all.get("fragments/table-card.html").contains(".table-scroll{ overflow-x:auto; }"));
    }
}
