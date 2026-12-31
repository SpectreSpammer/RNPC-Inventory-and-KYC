package com.rnpc.inventory.security;

import com.rnpc.inventory.config.SecurityConfig;
import com.rnpc.inventory.controller.BuildController;
import com.rnpc.inventory.service.CasePartsService;
import com.rnpc.inventory.service.CoolerPartsService;
import com.rnpc.inventory.service.CpuPartsService;
import com.rnpc.inventory.service.GpuPartsService;
import com.rnpc.inventory.service.MotherboardPartsService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.PsuPartsService;
import com.rnpc.inventory.service.RamPartsService;
import com.rnpc.inventory.service.StoragePartsService;
import com.rnpc.inventory.service.UserService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Where each sign-in lands. Runs the real SecurityConfig and BuildController through a whole OAuth
 * code flow: the only stand-ins are a token endpoint on localhost and the user service, which makes
 * the account an admin or a customer by the code presented. No database, no Spring Boot app.
 */
class SignInLandingTest {

    /** Stands in for an admin-only page, to see that a session is signed in. */
    @Controller
    static class StubController {
        @GetMapping("/client")
        @ResponseBody String clients() { return "ok"; }
    }

    private static HttpServer tokens;

    @Configuration
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class TestConfig {

        @Bean CustomOAuth2UserService oAuth2UserService() {
            CustomOAuth2UserService service = mock(CustomOAuth2UserService.class);
            when(service.loadUser(any())).thenAnswer(call -> {
                String code = call.<OAuth2UserRequest>getArgument(0).getAccessToken().getTokenValue();
                String role = code.equals("admin") ? "ROLE_ADMIN" : "ROLE_CUSTOMER";
                return new DefaultOAuth2User(List.of(new SimpleGrantedAuthority(role)),
                        Map.of("email", code + "@example.com"), "email");
            });
            return service;
        }

        @Bean CustomOidcUserService oidcUserService() { return mock(CustomOidcUserService.class); }

        @Bean StubController stubController() { return new StubController(); }

        @Bean BuildController buildController() {
            return new BuildController(mock(CpuPartsService.class), mock(GpuPartsService.class),
                    mock(MotherboardPartsService.class), mock(RamPartsService.class),
                    mock(StoragePartsService.class), mock(PsuPartsService.class), mock(CasePartsService.class),
                    mock(CoolerPartsService.class), mock(UserService.class), mock(NotificationService.class));
        }

        @Bean ClientRegistrationRepository clientRegistrationRepository() {
            return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId("google")
                    .clientId("test").clientSecret("test")
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                    .scope("email")
                    .userNameAttributeName("email")
                    .authorizationUri("https://example.invalid/auth")
                    .tokenUri("http://127.0.0.1:" + tokens.getAddress().getPort() + "/token")
                    .build());
        }
    }

    private static AnnotationConfigWebApplicationContext context;
    private static MockMvc mvc;

    @BeforeAll
    static void start() throws IOException {
        tokens = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        tokens.createContext("/token", exchange -> {
            String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String code = form.replaceAll("^(?:.*&)?code=([^&]*).*$", "$1");
            byte[] body = ("{\"access_token\":\"" + code + "\",\"token_type\":\"Bearer\",\"expires_in\":600}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        tokens.start();

        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", FilterChainProxy.class))
                .build();
    }

    @AfterAll
    static void stop() {
        context.close();
        tokens.stop(0);
    }

    @Test
    void anOrdinarySignInLandsOnTheHomePageAsBefore() throws Exception {
        for (String who : List.of("customer", "admin")) {
            signIn(who, new MockHttpSession(), "/");
        }
    }

    @Test
    void anAdminOnlyPageAskedForFirstStillDoesNotChangeTheLanding() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/client").session(session)).andExpect(redirectedUrl("/login"));
        signIn("admin", session, "/");
    }

    @Test
    void aSignInStartedInTheBuilderReturnsThere() throws Exception {
        for (String who : List.of("customer", "admin")) {
            MockHttpSession session = new MockHttpSession();
            mvc.perform(get("/build/sign-in").session(session))
                    .andExpect(redirectedUrl("/oauth2/authorization/google"));
            signIn(who, session, "/build");
            assertNull(session.getAttribute(SignInSuccessHandler.FROM_BUILDER), who);
            mvc.perform(get("/client").session(session))
                    .andExpect(who.equals("admin") ? status().isOk() : redirectedUrl("/"));
        }
    }

    @Test
    void theNoteFromTheBuilderExpires() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SignInSuccessHandler.FROM_BUILDER,
                System.currentTimeMillis() - SignInSuccessHandler.LIFETIME.toMillis() - 1000);
        signIn("customer", session, "/");
        assertNull(session.getAttribute(SignInSuccessHandler.FROM_BUILDER));
    }

    @Test
    void someoneAlreadySignedInGoesStraightBackWithoutSigningInAgain() throws Exception {
        MockHttpSession session = new MockHttpSession();
        signIn("customer", session, "/");
        mvc.perform(get("/build/sign-in").session(session)).andExpect(redirectedUrl("/build"));
        assertNull(session.getAttribute(SignInSuccessHandler.FROM_BUILDER));
    }

    @Test
    void aFailedSignInStillShowsTheLoginError() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/build/sign-in").session(session));
        mvc.perform(get("/oauth2/authorization/google").session(session));
        mvc.perform(get("/login/oauth2/code/google").session(session)
                        .param("code", "customer").param("state", "not-the-one-sent"))
                .andExpect(redirectedUrl("/login?error"));
    }

    /** The query string is what tells the landing page to clear the builder's picks. */
    @Test
    void signingOutLandsOnTheHomePageMarkedAsSignedOut() throws Exception {
        MockHttpSession session = new MockHttpSession();
        signIn("customer", session, "/");
        mvc.perform(get("/logout").session(session)).andExpect(redirectedUrl("/?signedOut"));
        assertTrue(session.isInvalid());
    }

    @Test
    void theBuildersPopupButtonGoesThroughTheBuilderRoute() throws IOException {
        Path templates = Path.of("src/main/resources/templates");
        assertTrue(Files.readString(templates.resolve("build/buildPc.html"))
                .contains("fragments/auth :: authModal(@{/build/sign-in})"));
        assertTrue(Files.readString(templates.resolve("fragments/auth.html"))
                .contains("<a class=\"btn-google\" th:href=\"${signInUrl}\">"));
    }

    private static void signIn(String who, MockHttpSession session, String lands) throws Exception {
        String sentTo = mvc.perform(get("/oauth2/authorization/google").session(session))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        String state = URLDecoder.decode(
                UriComponentsBuilder.fromUriString(sentTo).build().getQueryParams().getFirst("state"),
                StandardCharsets.UTF_8);
        mvc.perform(get("/login/oauth2/code/google").session(session).param("code", who).param("state", state))
                .andExpect(redirectedUrl(lands));
    }
}
