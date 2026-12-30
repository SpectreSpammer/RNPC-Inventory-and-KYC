package com.rnpc.inventory.templates;

import com.rnpc.inventory.controller.NotificationController;
import com.rnpc.inventory.entity.Notification;
import com.rnpc.inventory.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * /notification on the shared layout: the real NotificationController behind a real
 * ThymeleafViewResolver, with a mocked service. No Spring context, no database. No JavaScript runs,
 * so the popup itself is checked only in the text: one popup, and no second handler for it.
 */
class NotificationPageTest {

    private final NotificationService service = mock(NotificationService.class);
    private final MockMvc mvc;

    private final Authentication admin = new UsernamePasswordAuthenticationToken(
            "admin@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    private final Authentication customer = new UsernamePasswordAuthenticationToken(
            "customer@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));

    NotificationPageTest() {
        ClassLoaderTemplateResolver templates = new ClassLoaderTemplateResolver();
        templates.setPrefix("templates/");
        templates.setSuffix(".html");
        templates.setTemplateMode(TemplateMode.HTML);
        templates.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(templates);
        ThymeleafViewResolver views = new ThymeleafViewResolver();
        views.setTemplateEngine(engine);
        views.setCharacterEncoding("UTF-8");
        mvc = MockMvcBuilders.standaloneSetup(new NotificationController(service)).setViewResolvers(views).build();
    }

    private static Notification about(String message, Notification.EntityType type, Long id) {
        Notification n = new Notification();
        n.setMessage(message);
        n.setEntityType(type);
        n.setEntityId(id);
        n.setCreatedAt(new Date());
        return n;
    }

    private String page(Authentication who, boolean isAdmin) throws Exception {
        MockHttpServletRequestBuilder request = get("/notification")
                .flashAttr("navIsAdmin", isAdmin)
                .flashAttr("navAuthenticated", who != null);
        if (who != null) {
            request.principal(who);
        }
        return new String(mvc.perform(request).andReturn().getResponse().getContentAsByteArray(),
                StandardCharsets.UTF_8);
    }

    private static int count(String html, String part) {
        Matcher m = Pattern.compile(Pattern.quote(part)).matcher(html);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static void assertSharedLayoutWithOnePopup(String html) {
        assertTrue(html.contains("<meta name=\"viewport\""));
        assertTrue(html.contains("id=\"sidebar\""));
        assertTrue(html.contains("id=\"sidebarToggle\""));
        assertEquals(1, count(html, "id=\"notifDetailModal\""));
        assertEquals(1, count(html, "bootstrap.bundle.min.js"));
        assertEquals(1, count(html, "/js/upload-limit.js"));
        // The layout's handler opens the popup for the rows; the page adds no handler or instance.
        assertTrue(html.contains(".notif-dropdown-item, .search-result-link, .notif-item"));
        assertEquals(0, count(html, "new bootstrap.Modal"));
        assertEquals(0, count(html, "querySelectorAll('.notif-item')"));
        assertEquals(1, count(html, "closest('.request-receipt-btn')"));
        assertFalse(html.contains("history.back()"));
    }

    @Test
    void anAdminSeesTheShopsNotifications() throws Exception {
        when(service.getForAdmin()).thenReturn(List.of(
                about("A new order arrived", Notification.EntityType.ORDER, 7L),
                about("A note with no record", null, null)));

        String html = page(admin, true);

        assertSharedLayoutWithOnePopup(html);
        assertTrue(html.contains("A new order arrived"));
        assertTrue(html.contains("data-entity-type=\"ORDER\""));
        assertTrue(html.contains("data-entity-id=\"7\""));
        assertTrue(Pattern.compile("<button type=\"button\" class=\"notif-item[^>]*disabled").matcher(html).find());
        assertTrue(html.contains("class=\"user-menu\""));
        assertTrue(html.contains(">Admin<"));
    }

    @Test
    void aCustomerSeesTheirOwnAndAnEmptyListSaysSo() throws Exception {
        when(service.getForUser("customer@example.com")).thenReturn(List.of());

        String html = page(customer, false);

        assertSharedLayoutWithOnePopup(html);
        assertTrue(html.contains("No notifications yet."));
        assertTrue(html.contains("data-feather=\"bell-off\""));
        assertTrue(html.contains(">Customer<"));
    }

    @Test
    void aSignedOutVisitorGetsAnEmptyListAndNoUserMenu() throws Exception {
        String html = page(null, false);

        assertSharedLayoutWithOnePopup(html);
        assertTrue(html.contains("No notifications yet."));
        assertFalse(html.contains("class=\"user-menu\""));
    }
}
