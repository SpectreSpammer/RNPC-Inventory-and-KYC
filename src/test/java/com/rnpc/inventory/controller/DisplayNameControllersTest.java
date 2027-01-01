package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Every controller that names the signed-in person uses the same order (batch S1): full name, Google
 * first name, username. Covers the two dashboards, Build a PC, the landing page's status call and
 * the "signed by" labels. Real controllers, mocked services, no rendering.
 */
class DisplayNameControllersTest {

    private static final String EMAIL = "person@example.com";

    private final UserService users = mock(UserService.class);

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

    private void account(String fullName) {
        User u = new User();
        u.setId(1234567L);
        u.setUsername(EMAIL);
        u.setFullName(fullName);
        when(users.findByUsername(EMAIL)).thenReturn(Optional.of(u));
    }

    private static MockMvc mvc(Object controller) {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return MockMvcBuilders.standaloneSetup(controller).setValidator(validator)
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();
    }

    private Object nameOn(MockMvc mvc, String url, Authentication who) throws Exception {
        return mvc.perform(get(url).principal(who)).andReturn().getModelAndView().getModel().get("currentUsername");
    }

    /** full name, then Google first name, then username - for one place that returns the shown name. */
    private interface Shown {
        Object with(Authentication authentication) throws Exception;
    }

    private void assertNameOrder(String role, String fullName, Shown shown) throws Exception {
        account(fullName);
        assertEquals(fullName, shown.with(google(role, "Aiko")), "full name");
        account("");
        assertEquals("Aiko", shown.with(google(role, "Aiko")), "Google first name");
        assertEquals(EMAIL, shown.with(google(role, null)), "username");
    }

    @Test
    void theAdminDashboard() throws Exception {
        MockMvc mvc = mvc(new AdminDashboardController(mock(AdminDashboardService.class),
                mock(NotificationService.class), users));

        assertNameOrder("ROLE_ADMIN", "Test Admin", auth -> nameOn(mvc, "/admin/dashboard", auth));
    }

    @Test
    void theCustomerDashboard() throws Exception {
        MockMvc mvc = mvc(new DashboardController(mock(OrderService.class), mock(AppointmentService.class),
                mock(RepairRecordService.class), mock(SavedBuildService.class), users, mock(NotificationService.class),
                mock(com.rnpc.inventory.service.BuildDraftService.class)));

        assertNameOrder("ROLE_CUSTOMER", "Test User 2", auth -> nameOn(mvc, "/", auth));
    }

    @Test
    void buildAPc() throws Exception {
        MockMvc mvc = mvc(new BuildController(mock(CpuPartsService.class), mock(GpuPartsService.class),
                mock(MotherboardPartsService.class), mock(RamPartsService.class), mock(StoragePartsService.class),
                mock(PsuPartsService.class), mock(CasePartsService.class), mock(CoolerPartsService.class),
                users, mock(NotificationService.class)));

        assertNameOrder("ROLE_CUSTOMER", "Test User 2", auth -> nameOn(mvc, "/build", auth));
    }

    @Test
    void theLandingPagesGreeting() throws Exception {
        LoginController login = new LoginController(users, mock(NotificationService.class));

        assertNameOrder("ROLE_CUSTOMER", "Test User 2", auth -> login.authStatus(auth).get("displayName"));
    }

    // ---- "Signed by" labels stored on records ------------------------------------------------------

    private static Client client() {
        Client c = new Client();
        c.setClientId(12L);
        c.setFullName("nami san");
        return c;
    }

    @Test
    void markPaidAndMarkRefundedSignWithTheShownName() throws Exception {
        OrderService orders = mock(OrderService.class);
        Order order = new Order();
        order.setOrderId(40L);
        order.setClient(client());
        when(orders.getOrderById(40L)).thenReturn(order);
        MockMvc mvc = mvc(new OrderController(orders, mock(ClientService.class), users, mock(NotificationService.class), org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class)));
        account("");

        mvc.perform(put("/order/markPaid/40").principal(google("ROLE_ADMIN", "Aiko")));
        mvc.perform(put("/order/markRefunded/40").principal(google("ROLE_ADMIN", "Aiko")));

        verify(orders).markAsPaid(40L, "Aiko-34567");
        verify(orders).markRefunded(40L, "Aiko-34567");
    }

    @Test
    void confirmingAndRefundingAnAppointmentSignWithTheShownName() throws Exception {
        AppointmentService appointments = mock(AppointmentService.class);
        Appointment appointment = new Appointment();
        appointment.setAppointmentId(50L);
        appointment.setClient(client());
        appointment.setServiceType(Appointment.ServiceType.GENERAL_CONSULTATION);
        when(appointments.getAppointmentById(50L)).thenReturn(appointment);
        MockMvc mvc = mvc(new AppointmentController(mock(ClientService.class), appointments,
                mock(RepairRecordService.class), users, mock(NotificationService.class)));
        account("Test Admin");

        mvc.perform(put("/appointment/confirm/50").principal(google("ROLE_ADMIN", "Aiko")));
        mvc.perform(put("/appointment/markRefunded/50").principal(google("ROLE_ADMIN", "Aiko")));

        verify(appointments).confirmAppointment(50L, "Test Admin-34567");
        verify(appointments).markRefunded(50L, "Test Admin-34567");
    }

    @Test
    void aWalkInTicketIsReceivedByTheShownName() throws Exception {
        ClientService clients = mock(ClientService.class);
        when(clients.clientForBooking(any(), any(), anyBoolean(), any())).thenReturn(client());
        RepairRecordService repairs = mock(RepairRecordService.class);
        RepairRecord repair = new RepairRecord();
        repair.setRepairId(5L);
        when(repairs.createFromTicket(any(), any(), any())).thenReturn(repair);
        MockMvc mvc = mvc(new TicketController(clients, repairs, mock(NotificationService.class), users));
        account("");

        mvc.perform(post("/ticket/create").principal(google("ROLE_ADMIN", "Aiko"))
                .param("fullName", "nami san").param("contactNumber", "0917 234 5678")
                .param("deviceType", "Laptop").param("modelName", "Aspire 5").param("issueDescription", "no display"));

        verify(repairs).createFromTicket(any(), any(), eq("Aiko-34567"));
        verify(clients).clientForBooking(any(), any(), eq(true), eq("Staff Aiko-34567, walk-in ticket"));
    }
}
