package com.rnpc.inventory.controller;

import com.rnpc.inventory.dto.AppointmentDto;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.TypedContact;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * A booking made with a number that belongs to another customer's record: what was typed is kept on
 * the booking, the record is left alone, and the admin's notification names both.
 */
class BookingTypedContactTest {

    private final ClientService clientService = mock(ClientService.class);
    private final OrderService orderService = mock(OrderService.class);
    private final AppointmentRepository appointmentRepo = mock(AppointmentRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final Client record = new Client();

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        record.setClientId(12L);
        record.setFullName("Nami Record");
        record.setContactNumber("0917 111 2222");
        record.setAddress("1 Record Street");
        when(clientService.clientForBooking(any(), any(), anyBoolean(), any())).thenReturn(record);

        when(orderService.createOrder(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            Order order = new Order();
            order.setOrderId(40L);
            order.setOrderNumber("ORD-00040");
            order.setClient(call.getArgument(0));
            order.setTypedContact(call.getArgument(1));
            return order;
        });
        when(appointmentRepo.save(any())).thenAnswer(call -> {
            Appointment appointment = call.getArgument(0);
            appointment.setAppointmentId(50L);
            return appointment;
        });

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        UserService users = mock(UserService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new OrderController(orderService, clientService, users, notifications, org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class)),
                        new AppointmentController(clientService, new AppointmentService(appointmentRepo, mock(RepairRecordService.class)),
                                mock(RepairRecordService.class), users, notifications))
                .setValidator(validator)
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();
    }

    private String notice() {
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifications).notifyAdmin(message.capture(), any(), anyLong());
        return message.getValue();
    }

    @Test
    void anOrderKeepsWhatWasTypedIncludingADifferentAddress() throws Exception {
        mvc.perform(post("/order/place")
                .param("cpuId", "1")
                .param("fullName", "Juan Typed")
                .param("contactNumber", "09171112222")
                .param("email", "juan@example.com")
                .param("address", "2 Typed Road")
                .param("paymentMethod", "GCASH")
                .param("fulfilmentMethod", "DELIVERY")
                .param("referenceNumber", "REF-1"));

        ArgumentCaptor<TypedContact> typed = ArgumentCaptor.forClass(TypedContact.class);
        verify(orderService).createOrder(eq(record), typed.capture(), any(), any(), any(), any(), any());
        assertEquals("Juan Typed", typed.getValue().getName());
        assertEquals("0917 111 2222", typed.getValue().getNumber());
        assertEquals("juan@example.com", typed.getValue().getEmail());
        assertEquals("2 Typed Road", typed.getValue().getAddress());
        assertEquals("1 Record Street", record.getAddress(), "the record itself is not rewritten");
        verify(clientService, never()).saveClient(any(), any());
        assertTrue(notice().startsWith("Juan Typed (customer record: Nami Record) placed order ORD-00040"), notice());
    }

    @Test
    void anAppointmentKeepsWhatWasTyped() throws Exception {
        mvc.perform(post("/appointment/create")
                .param("fullName", "Juan Typed")
                .param("contactNumber", "09171112222")
                .param("email", "juan@example.com")
                .param("address", "2 Typed Road")
                .param("deviceType", "Laptop")
                .param("serviceType", "LAPTOP_REPAIR")
                .param("deviceCategory", "REGULAR_LAPTOP")
                .param("preferredDate", LocalDate.now().plusDays(3).toString())
                .param("preferredTime", "10:00")
                .param("issueDescription", "No display")
                .param("paymentMethod", "GCASH")
                .param("referenceNumber", "REF-2"));

        ArgumentCaptor<Appointment> saved = ArgumentCaptor.forClass(Appointment.class);
        verify(appointmentRepo).save(saved.capture());
        TypedContact typed = saved.getValue().getTypedContact();
        assertEquals("Juan Typed", typed.getName());
        assertEquals("0917 111 2222", typed.getNumber());
        assertEquals("juan@example.com", typed.getEmail());
        assertEquals("2 Typed Road", typed.getAddress());
        assertTrue(notice().startsWith("Juan Typed (customer record: Nami Record) requested Laptop Repair"), notice());
    }

    @Test
    void aNameOrEmailTooLongForItsColumnIsRefused() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        AppointmentDto dto = new AppointmentDto();
        dto.setFullName("a".repeat(256));
        dto.setEmail("a".repeat(64) + "@" + ("b".repeat(60) + ".").repeat(4) + "com");

        var errors = validator.validate(dto);

        assertTrue(errors.stream().anyMatch(e -> e.getMessage().equals("The full name cannot exceed 255 characters")));
        assertTrue(errors.stream().anyMatch(e -> e.getMessage().equals("The email cannot exceed 255 characters")));
    }
}
