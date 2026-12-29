package com.rnpc.inventory.templates;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.thymeleaf.context.WebContext;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import org.thymeleaf.web.servlet.JakartaServletWebApplication;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** templates/error.html, rendered with only what Spring Boot puts in an error's model. */
class ErrorPageRenderTest {

    private static String render(int status, String trace) {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);

        Map<String, Object> model = new HashMap<>();
        model.put("status", status);
        if (trace != null) {
            model.put("trace", trace);
        }
        MockServletContext servletContext = new MockServletContext();
        WebContext context = new WebContext(
                JakartaServletWebApplication.buildApplication(servletContext).buildExchange(
                        new MockHttpServletRequest(servletContext), new MockHttpServletResponse()),
                Locale.ENGLISH, model);
        return engine.process("error", context);
    }

    @Test
    void eachStatusHasItsOwnPlainWordingAndALinkHome() {
        Map<Integer, String> titles = Map.of(
                404, "Page not found",
                403, "You can't open this page",
                401, "Please sign in",
                400, "That didn't work",
                413, "That file is too large",
                500, "Something went wrong",
                405, "Something went wrong");
        titles.forEach((status, title) -> {
            String html = render(status, null);
            assertTrue(html.contains("<h1 class=\"error-title\">" + title + "</h1>"), status + ": " + html);
            assertTrue(html.indexOf("error-title") == html.lastIndexOf("error-title"), "one heading for " + status);
            assertTrue(html.contains("Error <span>" + status + "</span>"), html);
            assertTrue(html.contains("href=\"/\""), html);
        });
    }

    @Test
    void aTooLargeUploadSaysNothingWasSaved() {
        assertTrue(render(413, null).contains("Nothing was saved."));
    }

    @Test
    void withoutATraceThereIsNoTraceBlockAndNothingAboutTheCode() {
        String html = render(404, null);
        assertFalse(html.contains("<pre"), html);
        assertFalse(html.contains("error-card-wide"), html);
        assertFalse(html.contains("null"), html);
        // The template's own notes are not sent to the visitor.
        assertFalse(html.contains("DevTools"), html);
    }

    @Test
    void aTraceIsShownEscapedWhenSpringSuppliesOne() {
        String html = render(500, "java.lang.RuntimeException: <b>boom</b>\n\tat a.B.c(B.java:1)");
        assertTrue(html.contains("<pre class=\"error-trace\">"), html);
        assertTrue(html.contains("&lt;b&gt;boom&lt;/b&gt;"), html);
        assertFalse(html.contains("<b>boom</b>"), html);
        assertTrue(html.contains("error-card-wide"), html);
    }

    /** A popup can load this page's stylesheet into another page, so no rule may reach outside it. */
    @Test
    void theStylesheetOnlyStylesItsOwnClasses() throws IOException {
        String css;
        try (InputStream in = getClass().getResourceAsStream("/static/css/error.css")) {
            css = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/", "");
        }
        Matcher rule = Pattern.compile("([^{}]+)\\{[^{}]*}").matcher(css);
        int rules = 0;
        while (rule.find()) {
            rules++;
            for (String selector : rule.group(1).split(",")) {
                assertTrue(selector.trim().matches("(body)?\\.error-[\\w-]+(:\\w+)?"), selector.trim());
            }
        }
        assertTrue(rules > 5, "no rules found");
    }
}
