package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

/**
 * GET /order/{id} and GET /appointment/{id} are no longer open to anyone who can count (batch S1):
 * admin or owner, plus the browser session that has just placed or booked it. Everyone else gets the
 * same 404 as for an id that does not exist. Real controllers, mocked services, views not rendered.
 */
class PlacedRecordAccessTest {

    private final OrderService orderService = mock(OrderService.class);
    private final AppointmentService appointmentService = mock(AppointmentService.class);
    private final ClientService clientService = mock(ClientService.class);
    private final UserService userService = mock(UserService.class);
    private MockMvc mvc;

    private final Authentication admin = signedIn("shop@example.com", "ROLE_ADMIN");
    private final Authentication nami = signedIn("nami@example.com", "ROLE_CUSTOMER");
    private final Authentication other = signedIn("robin@example.com", "ROLE_CUSTOMER");

    private static Authentication signedIn(String username, String role) {
        return new UsernamePasswordAuthenticationToken(username, "n/a", List.of(new SimpleGrantedAuthority(role)));
    }

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        NotificationService notifications = mock(NotificationService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new OrderController(orderService, clientService, userService, notifications, org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class)),
                        new AppointmentController(clientService, appointmentService, mock(RepairRecordService.class),
                                userService, notifications))
                .setValidator(validator)
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();

        User account = new User();
        account.setUsername("nami@example.com");
        Client client = new Client();
        client.setClientId(12L);
        client.setFullName("nami san");
        client.setUser(account);

        Order order = new Order();
        order.setOrderId(40L);
        order.setClient(client);
        order.setStatus(Order.OrderStatus.AWAITING_PAYMENT);
        when(orderService.getOrderById(40L)).thenReturn(order);
        when(orderService.getOrderById(99L)).thenThrow(new IllegalArgumentException("Invalid order Id: 99"));
        when(orderService.createOrder(any(), any(), any(), any(), any(), any(), any())).thenReturn(order);

        Appointment appointment = new Appointment();
        appointment.setAppointmentId(50L);
        appointment.setClient(client);
        appointment.setServiceType(Appointment.ServiceType.GENERAL_CONSULTATION);
        when(appointmentService.getAppointmentById(50L)).thenReturn(appointment);
        when(appointmentService.getAppointmentById(99L))
                .thenThrow(new IllegalArgumentException("Invalid appointment Id: 99"));
        when(appointmentService.createAppointment(any(), any())).thenReturn(appointment);
        when(clientService.clientForBooking(any(), any(), anyBoolean(), any())).thenReturn(client);
    }

    private int statusOf(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    @Test
    void onlyAnAdminOrTheOwnerMayOpenAnOrderOrAppointment() throws Exception {
        for (String url : new String[]{"/order/40", "/appointment/50"}) {
            assertEquals(404, statusOf(get(url)), "signed out " + url);
            assertEquals(404, statusOf(get(url).principal(other)), "another customer " + url);
            assertEquals(200, statusOf(get(url).principal(nami)), "owner " + url);
            assertEquals(200, statusOf(get(url).principal(admin)), "admin " + url);
        }
    }

    @Test
    void anUnknownIdIsTheSame404() throws Exception {
        assertEquals(404, statusOf(get("/order/99").principal(admin)));
        assertEquals(404, statusOf(get("/appointment/99").principal(admin)));
    }

    @Test
    void aGuestWhoJustPlacedAnOrderCanSeeItsConfirmationAndNobodyElseCan() throws Exception {
        MockHttpSession guest = new MockHttpSession();

        mvc.perform(post("/order/place").session(guest)
                        .param("cpuId", "1")
                        .param("fullName", "nami san")
                        .param("contactNumber", "0917 234 5678")
                        .param("email", "nami@example.com")
                        .param("paymentMethod", "GCASH")
                        .param("fulfilmentMethod", "PICKUP")
                        .param("referenceNumber", "REF-1"))
                .andExpect(redirectedUrl("/order/40"));

        assertEquals(200, statusOf(get("/order/40").session(guest)));
        assertEquals(404, statusOf(get("/order/40").session(new MockHttpSession())));
        // placing an order says nothing about appointments
        assertEquals(404, statusOf(get("/appointment/50").session(guest)));
    }

    @Test
    void aGuestWhoJustBookedCanSeeThatAppointmentAndNobodyElseCan() throws Exception {
        MockHttpSession guest = new MockHttpSession();

        mvc.perform(post("/appointment/create").session(guest)
                        .param("fullName", "nami san")
                        .param("contactNumber", "0917 234 5678")
                        .param("email", "nami@example.com")
                        .param("address", "1 Grand Line")
                        .param("deviceType", "Laptop")
                        .param("serviceType", "GENERAL_CONSULTATION")
                        .param("preferredDate", LocalDate.now().plusDays(3).toString())
                        .param("preferredTime", "10:00")
                        .param("issueDescription", "no display")
                        .param("paymentMethod", "GCASH")
                        .param("referenceNumber", "REF-2"))
                .andExpect(redirectedUrl("/appointment/50"));

        assertEquals(200, statusOf(get("/appointment/50").session(guest)));
        assertEquals(404, statusOf(get("/appointment/50").session(new MockHttpSession())));
        assertEquals(404, statusOf(get("/order/40").session(guest)));
    }
}
