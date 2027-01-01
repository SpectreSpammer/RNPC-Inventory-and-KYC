package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.repository.OrderRepository;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.CasePartsService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.CoolerPartsService;
import com.rnpc.inventory.service.CpuPartsService;
import com.rnpc.inventory.service.GpuPartsService;
import com.rnpc.inventory.service.MotherboardPartsService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.PsuPartsService;
import com.rnpc.inventory.service.RamPartsService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.StoragePartsService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BindingResult;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.hasProperty;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Receipts are screened like client and repair photos (ImageUploadValidator): a rejected one comes
 * back as an error on the receipt field with every other entry kept, and nothing is created, saved or
 * written. The checkout and booking paths run the real validator over mocked services (so nothing can
 * be written); the follow-up uploads run the real services over mocked repositories.
 */
class ReceiptUploadValidationTest {

    private static final String NOT_AN_IMAGE = "Choose a valid JPG or PNG image.";
    private static final String TOO_BIG = "Choose a JPG or PNG no larger than 5 MB.";

    private final ClientService clientService = mock(ClientService.class);
    private final OrderService orderService = mock(OrderService.class);
    private final AppointmentService appointmentService = mock(AppointmentService.class);
    private final RepairRecordService repairs = mock(RepairRecordService.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final OrderRepository orderRepo = mock(OrderRepository.class);
    private final AppointmentRepository appointmentRepo = mock(AppointmentRepository.class);
    private final Order order = new Order();
    private final Appointment appointment = new Appointment();

    private final Authentication owner = new UsernamePasswordAuthenticationToken("nami@example.com", "n/a",
            List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));

    /** Checkout and booking: services mocked, so a file can never be written. */
    private MockMvc mocked;
    /** Follow-up uploads: the real services over mocked repositories. */
    private MockMvc real;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        UserService users = mock(UserService.class);

        Client client = new Client();
        client.setClientId(12L);
        client.setFullName("nami san");
        when(clientService.clientForBooking(any(), any(), anyBoolean(), any())).thenReturn(client);
        order.setOrderId(40L);
        order.setOrderNumber("ORD-00040");
        when(orderService.createOrder(any(), any(), any(), any(), any(), any(), any())).thenReturn(order);
        appointment.setAppointmentId(50L);
        appointment.setServiceType(Appointment.ServiceType.LAPTOP_REPAIR);
        when(appointmentService.createAppointment(any(), any())).thenReturn(appointment);

        mocked = MockMvcBuilders.standaloneSetup(
                        new OrderController(orderService, clientService, users, notifications, org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class)),
                        new AppointmentController(clientService, appointmentService, repairs, users, notifications))
                .setValidator(validator)
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();

        // the follow-up uploads: an order and an appointment of nami's, each with a receipt on file
        User account = new User();
        account.setUsername("nami@example.com");
        Client linked = new Client();
        linked.setClientId(13L);
        linked.setFullName("nami san");
        linked.setUser(account);
        Order own = new Order();
        own.setOrderId(41L);
        own.setOrderNumber("ORD-00041");
        own.setClient(linked);
        own.setStatus(Order.OrderStatus.AWAITING_PAYMENT);
        own.setReceiptFileName("1700000000000_first.png");
        when(orderRepo.findById(41L)).thenReturn(Optional.of(own));
        Appointment booked = new Appointment();
        booked.setAppointmentId(51L);
        booked.setClient(linked);
        booked.setReceiptFileName("1700000000000_first.png");
        when(appointmentRepo.findById(51L)).thenReturn(Optional.of(booked));

        OrderService realOrders = new OrderService(orderRepo, mock(CpuPartsService.class), mock(GpuPartsService.class),
                mock(MotherboardPartsService.class), mock(RamPartsService.class), mock(StoragePartsService.class),
                mock(PsuPartsService.class), mock(CasePartsService.class), mock(CoolerPartsService.class));
        real = MockMvcBuilders.standaloneSetup(
                        new OrderController(realOrders, clientService, users, notifications, org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class)),
                        new AppointmentController(clientService, new AppointmentService(appointmentRepo, repairs), repairs,
                                users, notifications))
                .setValidator(validator)
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();
    }

    // ---- fixtures -----------------------------------------------------------------------------------

    private static byte[] image(String format) throws IOException {
        BufferedImage picture = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(picture, format, bytes);
        return bytes.toByteArray();
    }

    private static MockMultipartFile receipt(String fileName, String contentType, byte[] bytes) {
        return new MockMultipartFile("receiptFile", fileName, contentType, bytes);
    }

    private static MockMultipartFile textRenamedJpg() {
        return receipt("receipt.jpg", "image/jpeg", "this is plain text, not a picture".getBytes());
    }

    private static MockMultipartFile fiveMegabytesAndOneByte() {
        return receipt("big.png", "image/png", new byte[5 * 1024 * 1024 + 1]);
    }

    private static MockMultipartHttpServletRequestBuilder checkout(MockMultipartFile file) {
        MockMultipartHttpServletRequestBuilder request = multipart("/order/place");
        if (file != null) {
            request.file(file);
        }
        return (MockMultipartHttpServletRequestBuilder) request
                .param("cpuId", "1")
                .param("fullName", "Juan Typed")
                .param("contactNumber", "09171112222")
                .param("email", "juan@example.com")
                .param("paymentMethod", "GCASH")
                .param("fulfilmentMethod", "PICKUP")
                .param("referenceNumber", "REF-1");
    }

    private static MockMultipartHttpServletRequestBuilder booking(MockMultipartFile file) {
        MockMultipartHttpServletRequestBuilder request = multipart("/appointment/create");
        if (file != null) {
            request.file(file);
        }
        return (MockMultipartHttpServletRequestBuilder) request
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
                .param("referenceNumber", "REF-2");
    }

    private static MockMultipartHttpServletRequestBuilder followUp(String path, MockMultipartFile file) {
        MockMultipartHttpServletRequestBuilder request = multipart(path).file(file);
        request.with(r -> {
            r.setMethod("PUT");
            return r;
        });
        return request;
    }

    private static String receiptMessage(MvcResult result, String attribute) {
        BindingResult errors = (BindingResult) result.getModelAndView().getModel()
                .get(BindingResult.MODEL_KEY_PREFIX + attribute);
        return errors.getFieldError("receiptFile").getDefaultMessage();
    }

    private void assertNothingCreated() {
        verify(clientService, never()).clientForBooking(any(), any(), anyBoolean(), any());
        verify(clientService, never()).saveClient(any(), any());
        verify(orderService, never()).createOrder(any(), any(), any(), any(), any(), any(), any());
        verify(appointmentService, never()).createAppointment(any(), any());
        verify(repairs, never()).createFromAppointment(any(), any(), any());
        verifyNoInteractions(notifications);
    }

    // ---- checkout -----------------------------------------------------------------------------------

    @Test
    void checkoutRejectsATextFileRenamedJpgOnTheReceiptFieldAndKeepsTheForm() throws Exception {
        MvcResult result = mocked.perform(checkout(textRenamedJpg()))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("checkoutDto", "receiptFile"))
                .andExpect(model().attribute("checkoutDto", hasProperty("fullName", is("Juan Typed"))))
                .andExpect(model().attribute("checkoutDto", hasProperty("referenceNumber", is("REF-1"))))
                .andReturn();

        assertEquals(NOT_AN_IMAGE, receiptMessage(result, "checkoutDto"));
        assertNothingCreated();
    }

    @Test
    void checkoutRejectsAFileOverFiveMegabytes() throws Exception {
        MvcResult result = mocked.perform(checkout(fiveMegabytesAndOneByte()))
                .andExpect(model().attributeHasFieldErrors("checkoutDto", "receiptFile"))
                .andReturn();

        assertEquals(TOO_BIG, receiptMessage(result, "checkoutDto"));
        assertNothingCreated();
    }

    @Test
    void checkoutAcceptsAValidPngAndAValidJpeg() throws Exception {
        mocked.perform(checkout(receipt("receipt.png", "image/png", image("png"))))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/order/40"));
        mocked.perform(checkout(receipt("receipt.jpg", "image/jpeg", image("jpg"))))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/order/40"));

        verify(orderService, times(2)).createOrder(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void checkoutWithNoReceiptStillWorks() throws Exception {
        mocked.perform(checkout(null)).andExpect(redirectedUrl("/order/40"));

        verify(orderService).createOrder(any(), any(), any(), any(), any(), any(), any());
    }

    // ---- booking ------------------------------------------------------------------------------------

    @Test
    void bookingRejectsATextFileRenamedJpgOnTheReceiptFieldAndKeepsTheForm() throws Exception {
        MvcResult result = mocked.perform(booking(textRenamedJpg()))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("appointmentDto", "receiptFile"))
                .andExpect(model().attribute("appointmentDto", hasProperty("fullName", is("Juan Typed"))))
                .andExpect(model().attribute("appointmentDto", hasProperty("referenceNumber", is("REF-2"))))
                .andReturn();

        assertEquals(NOT_AN_IMAGE, receiptMessage(result, "appointmentDto"));
        assertNothingCreated();
    }

    @Test
    void bookingRejectsAFileOverFiveMegabytes() throws Exception {
        MvcResult result = mocked.perform(booking(fiveMegabytesAndOneByte()))
                .andExpect(model().attributeHasFieldErrors("appointmentDto", "receiptFile"))
                .andReturn();

        assertEquals(TOO_BIG, receiptMessage(result, "appointmentDto"));
        assertNothingCreated();
    }

    @Test
    void bookingAcceptsAValidPngAndAValidJpeg() throws Exception {
        mocked.perform(booking(receipt("receipt.png", "image/png", image("png"))))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/appointment/50"));
        mocked.perform(booking(receipt("receipt.jpg", "image/jpeg", image("jpg"))))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/appointment/50"));

        verify(appointmentService, times(2)).createAppointment(any(), any());
    }

    @Test
    void bookingWithNoReceiptStillWorks() throws Exception {
        mocked.perform(booking(null)).andExpect(redirectedUrl("/appointment/50"));

        verify(appointmentService).createAppointment(any(), any());
    }

    // ---- the later "Upload Receipt" on an existing order or appointment ------------------------------

    @Test
    void aRejectedFollowUpOrderReceiptFlashesTheReasonAndChangesNothing() throws Exception {
        real.perform(followUp("/order/uploadReceipt/41", textRenamedJpg()).principal(owner))
                .andExpect(redirectedUrl("/order"))
                .andExpect(flash().attribute("receiptError", "Your receipt was not uploaded. " + NOT_AN_IMAGE));

        verify(orderRepo, never()).save(any());
        assertEquals("1700000000000_first.png", orderRepo.findById(41L).get().getReceiptFileName());
        verifyNoInteractions(notifications);
    }

    @Test
    void aRejectedFollowUpAppointmentReceiptFlashesTheReasonAndChangesNothing() throws Exception {
        real.perform(followUp("/appointment/uploadReceipt/51", fiveMegabytesAndOneByte()).principal(owner))
                .andExpect(redirectedUrl("/appointment"))
                .andExpect(flash().attribute("receiptError", "Your receipt was not uploaded. " + TOO_BIG));

        verify(appointmentRepo, never()).save(any());
        assertEquals("1700000000000_first.png", appointmentRepo.findById(51L).get().getReceiptFileName());
        verifyNoInteractions(notifications);
    }
}
