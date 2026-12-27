package com.rnpc.inventory.controller;

import com.rnpc.inventory.dto.AdminRepairView;
import com.rnpc.inventory.dto.ClientOption;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.RepairRecord.RepairStatus;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The repair forms' client picker (customers batch D1): the add form never offers an archived
 * client, and the edit form offers the active clients plus the repair's own client even when that
 * one is archived, so a kept sale can still be saved. A kept sale also keeps its client's name.
 * Real RepairRecordController, mocked services, views not rendered.
 */
class RepairClientPickerTest {

    private final RepairRecordService repairService = mock(RepairRecordService.class);
    private final ClientService clientService = mock(ClientService.class);
    private final MockMvc mvc;

    private final Authentication admin = new UsernamePasswordAuthenticationToken(
            "admin@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

    RepairClientPickerTest() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new RepairRecordController(
                        repairService, clientService, mock(NotificationService.class), validator))
                .setValidator(validator)
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();
    }

    private static Client client(long id, String name, boolean archived) {
        Client c = new Client();
        c.setClientId(id);
        c.setFullName(name);
        if (archived) {
            c.setArchivedAt(new Date());
        }
        return c;
    }

    private static RepairRecord repairOf(Client client) {
        RepairRecord r = new RepairRecord();
        r.setRepairId(5L);
        r.setJobOrderNumber("JO-00005");
        r.setClient(client);
        r.setStatus(RepairStatus.COMPLETED);
        r.setCost(1500);
        return r;
    }

    @SuppressWarnings("unchecked")
    private List<Long> offeredOn(String url) throws Exception {
        List<ClientOption> options = (List<ClientOption>) mvc.perform(get(url).principal(admin)).andReturn()
                .getModelAndView().getModel().get("clientOptions");
        return options.stream().map(ClientOption::getId).toList();
    }

    @Test
    void theAddFormOffersOnlyTheActiveClients() throws Exception {
        Client active = client(1, "Nand Test", false);
        when(clientService.getActiveClients()).thenReturn(List.of(active));

        assertEquals(List.of(1L), offeredOn("/repair/create"));
    }

    @Test
    void theEditFormAddsTheRepairsOwnClientWhenItIsArchived() throws Exception {
        Client active = client(1, "Nand Test", false);
        Client archived = client(2, "nami san", true);
        when(clientService.getActiveClients()).thenReturn(List.of(active));
        when(repairService.getRepairRecordById(5L)).thenReturn(repairOf(archived));

        assertEquals(List.of(2L, 1L), offeredOn("/repair/edit/5"));
    }

    @Test
    void theEditFormDoesNotDuplicateAnActiveOwnClient() throws Exception {
        Client active = client(1, "Nand Test", false);
        when(clientService.getActiveClients()).thenReturn(List.of(active));
        when(repairService.getRepairRecordById(5L)).thenReturn(repairOf(active));

        assertEquals(List.of(1L), offeredOn("/repair/edit/5"));
    }

    @Test
    void aKeptSaleStillShowsTheArchivedClientsName() {
        AdminRepairView row = AdminRepairView.from(repairOf(client(2, "nami san", true)));

        assertEquals("nami san", row.getClientName());
    }
}
