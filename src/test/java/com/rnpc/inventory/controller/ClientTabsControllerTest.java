package com.rnpc.inventory.controller;

import com.rnpc.inventory.dto.ClientDeleteSummary;
import com.rnpc.inventory.dto.ClientView;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.text.SimpleDateFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * The Active and Archived tabs of GET /client (customers batch C2): which clients each one gets and
 * the two totals. Real ClientController, mocked services, views not rendered - no Spring context,
 * templates or database. Who may reach the route is the filter chain's job
 * (AdminOnlyCustomerRoutesSecurityTest).
 */
class ClientTabsControllerTest {

    private final ClientService service = mock(ClientService.class);
    private final RepairRecordService repairs = mock(RepairRecordService.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new ClientController(service, repairs, mock(NotificationService.class), mock(com.rnpc.inventory.service.UserService.class)))
            .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();

    private final Authentication admin = new UsernamePasswordAuthenticationToken(
            "admin@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    private static Client client(long id, String name, String archivedOn) throws Exception {
        Client c = new Client();
        c.setClientId(id);
        c.setFullName(name);
        if (archivedOn != null) {
            c.setArchivedAt(new SimpleDateFormat("yyyy-MM-dd").parse(archivedOn));
        }
        return c;
    }

    private void twoActiveOneArchived() throws Exception {
        when(service.getActiveClients()).thenReturn(List.of(client(1, "Nand Test", null), client(2, "robin", null)));
        when(service.getArchivedClients()).thenReturn(List.of(client(3, "nami san", "2026-11-03")));
    }

    private Map<String, Object> modelOf(String url) throws Exception {
        return mvc.perform(get(url).principal(admin))
                .andExpect(status().isOk())
                .andExpect(view().name("clients/clientIndex"))
                .andReturn().getModelAndView().getModel();
    }

    @SuppressWarnings("unchecked")
    private static List<String> names(Map<String, Object> model) {
        return ((List<ClientView>) model.get("clients")).stream().map(ClientView::getFullName).toList();
    }

    @Test
    void theActiveTabIsTheDefaultAndShowsTheActiveClients() throws Exception {
        twoActiveOneArchived();
        when(service.deleteSummaries(any(), any())).thenReturn(
                Map.of(1L, new ClientDeleteSummary("Nand Test", false, 0, 0, 0, 0, 0, 0)));

        Map<String, Object> model = modelOf("/client");

        assertEquals(List.of("Nand Test", "robin"), names(model));
        assertEquals(false, model.get("archivedView"));
        assertEquals(2, model.get("activeCount"));
        assertEquals(1, model.get("archivedCount"));
        assertEquals(Map.of(), model.get("archivedInfo"));
        assertEquals(1, ((Map<?, ?>) model.get("deleteInfo")).size());
    }

    @Test
    void theArchivedTabShowsTheArchivedClientsWithTheirDatesAndNoDeleteInfo() throws Exception {
        twoActiveOneArchived();

        Map<String, Object> model = modelOf("/client?view=archived");

        assertEquals(List.of("nami san"), names(model));
        assertEquals(true, model.get("archivedView"));
        assertEquals(2, model.get("activeCount"), "both totals show on either tab");
        assertEquals(1, model.get("archivedCount"));
        assertEquals(Map.of(), model.get("deleteInfo"));
        verify(service, never()).deleteSummaries(any(), any());

        Map<?, ?> info = (Map<?, ?>) ((Map<?, ?>) model.get("archivedInfo")).get(3L);
        assertEquals("Nov 3, 2026", info.get("date"));
        assertEquals(new SimpleDateFormat("yyyy-MM-dd").parse("2026-11-03").getTime(), info.get("epoch"));
    }

    @Test
    void theArchivedRowsKeepTheOrderTheServiceGives() throws Exception {
        when(service.getArchivedClients()).thenReturn(
                List.of(client(3, "newest", "2026-11-03"), client(9, "older", "2026-09-01")));

        assertEquals(List.of("newest", "older"), names(modelOf("/client?view=archived")));
    }

    @Test
    void anUnknownViewValueShowsTheActiveTab() throws Exception {
        twoActiveOneArchived();

        for (String url : List.of("/client?view=deleted", "/client?view=", "/client?view=ARCHIVED")) {
            Map<String, Object> model = modelOf(url);
            assertEquals(false, model.get("archivedView"), url);
            assertEquals(List.of("Nand Test", "robin"), names(model), url);
        }
    }
}
