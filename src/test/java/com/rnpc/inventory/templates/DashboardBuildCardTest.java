package com.rnpc.inventory.templates;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.controller.DashboardController;
import com.rnpc.inventory.dto.BuildPartView;
import com.rnpc.inventory.entity.BuildDraft;
import com.rnpc.inventory.entity.SavedBuild;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.BuildDraftService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.ProfilePhotoService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.SavedBuildService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The customer dashboard's build card when a build is in progress on the account, rendered with the
 * real controller and template. No Spring context, no database.
 */
class DashboardBuildCardTest {

    private static final String CUSTOMER = "owner@example.com";

    private final OrderService orders = mock(OrderService.class);
    private final SavedBuildService savedBuilds = mock(SavedBuildService.class);
    private final BuildDraftService drafts = mock(BuildDraftService.class);
    private final Authentication customer = new UsernamePasswordAuthenticationToken(
            CUSTOMER, "x", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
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

        UserService users = mock(UserService.class);
        User user = new User();
        user.setId(5L);
        user.setUsername(CUSTOMER);
        when(users.findByUsername(CUSTOMER)).thenReturn(Optional.of(user));

        mvc = MockMvcBuilders.standaloneSetup(new DashboardController(orders, mock(AppointmentService.class),
                        mock(RepairRecordService.class), savedBuilds, users, mock(NotificationService.class), drafts))
                .setControllerAdvice(new GlobalNavAttributes(users, mock(ProfilePhotoService.class)))
                .setViewResolvers(views).build();
    }

    private void hasDraft(Map<String, Integer> picks) {
        BuildDraft draft = new BuildDraft(5L);
        draft.setPicks(picks);
        draft.setUpdatedAt(LocalDateTime.of(2027, 1, 2, 10, 30));
        when(drafts.find(5L)).thenReturn(Optional.of(draft));
    }

    private void hasSavedBuild() {
        SavedBuild build = new SavedBuild();
        build.setSavedBuildId(3L);
        build.setName("Office PC");
        build.setTotalPrice(1000);
        when(savedBuilds.getSavedBuildsForUser(CUSTOMER)).thenReturn(List.of(build));
    }

    private String page() throws Exception {
        return mvc.perform(get("/").principal(customer)).andReturn().getResponse().getContentAsString();
    }

    @Test
    void aBuildInProgressIsShownAheadOfASavedBuild() throws Exception {
        hasSavedBuild();
        hasDraft(Map.of("CPU", 1));
        LinkedHashMap<String, BuildPartView> parts = new LinkedHashMap<>();
        parts.put("CPU", new BuildPartView(1, "CPU", "Acme", "Chip One", "AM5", null, "", 2500, 3));
        when(orders.findParts(Map.of("CPU", 1))).thenReturn(parts);

        String html = page();

        assertTrue(html.contains(">Continue your build</a>"), html);
        assertTrue(html.contains("Acme Chip One"), html);
        assertTrue(html.contains("2,500.00"), html);
        assertTrue(html.contains("Last changed Jan 2, 2027"), html);
        assertTrue(html.contains(">View All Builds</a>"), html);
        // The saved build is behind "View All Builds".
        assertFalse(html.contains("Office PC"), html);
        assertFalse(html.contains("loadBuildId="), html);
    }

    @Test
    void anEmptiedDraftLeavesTheSavedBuildOnTheCard() throws Exception {
        hasSavedBuild();
        hasDraft(Map.of());

        String html = page();

        assertTrue(html.contains("Office PC"), html);
        assertFalse(html.contains(">Continue your build</a>"), html);
    }

    /** Every part in it has left the catalog: there is nothing to continue. */
    @Test
    void aDraftOfPartsNoLongerSoldIsNotOffered() throws Exception {
        hasDraft(Map.of("CPU", 1));

        String html = page();

        assertTrue(html.contains(">Start a Build</a>"), html);
        assertFalse(html.contains(">Continue your build</a>"), html);
    }
}
