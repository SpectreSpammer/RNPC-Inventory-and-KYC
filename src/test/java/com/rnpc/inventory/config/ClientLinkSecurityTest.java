package com.rnpc.inventory.config;

import com.rnpc.inventory.controller.ClientController;
import com.rnpc.inventory.security.CustomOAuth2UserService;
import com.rnpc.inventory.security.CustomOidcUserService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Only an admin can link or unlink a record, posting directly included. The real SecurityConfig in
 * front of the real ClientController, so a refused request is one the service never hears about.
 */
class ClientLinkSecurityTest {

    private static final ClientService clients = mock(ClientService.class);

    @Configuration
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class TestConfig {
        @Bean CustomOAuth2UserService oAuth2UserService() { return mock(CustomOAuth2UserService.class); }
        @Bean CustomOidcUserService oidcUserService() { return mock(CustomOidcUserService.class); }
        @Bean ClientController clientController() {
            return new ClientController(clients, mock(RepairRecordService.class),
                    mock(NotificationService.class), mock(UserService.class));
        }

        // oauth2Login() needs a registration repository to build; nothing here ever contacts it.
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

    private static MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(new UsernamePasswordAuthenticationToken("someone@example.com", "n/a",
                        List.of(new SimpleGrantedAuthority(role)))));
        return request.session(session);
    }

    // Saying whether an account holds a number is as sensitive as linking one.
    @Test
    void nobodyButAnAdminCanAskWhichAccountsHoldANumber() throws Exception {
        clearInvocations(clients);
        String path = "/client/account-matches";
        mvc.perform(post(path).param("number", "09171112222"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
        mvc.perform(as("ROLE_CUSTOMER", post(path).param("number", "09171112222")))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/"));
        mvc.perform(post(path).param("number", "09171112222").header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized());
        mvc.perform(as("ROLE_CUSTOMER", post(path).param("number", "09171112222"))
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(clients);

        mvc.perform(as("ROLE_ADMIN", post(path).param("number", "09171112222"))).andExpect(status().isOk());
        verify(clients).accountsForNumber(any(), any());
    }

    @Test
    void nobodyButAnAdminReachesLinkOrUnlink() throws Exception {
        clearInvocations(clients);
        for (String path : List.of("/client/link/5", "/client/unlink/5")) {
            mvc.perform(post(path).param("userId", "7"))
                    .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
            mvc.perform(as("ROLE_CUSTOMER", post(path).param("userId", "7")))
                    .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/"));
            mvc.perform(post(path).param("userId", "7").header("X-Requested-With", "XMLHttpRequest"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(as("ROLE_CUSTOMER", post(path).param("userId", "7"))
                            .header("X-Requested-With", "XMLHttpRequest"))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(clients);

        // The control: the same requests from an admin do get through.
        mvc.perform(as("ROLE_ADMIN", post("/client/link/5").param("userId", "7")))
                .andExpect(redirectedUrl("/client/view/5"));
        mvc.perform(as("ROLE_ADMIN", post("/client/unlink/5"))).andExpect(redirectedUrl("/client/view/5"));
        verify(clients).linkAccount(any(), any(), any(), any());
        verify(clients).unlinkAccount(any(), any());
    }
}
