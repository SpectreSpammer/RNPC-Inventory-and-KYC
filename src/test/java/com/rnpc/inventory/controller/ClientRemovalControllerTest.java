package com.rnpc.inventory.controller;

import com.rnpc.inventory.dto.ClientDeleteSummary;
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

import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * DELETE /client/delete/{id} and the archived-client rules on the other client routes (customers
 * batch D1). Real ClientController, mocked services, views not rendered - no Spring context,
 * templates or database. Who may reach these routes is the filter chain's job
 * (AdminOnlyCustomerRoutesSecurityTest).
 */
class ClientRemovalControllerTest {

    private final ClientService service = mock(ClientService.class);
    private final RepairRecordService repairs = mock(RepairRecordService.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new ClientController(service, repairs, mock(NotificationService.class), mock(com.rnpc.inventory.service.UserService.class)))
            .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();

    private final Authentication admin = new UsernamePasswordAuthenticationToken(
            "admin@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    private static Client nami() {
        Client c = new Client();
        c.setClientId(12L);
        c.setFullName("nami san");
        return c;
    }

    private static Client archivedNami() {
        Client c = nami();
        c.setArchivedAt(new Date());
        return c;
    }

    // ---- DELETE /client/delete/{id} ----------------------------------------------------------------

    @Test
    void aRemovalThatKeptSalesRedirectsToTheListWithTheMessage() throws Exception {
        when(service.getActiveClientById(12L)).thenReturn(nami());
        when(service.removeClient(12L)).thenReturn(new ClientDeleteSummary("nami san", false, 5, 3, 0, 3, 2, 0));

        mvc.perform(delete("/client/delete/12").principal(admin))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/client"))
                .andExpect(flash().attribute("removedMessage", "nami san was removed. 8 sale records were kept."));
    }

    @Test
    void aRemovalWithNoSalesSaysOnlyThatTheCustomerWasRemoved() throws Exception {
        when(service.getActiveClientById(12L)).thenReturn(nami());
        when(service.removeClient(12L)).thenReturn(new ClientDeleteSummary("nami san", false, 0, 0, 0, 2, 0, 0));

        mvc.perform(delete("/client/delete/12").principal(admin))
                .andExpect(redirectedUrl("/client"))
                .andExpect(flash().attribute("removedMessage", "nami san was removed."));
    }

    @Test
    void oneKeptSaleReadsInTheSingular() throws Exception {
        when(service.getActiveClientById(12L)).thenReturn(nami());
        when(service.removeClient(12L)).thenReturn(new ClientDeleteSummary("nami san", false, 1, 0, 0, 0, 0, 0));

        mvc.perform(delete("/client/delete/12").principal(admin))
                .andExpect(flash().attribute("removedMessage", "nami san was removed. 1 sale record was kept."));
    }

    @Test
    void aFailureComesBackAsAMessageNeverA500() throws Exception {
        when(service.getActiveClientById(12L)).thenReturn(nami());
        when(service.removeClient(12L)).thenThrow(new IllegalStateException("could not execute statement"));

        mvc.perform(delete("/client/delete/12").principal(admin))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/client"))
                .andExpect(flash().attributeExists("removeError"))
                .andExpect(flash().attributeCount(1));
        String message = (String) mvc.perform(delete("/client/delete/12").principal(admin))
                .andReturn().getFlashMap().get("removeError");
        assertEquals("nami san could not be removed, so nothing was deleted. Please try again.", message);
    }

    @Test
    void anUnknownIdIsA404() throws Exception {
        when(service.getActiveClientById(99L)).thenThrow(new IllegalArgumentException("Invalid client Id: 99"));

        mvc.perform(delete("/client/delete/99").principal(admin)).andExpect(status().isNotFound());
        verify(service, never()).removeClient(any());
    }

    @Test
    void anAlreadyArchivedIdIsA404() throws Exception {
        when(service.getActiveClientById(12L)).thenThrow(new IllegalArgumentException("Client is archived: 12"));

        mvc.perform(delete("/client/delete/12").principal(admin)).andExpect(status().isNotFound());
        verify(service, never()).removeClient(any());
    }

    // ---- Edit and update refuse an archived client ---------------------------------------------------

    @Test
    void theEditFormForAnArchivedClientIsA404() throws Exception {
        when(service.getClientById(12L)).thenReturn(archivedNami());

        mvc.perform(get("/client/edit/12").principal(admin)).andExpect(status().isNotFound());
    }

    @Test
    void savingAnEditForAnArchivedClientIsA404AndSavesNothing() throws Exception {
        when(service.isArchived(12L)).thenReturn(true);

        mvc.perform(put("/client/update/12").principal(admin)
                        .param("fullName", "nami san").param("contactNumber", "0917 234 5678"))
                .andExpect(status().isNotFound());
        verify(service, never()).updateClient(any(), any());
    }

    // ---- Details page for an archived client -------------------------------------------------------

    @Test
    void anArchivedClientStaysReachableReadOnlyWithoutADeleteSummary() throws Exception {
        when(service.getClientById(12L)).thenReturn(archivedNami());

        mvc.perform(get("/client/view/12").principal(admin))
                .andExpect(status().isOk())
                .andExpect(view().name("clients/clientView"))
                .andExpect(model().attribute("archived", true))
                .andExpect(model().attributeDoesNotExist("deleteSummary"));
        verify(service, never()).deleteSummaryFor(any());
    }

    @Test
    void anActiveClientsDetailsCarryTheDeleteSummary() throws Exception {
        Client c = nami();
        ClientDeleteSummary summary = new ClientDeleteSummary("nami san", false, 0, 0, 0, 1, 0, 0);
        when(service.getClientById(12L)).thenReturn(c);
        when(service.deleteSummaryFor(c)).thenReturn(summary);

        mvc.perform(get("/client/view/12").principal(admin))
                .andExpect(model().attribute("archived", false))
                .andExpect(model().attribute("deleteSummary", summary));
    }

    // ---- The Customers list ----------------------------------------------------------------------

    @Test
    void theCustomersListShowsOnlyActiveClientsAndCarriesTheDeleteInfo() throws Exception {
        Client active = nami();
        ClientDeleteSummary summary = new ClientDeleteSummary("nami san", false, 0, 0, 0, 0, 0, 0);
        when(service.getActiveClients()).thenReturn(List.of(active));
        when(repairs.getRepairRecordsGroupedByClient()).thenReturn(Map.of());
        when(service.deleteSummaries(any(), any())).thenReturn(Map.of(12L, summary));

        var result = mvc.perform(get("/client").principal(admin)).andExpect(status().isOk()).andReturn();
        var model = result.getModelAndView().getModel();

        assertEquals(1, ((List<?>) model.get("clients")).size());
        assertEquals(Map.of(12L, summary), model.get("deleteInfo"));
    }
}
