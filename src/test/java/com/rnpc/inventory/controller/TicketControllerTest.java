package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.view.InternalResourceViewResolver;


import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Email, address and brand are optional (batch 5); which record the ticket goes on is
 * ClientService.clientForBooking's rule (see BookingLinkTest, which runs it for real).
 * Real TicketController and validation, mocked services; views are not rendered (only their names
 * are checked), so this needs no Spring context, templates or database.
 */
class TicketControllerTest {

    private final ClientService clientService = mock(ClientService.class);
    private final RepairRecordService repairRecordService = mock(RepairRecordService.class);
    private final NotificationService notificationService = mock(NotificationService.class);
    private final UserService userService = mock(UserService.class);
    private final MockMvc mvc;

    TicketControllerTest() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        InternalResourceViewResolver resolver = new InternalResourceViewResolver("/views/", ".html");
        // No Authentication is resolved in a standalone MockMvc setup (null by default), so
        // TicketController's receivedByEmployeeId lookup short-circuits before touching
        // userService here - these tests don't need to stub it.
        mvc = MockMvcBuilders.standaloneSetup(new TicketController(clientService, repairRecordService, notificationService, userService))
                .setValidator(validator).setViewResolvers(resolver).build();
    }

    private static Client client(long id, String fullName) {
        Client c = new Client();
        c.setClientId(id);
        c.setFullName(fullName);
        return c;
    }

    private static RepairRecord repair(long id, String jobOrderNumber) {
        RepairRecord r = new RepairRecord();
        r.setRepairId(id);
        r.setJobOrderNumber(jobOrderNumber);
        return r;
    }

    private MockHttpServletRequestBuilder validForm() {
        return validForm("Walk-in Customer", "0999 000 0000");
    }

    private MockHttpServletRequestBuilder validForm(String fullName, String contactNumber) {
        return post("/ticket/create")
                .param("fullName", fullName)
                .param("contactNumber", contactNumber)
                .param("deviceType", "Laptop")
                .param("modelName", "Aspire 5")
                .param("issueDescription", "Won't turn on");
    }

    // ---- Email, address and brand: optional (batch 5) ---------------------------------------------

    @Test
    void creatingATicketWithNoEmailAddressOrBrandIsSaved() throws Exception {
        Client newClient = client(5L, "Walk-in Customer");
        when(clientService.clientForBooking(any(), isNull(), eq(true), eq("Staff, walk-in ticket"))).thenReturn(newClient);
        when(repairRecordService.createFromTicket(eq(newClient), any(), any())).thenReturn(repair(1L, "SUP-00001"));

        mvc.perform(validForm())
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/ticket/1"));
        verify(repairRecordService).createFromTicket(eq(newClient), any(), any());
    }

    @Test
    void aMalformedEmailIsStillRejectedEvenThoughEmailIsOptional() throws Exception {
        mvc.perform(validForm().param("email", "not-an-email"))
                .andExpect(status().isOk())
                .andExpect(view().name("tickets/ticketCreate"))
                .andExpect(model().attributeHasFieldErrorCode("ticketDto", "email", "Email"));
        verify(clientService, never()).clientForBooking(any(), any(), anyBoolean(), any());
    }

    @Test
    void anAddressOverTheLimitIsStillRejectedEvenThoughAddressIsOptional() throws Exception {
        mvc.perform(validForm().param("address", "x".repeat(501)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrorCode("ticketDto", "address", "Size"));
        verify(clientService, never()).clientForBooking(any(), any(), anyBoolean(), any());
    }

    // ---- A matched client keeps its own data; only blanks are filled in (batch 5) ------------------

    @Test
    void aMatchedClientIsOfferedTheTypedDetailsToFillInAnyBlanks() throws Exception {
        // The actual "keep what's there, fill only blanks" rule is ClientService's own
        // (see ClientServiceTest.fillMissingDetailsNeverOverwritesAnExistingValue) - this just
        // confirms the controller hands the typed values to it rather than to saveClient.
        Client existing = client(9L, "Nand Test");
        when(clientService.clientForBooking(any(), isNull(), eq(true), any())).thenReturn(existing);
        when(repairRecordService.createFromTicket(eq(existing), any(), any())).thenReturn(repair(3L, "SUP-00003"));

        mvc.perform(validForm().param("email", "typed@example.com").param("address", "Typed Address"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/ticket/3"));
        verify(clientService).fillMissingDetails(existing, "Walk-in Customer", "typed@example.com", "Typed Address");
    }

    // ---- The client copy as a PDF (batch P1) -------------------------------------------------------

    @Test
    void theClientCopyPdfIsServedInlineAsAPdfThatIsNeverCached() throws Exception {
        RepairRecord r = repair(15L, "JO-00015");
        r.setClient(client(1L, "Nand Test"));
        when(repairRecordService.getRepairRecordById(15L)).thenReturn(r);

        byte[] body = mvc.perform(get("/ticket/15/pdf"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andExpect(header().string("Content-Disposition", "inline; filename=\"JO-00015.pdf\""))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();

        assertEquals("%PDF", new String(body, 0, 4, java.nio.charset.StandardCharsets.US_ASCII));
    }

    @Test
    void anUnknownRepairIdIsA404OnThePdfRoute() throws Exception {
        when(repairRecordService.getRepairRecordById(999L))
                .thenThrow(new IllegalArgumentException("Invalid repair record Id: 999"));

        mvc.perform(get("/ticket/999/pdf")).andExpect(status().isNotFound());
    }
}
