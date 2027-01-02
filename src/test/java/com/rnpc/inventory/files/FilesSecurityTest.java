package com.rnpc.inventory.files;

import com.rnpc.inventory.config.SecurityConfig;
import com.rnpc.inventory.config.WebConfig;
import com.rnpc.inventory.security.CustomOAuth2UserService;
import com.rnpc.inventory.security.CustomOidcUserService;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.RepairRecordService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The real SecurityConfig and WebConfig together with the file controller, signed out (batch S1).
 * Before this batch a file in public/images/ was a static resource anyone could load; this proves
 * the mapping is gone. Stubbed services, no Spring Boot app, no database.
 */
class FilesSecurityTest {

    @Configuration
    @EnableWebMvc
    @Import({SecurityConfig.class, WebConfig.class, FileController.class})
    static class TestConfig {
        @Bean CustomOAuth2UserService oAuth2UserService() { return mock(CustomOAuth2UserService.class); }
        @Bean CustomOidcUserService oidcUserService() { return mock(CustomOidcUserService.class); }
        @Bean PublicImages publicImages() {
            PublicImages images = mock(PublicImages.class);
            when(images.isPublic("Samsung 980 pro.jpg")).thenReturn(true); // stands in for a part photo
            return images;
        }
        @Bean StoredFiles storedFiles() { return new StoredFiles("public/images", false); }
        @Bean ClientService clientService() { return mock(ClientService.class); }
        // the real services throw for an id they do not know
        @Bean RepairRecordService repairRecordService() {
            RepairRecordService service = mock(RepairRecordService.class);
            when(service.getRepairRecordById(1L)).thenThrow(new IllegalArgumentException("Invalid repair record Id: 1"));
            return service;
        }
        @Bean OrderService orderService() {
            OrderService service = mock(OrderService.class);
            when(service.getOrderById(1L)).thenThrow(new IllegalArgumentException("Invalid order Id: 1"));
            return service;
        }
        @Bean AppointmentService appointmentService() {
            AppointmentService service = mock(AppointmentService.class);
            when(service.getAppointmentById(1L)).thenThrow(new IllegalArgumentException("Invalid appointment Id: 1"));
            return service;
        }
        @Bean ClientRegistrationRepository clientRegistrationRepository() {
            return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId("google")
                    .clientId("test").clientSecret("test")
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                    .authorizationUri("https://example.invalid/auth")
                    .tokenUri("https://example.invalid/token")
                    .build());
        }
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    @BeforeAll
    static void startContext() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", FilterChainProxy.class))
                .build();
    }

    @AfterAll
    static void stopContext() {
        context.close();
    }

    @Test
    void anExistingFileThatIsNotAllowedIsNoLongerServedStatically() throws Exception {
        assertTrue(Files.isRegularFile(Path.of("public/images/maribank-qr.png")), "the fixture file must exist");

        // the mocked allow-list refuses this name, so only a static mapping could still return it
        mvc.perform(get("/images/maribank-qr.png")).andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
    }

    @Test
    void anAllowedImageLoadsSignedOut() throws Exception {
        assertEquals(200, mvc.perform(get("/images/{n}", "Samsung 980 pro.jpg")).andReturn().getResponse().getStatus());
    }

    @Test
    void theSignedOutVisitorGets404FromEveryPrivateRoute() throws Exception {
        for (String url : new String[]{"/files/client/1/photo", "/files/repair/1/photo",
                "/files/order/1/receipt", "/files/appointment/1/receipt"}) {
            int status = mvc.perform(get(url)).andReturn().getResponse().getStatus();
            // the client photo is refused before any lookup; the others have no record in the stubs
            assertEquals(404, status, url);
        }
    }
}
