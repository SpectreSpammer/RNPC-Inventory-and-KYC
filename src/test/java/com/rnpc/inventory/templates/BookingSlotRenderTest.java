package com.rnpc.inventory.templates;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.controller.AppointmentController;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.ProfilePhotoService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import com.rnpc.inventory.dto.AppointmentDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/**
 * The chosen slot survives a validation error on the booking form: the date and time are written
 * back as the date and time inputs can read them. The side summary is filled in the browser by the
 * page's script from those two inputs, so their values are what is asserted here.
 */
class BookingSlotRenderTest {

    private static final String DATE = LocalDate.now().plusDays(20).toString();
    private static final String TIME = "14:30";

    private final AppointmentService appointments = mock(AppointmentService.class);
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

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        UserService users = mock(UserService.class);
        ClientService clients = mock(ClientService.class);
        when(clients.clientForBooking(any(), any(), anyBoolean(), any())).thenReturn(new Client());
        Appointment booked = new Appointment();
        booked.setAppointmentId(50L);
        booked.setServiceType(Appointment.ServiceType.LAPTOP_REPAIR);
        when(appointments.createAppointment(any(), any())).thenReturn(booked);

        mvc = MockMvcBuilders.standaloneSetup(new AppointmentController(clients, appointments,
                        mock(RepairRecordService.class), users, mock(NotificationService.class)))
                .setControllerAdvice(new GlobalNavAttributes(users, mock(ProfilePhotoService.class)))
                .setValidator(validator)
                .setViewResolvers(views).build();
    }

    private static MockMultipartHttpServletRequestBuilder booking(String date, String time, String fullName,
                                                                  MockMultipartFile receipt) {
        MockMultipartHttpServletRequestBuilder request = multipart("/appointment/create");
        if (receipt != null) {
            request.file(receipt);
        }
        request.locale(Locale.US);
        return (MockMultipartHttpServletRequestBuilder) request
                .param("serviceType", "LAPTOP_REPAIR")
                .param("deviceType", "Laptop")
                .param("deviceCategory", "REGULAR_LAPTOP")
                .param("issueDescription", "No display")
                .param("preferredDate", date)
                .param("preferredTime", time)
                .param("fullName", fullName)
                .param("contactNumber", "09171112222")
                .param("email", "juan@example.com")
                .param("address", "2 Typed Road")
                .param("paymentMethod", "GCASH")
                .param("referenceNumber", "REF-2");
    }

    private static MockMultipartFile badReceipt() {
        return new MockMultipartFile("receiptFile", "receipt.jpg", "image/jpeg", "plain text".getBytes());
    }

    private String render(MockMultipartHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        return response.getContentAsString();
    }

    /** The value attribute of the input with this id. */
    private static String valueOf(String html, String id) {
        Matcher input = Pattern.compile("<input[^>]*id=\"" + id + "\"[^>]*>").matcher(html);
        assertTrue(input.find(), "no input " + id);
        Matcher value = Pattern.compile("value=\"([^\"]*)\"").matcher(input.group());
        assertTrue(value.find(), "no value on " + input.group());
        return value.group(1);
    }

    @Test
    void aRejectedReceiptKeepsTheChosenDateAndTime() throws Exception {
        String html = render(booking(DATE, TIME, "Juan Typed", badReceipt()));

        assertTrue(html.contains("Choose a valid JPG or PNG image."), html);
        assertEquals(DATE, valueOf(html, "preferredDate"));
        assertEquals(TIME, valueOf(html, "preferredTime"));
        // the summary the script fills from those two inputs is on the page
        assertTrue(html.contains("data-summary=\"preferredDate\""), html);
        assertTrue(html.contains("data-summary=\"preferredTime\""), html);
        verify(appointments, never()).createAppointment(any(), any());
    }

    @Test
    void anyOtherValidationErrorKeepsThemToo() throws Exception {
        String html = render(booking(DATE, TIME, "", null));

        assertEquals(DATE, valueOf(html, "preferredDate"));
        assertEquals(TIME, valueOf(html, "preferredTime"));
    }

    @Test
    void theValuesWrittenBackAreAcceptedWhenPostedAgain() throws Exception {
        String html = render(booking(DATE, TIME, "Juan Typed", badReceipt()));

        var response = mvc.perform(booking(valueOf(html, "preferredDate"), valueOf(html, "preferredTime"),
                "Juan Typed", null)).andReturn().getResponse();

        assertEquals("/appointment/50", response.getRedirectedUrl());
    }

    @Test
    void aTimeWithSecondsIsStillAccepted() throws Exception {
        mvc.perform(booking(DATE, "14:30:00", "Juan Typed", null));

        ArgumentCaptor<AppointmentDto> booked = ArgumentCaptor.forClass(AppointmentDto.class);
        verify(appointments).createAppointment(any(), booked.capture());
        assertEquals(LocalTime.of(14, 30), booked.getValue().getPreferredTime());
    }
}
