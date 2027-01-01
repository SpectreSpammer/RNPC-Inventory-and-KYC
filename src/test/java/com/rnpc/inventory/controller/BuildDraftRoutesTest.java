package com.rnpc.inventory.controller;

import com.rnpc.inventory.config.SecurityConfig;
import com.rnpc.inventory.entity.BuildDraft;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.BuildDraftRepository;
import com.rnpc.inventory.security.CustomOAuth2UserService;
import com.rnpc.inventory.security.CustomOidcUserService;
import com.rnpc.inventory.service.BuildDraftService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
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
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The build-draft routes behind the real SecurityConfig, with the real controller and service over a
 * repository held in memory. No Spring Boot app and no database.
 */
class BuildDraftRoutesTest {

    private static final String WHO = "owner@example.com";

    /** The one stored row, and how often it has been written. */
    static class Table {
        BuildDraft row;
        int writes;

        BuildDraftRepository repository() {
            BuildDraftRepository repo = mock(BuildDraftRepository.class);
            when(repo.findById(5L)).thenAnswer(call -> Optional.ofNullable(row));
            when(repo.saveAndFlush(any())).thenAnswer(call -> {
                row = call.getArgument(0);
                row.setVersion(row.getVersion() == null ? 0L : row.getVersion() + 1);
                writes++;
                return row;
            });
            return repo;
        }
    }

    @Configuration
    @EnableWebMvc
    @Import(SecurityConfig.class)
    static class TestConfig {
        @Bean Table table() { return new Table(); }
        @Bean BuildDraftRepository repository(Table table) { return table.repository(); }

        /** The mock is passed straight in: as a bean of its own Spring would try to wire it. */
        @Bean BuildDraftController controller(BuildDraftRepository repository) {
            User user = new User();
            user.setId(5L);
            user.setUsername(WHO);
            UserService users = mock(UserService.class);
            when(users.findByUsername(WHO)).thenReturn(Optional.of(user));
            return new BuildDraftController(new BuildDraftService(repository), users);
        }

        @Bean CustomOAuth2UserService oAuth2UserService() { return mock(CustomOAuth2UserService.class); }
        @Bean CustomOidcUserService oidcUserService() { return mock(CustomOidcUserService.class); }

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

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private Table table;

    @BeforeEach
    void start() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", FilterChainProxy.class))
                .build();
        table = context.getBean(Table.class);
    }

    @AfterEach
    void stop() {
        context.close();
    }

    private static MockHttpSession signedIn() {
        Authentication auth = new UsernamePasswordAuthenticationToken(WHO, "n/a",
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(auth));
        return session;
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private int send(MockHttpServletRequestBuilder request, MockHttpSession session) throws Exception {
        return mvc.perform(request.session(session)).andReturn().getResponse().getStatus();
    }

    private static MockHttpServletRequestBuilder save(String body) {
        return json(put("/build/draft"), body);
    }

    private static MockHttpServletRequestBuilder clear(String body) {
        return json(post("/build/draft/clear"), body);
    }

    /** Puts a build with a CPU and a GPU in the table, at version 0. */
    private MockHttpSession withAStoredBuild() throws Exception {
        MockHttpSession session = signedIn();
        assertEquals(200, send(save("{\"version\":null,\"picks\":{\"CPU\":1,\"GPU\":2}}"), session));
        return session;
    }

    private void stillStored() {
        assertEquals(Map.of("CPU", 1, "GPU", 2), table.row.getPicks());
        assertEquals(1, table.writes);
    }

    @Test
    void aSignedInAccountSavesAndReadsBackItsBuild() throws Exception {
        MockHttpSession session = signedIn();
        mvc.perform(get("/build/draft").session(session))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"version\":null,\"picks\":{}}", true));

        mvc.perform(save("{\"version\":null,\"picks\":{\"CPU\":1}}").session(session))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"version\":0,\"picks\":{\"CPU\":1}}", true));
        mvc.perform(get("/build/draft").session(session))
                .andExpect(content().json("{\"version\":0,\"picks\":{\"CPU\":1}}", true));
    }

    @Test
    void aSaveFromAnOlderVersionAnswers409WithTheStoredBuild() throws Exception {
        MockHttpSession session = withAStoredBuild();

        mvc.perform(save("{\"version\":null,\"picks\":{\"CPU\":9}}").session(session))
                .andExpect(status().isConflict())
                .andExpect(content().json("{\"version\":0,\"picks\":{\"CPU\":1,\"GPU\":2}}", true));
        stillStored();
    }

    @Test
    void aLoggedOutSessionCannotSave() throws Exception {
        MockHttpSession session = withAStoredBuild();

        assertEquals(302, send(post("/logout"), session));

        assertEquals(401, send(save("{\"version\":0,\"picks\":{\"CPU\":9}}"), session));
        assertEquals(401, send(clear("{\"version\":0}"), session));
        assertEquals(401, send(get("/build/draft"), session));
        // Logging out wrote nothing either.
        stillStored();
    }

    @Test
    void aVisitorWhoNeverSignedInIsRefused() throws Exception {
        assertEquals(401, send(save("{\"version\":null,\"picks\":{\"CPU\":9}}"), new MockHttpSession()));
        assertEquals(401, send(clear("{\"version\":null}"), new MockHttpSession()));
        assertEquals(401, send(get("/build/draft"), new MockHttpSession()));
        assertEquals(0, table.writes);
    }

    @Test
    void theSaveRouteRefusesAnEmptyDraft() throws Exception {
        MockHttpSession session = withAStoredBuild();

        for (String body : List.of("{\"version\":0,\"picks\":{}}", "{\"version\":0,\"picks\":null}",
                "{\"version\":0}", "{\"version\":0,\"picks\":{\"CPU\":null}}")) {
            assertEquals(400, send(save(body), session), body);
        }
        stillStored();
    }

    @Test
    void onlyClearAllsRouteCanEmptyADraft() throws Exception {
        MockHttpSession session = withAStoredBuild();

        assertEquals(405, send(json(delete("/build/draft"), "{\"version\":0}"), session));
        assertEquals(405, send(json(post("/build/draft"), "{\"version\":0,\"picks\":{}}"), session));
        assertEquals(400, send(save("{\"version\":0,\"picks\":{}}"), session));
        stillStored();

        mvc.perform(clear("{\"version\":0}").session(session))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"version\":1,\"picks\":{}}", true));
        assertEquals(Map.of(), table.row.getPicks());
    }

    @Test
    void clearingFromAnOlderVersionIsRefused() throws Exception {
        MockHttpSession session = withAStoredBuild();

        assertEquals(409, send(clear("{\"version\":null}"), session));
        stillStored();
    }

    /** Another site can post a form with the visitor's session, but not JSON. */
    @Test
    void aFormPostIsRefused() throws Exception {
        MockHttpSession session = withAStoredBuild();

        assertEquals(415, send(post("/build/draft/clear")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("version=0"), session));
        assertEquals(415, send(put("/build/draft")
                .contentType(MediaType.TEXT_PLAIN).content("{\"version\":0,\"picks\":{\"CPU\":9}}"), session));
        stillStored();
        verify(context.getBean(BuildDraftRepository.class), never()).delete(any());
    }
}
