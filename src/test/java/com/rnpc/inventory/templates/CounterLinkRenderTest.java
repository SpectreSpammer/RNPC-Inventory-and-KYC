package com.rnpc.inventory.templates;

import com.rnpc.inventory.controller.AppointmentController;
import com.rnpc.inventory.controller.TicketController;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The account offer as the two forms render it: hidden, empty and unticked until the script finds a
 * match, and on the booking form for an admin only. No Spring context, no database.
 */
class CounterLinkRenderTest {

    private final MockMvc mvc;

    CounterLinkRenderTest() {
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

        mvc = MockMvcBuilders.standaloneSetup(
                        new TicketController(mock(ClientService.class), mock(RepairRecordService.class),
                                mock(NotificationService.class), mock(UserService.class)),
                        new AppointmentController(mock(ClientService.class), mock(AppointmentService.class),
                                mock(RepairRecordService.class), mock(UserService.class),
                                mock(NotificationService.class)))
                .setViewResolvers(views).build();
    }

    private static Authentication as(String role) {
        return new UsernamePasswordAuthenticationToken("someone@example.com", "n/a",
                List.of(new SimpleGrantedAuthority(role)));
    }

    private String render(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static void assertOffersUnticked(String html) {
        assertTrue(html.contains("data-account-match"), html);
        assertTrue(html.contains("data-number-input=\"contactNumber\""), html);
        assertTrue(html.contains("data-url=\"/client/account-matches\""), html);
        assertTrue(html.contains("src=\"/js/account-match.js\""), html);
        String box = html.substring(html.indexOf("class=\"account-match\""), html.indexOf("</template>"));
        assertTrue(box.contains("hidden"), box);
        assertFalse(box.contains("checked"), box);
        String flat = box.replaceAll("\\s+", " ");
        assertTrue(flat.contains("they will be able to track this job in their account. A matching number is "
                + "not proof of identity, so ask them to confirm the email first."), flat);
        assertTrue(flat.contains("Yes, this is them:"), flat);
    }

    @Test
    void theWalkInTicketFormCarriesTheOffer() throws Exception {
        assertOffersUnticked(render(get("/ticket/create").principal(as("ROLE_ADMIN"))));
    }

    @Test
    void theBookingFormCarriesItForAnAdmin() throws Exception {
        assertOffersUnticked(render(get("/appointment/create").principal(as("ROLE_ADMIN"))));
    }

    @Test
    void theBookingFormHasNoneOfItForACustomerOrAGuest() throws Exception {
        for (String html : List.of(render(get("/appointment/create")),
                render(get("/appointment/create").principal(as("ROLE_CUSTOMER"))))) {
            assertFalse(html.contains("account-match"), html);
            assertFalse(html.contains("linkUserId"), html);
        }
    }
}
