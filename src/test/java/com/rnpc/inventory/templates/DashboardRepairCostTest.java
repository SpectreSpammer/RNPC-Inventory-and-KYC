package com.rnpc.inventory.templates;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.controller.DashboardController;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.RepairRecord.RepairStatus;
import com.rnpc.inventory.service.AppointmentService;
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
 * The cost column of the customer dashboard's "My Repairs" card, rendered with the real controller and
 * template. It reads like the Repairs page: no amount is shown as money until one has been set.
 */
class DashboardRepairCostTest {

    private static final String CUSTOMER = "owner@example.com";

    private final RepairRecordService repairs = mock(RepairRecordService.class);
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
        mvc = MockMvcBuilders.standaloneSetup(new DashboardController(mock(OrderService.class),
                        mock(AppointmentService.class), repairs, mock(SavedBuildService.class), users,
                        mock(NotificationService.class), mock(com.rnpc.inventory.service.BuildDraftService.class)))
                .setControllerAdvice(new GlobalNavAttributes(users, mock(ProfilePhotoService.class)))
                .setViewResolvers(views).build();
    }

    /** The cost cell of the only repair on the dashboard, as readable text. */
    private String costCell(RepairStatus status, double cost) throws Exception {
        RepairRecord repair = new RepairRecord();
        repair.setRepairId(5L);
        repair.setStatus(status);
        repair.setCost(cost);
        repair.setDeviceType("Laptop");
        repair.setIssueDescription("No display");
        when(repairs.getRepairRecordsForUser(CUSTOMER)).thenReturn(List.of(repair));

        var response = mvc.perform(get("/").principal(customer)).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        String html = response.getContentAsString();

        Matcher table = Pattern.compile("<th>Final cost</th>.*?</table>", Pattern.DOTALL).matcher(html);
        assertTrue(table.find(), "no My Repairs table");
        assertFalse(table.group().contains("Php 0.00"), table.group());
        Matcher cells = Pattern.compile("<td[^>]*>(.*?)</td>", Pattern.DOTALL).matcher(table.group());
        for (int i = 0; i < 3; i++) {
            assertTrue(cells.find(), table.group());
        }
        return cells.group(1).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    @Test
    void anUnassessedRepairSaysSoInsteadOfShowingZero() throws Exception {
        assertEquals("To be assessed", costCell(RepairStatus.PENDING, 0));
        assertEquals("To be assessed", costCell(RepairStatus.IN_PROGRESS, 0));
    }

    @Test
    void aCancelledRepairFollowsTheCancelledRule() throws Exception {
        assertEquals("—", costCell(RepairStatus.CANCELLED, 0));
        assertEquals("Php 500.00 (diagnostic fee)", costCell(RepairStatus.CANCELLED, 500));
    }

    @Test
    void anAssessedRepairShowsItsAmount() throws Exception {
        assertEquals("Php 1,500.00", costCell(RepairStatus.PENDING, 1500));
        assertEquals("Php 2,000.00", costCell(RepairStatus.COMPLETED, 2000));
    }
}
