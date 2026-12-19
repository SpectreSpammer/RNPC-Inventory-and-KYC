package com.rnpc.inventory.templates;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.controller.ClientController;
import com.rnpc.inventory.controller.ProfileController;
import com.rnpc.inventory.controller.SalesReportController;
import com.rnpc.inventory.controller.SupportController;
import com.rnpc.inventory.entity.SupportTicket;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The names as they reach the screen (batch S1): the real controllers with the real
 * GlobalNavAttributes advice and the real templates, mocked services. Covers the shared topbar (name
 * and avatar letter), the profile card, and the support inbox's "From" column and ticket header.
 */
class DisplayNameRenderTest {

    private static final String EMAIL = "person@example.com";
    private static final Pattern TOPBAR_NAME = Pattern.compile("<span class=\"user-name\">([^<]*)</span>");
    private static final Pattern TOPBAR_LETTER =
            Pattern.compile("<span class=\"user-avatar\">\\s*<span>([^<]*)</span>");

    private final UserService users = mock(UserService.class);
    private final SupportTicketService tickets = mock(SupportTicketService.class);

    private static ThymeleafViewResolver views() {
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
        return views;
    }

    private MockMvc mvc(Object controller) {
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalNavAttributes(users, mock(ProfilePhotoService.class)))
                .setViewResolvers(views()).build();
    }

    private static Authentication google(String role, String givenName) {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("email", EMAIL);
        if (givenName != null) {
            attributes.put("given_name", givenName);
        }
        var authorities = List.of(new SimpleGrantedAuthority(role));
        return new OAuth2AuthenticationToken(new DefaultOAuth2User(authorities, attributes, "email"),
                authorities, "google");
    }

    private static User user(String username, String fullName) {
        User u = new User();
        u.setId(7L);
        u.setUsername(username);
        u.setEmail(username);
        u.setFullName(fullName);
        u.setRole(User.Role.CUSTOMER);
        return u;
    }

    private void account(String fullName) {
        when(users.findByUsername(EMAIL)).thenReturn(Optional.of(user(EMAIL, fullName)));
    }

    private String render(MockMvc mvc, String url, Authentication who) throws Exception {
        return mvc.perform(get(url).principal(who)).andReturn().getResponse().getContentAsString();
    }

    private static String first(Pattern pattern, String html) {
        Matcher m = pattern.matcher(html);
        assertTrue(m.find(), "not found: " + pattern + " in " + html);
        return m.group(1);
    }

    private void assertTopbar(String html, String name) {
        assertEquals(name, first(TOPBAR_NAME, html));
        assertEquals(name.substring(0, 1), first(TOPBAR_LETTER, html), "avatar letter");
    }

    // ---- The shared topbar -------------------------------------------------------------------------

    @Test
    void anAdminPageWhoseControllerPassesTheUsernameStillShowsTheName() throws Exception {
        MockMvc mvc = mvc(new ClientController(mock(ClientService.class), mock(RepairRecordService.class),
                mock(NotificationService.class), users));

        account("Test Admin");
        assertTopbar(render(mvc, "/client", google("ROLE_ADMIN", "Aiko")), "Test Admin");
        account("");
        assertTopbar(render(mvc, "/client", google("ROLE_ADMIN", "Aiko")), "Aiko");
        assertTopbar(render(mvc, "/client", google("ROLE_ADMIN", null)), EMAIL);
    }

    @Test
    void aCustomerPageShowsTheNameToo() throws Exception {
        MockMvc mvc = mvc(new SupportController(tickets, mock(NotificationService.class)));

        account("Test User 2");
        assertTopbar(render(mvc, "/support", google("ROLE_CUSTOMER", "Aiko")), "Test User 2");
        account("");
        assertTopbar(render(mvc, "/support", google("ROLE_CUSTOMER", "Aiko")), "Aiko");
        assertTopbar(render(mvc, "/support", google("ROLE_CUSTOMER", null)), EMAIL);
    }

    @Test
    void theSalesReportsTopbarDoesNotShowTheSessionUsername() throws Exception {
        MockMvc mvc = mvc(new SalesReportController(mock(SalesReportService.class),
                new com.fasterxml.jackson.databind.ObjectMapper()));
        account("Test Admin");

        assertTopbar(render(mvc, "/sales", google("ROLE_ADMIN", null)), "Test Admin");
    }

    // ---- The profile card -----------------------------------------------------------------------------

    @Test
    void theProfileCardAndTopbarFollowTheSameOrder() throws Exception {
        MockMvc mvc = mvc(new ProfileController(users, mock(NotificationService.class), mock(ProfilePhotoService.class)));
        Pattern heading = Pattern.compile("<h2>([^<]*)</h2><p>Customer</p>");

        account("Test User 2");
        String html = render(mvc, "/profile/edit", google("ROLE_CUSTOMER", "Aiko"));
        assertEquals("Test User 2", first(heading, html));
        assertTopbar(html, "Test User 2");

        account("");
        assertEquals("Aiko", first(heading, render(mvc, "/profile/edit", google("ROLE_CUSTOMER", "Aiko"))));
        html = render(mvc, "/profile/edit", google("ROLE_CUSTOMER", null));
        assertEquals(EMAIL, first(heading, html));
        assertTopbar(html, EMAIL);
    }

    // ---- Support: other people's names ------------------------------------------------------------------

    private static SupportTicket ticketFrom(long id, User from) {
        SupportTicket t = new SupportTicket();
        t.setId(id);
        t.setUser(from);
        t.setTopic(SupportTicket.Topic.GENERAL);
        t.setStatus(SupportTicket.Status.OPEN);
        t.setMessage("hello");
        t.setCreatedAt(LocalDateTime.of(2026, 12, 1, 10, 0));
        return t;
    }

    @Test
    void theSupportInboxAndTicketHeaderNameTheCustomerNotTheirEmail() throws Exception {
        SupportTicket named = ticketFrom(1L, user("named@example.com", "Test User 2"));
        SupportTicket unnamed = ticketFrom(2L, user("unnamed@example.com", ""));
        when(tickets.list(anyString(), anyBoolean())).thenReturn(List.of(named, unnamed));
        when(tickets.accessible(1L, EMAIL, true)).thenReturn(named);
        MockMvc mvc = mvc(new SupportController(tickets, mock(NotificationService.class)));
        account("Test Admin");
        Authentication admin = google("ROLE_ADMIN", null);

        String inbox = render(mvc, "/admin/support", admin);
        assertTrue(inbox.contains("<td>Test User 2</td>"), inbox);
        assertTrue(inbox.contains("<td>unnamed@example.com</td>"), "username only when the name is blank: " + inbox);
        assertTrue(!inbox.contains("<td>named@example.com</td>"), inbox);

        String detail = render(mvc, "/support/tickets/1", admin);
        assertTrue(detail.contains("Test User 2 · "), detail);
        assertTrue(!detail.contains("named@example.com"), detail);
    }
}
