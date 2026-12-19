package com.rnpc.inventory.templates;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.controller.ProfileController;
import com.rnpc.inventory.dto.ProfileDto;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.UserRepository;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.ProfilePhotoService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

/**
 * The profile email is shown and never written: sign-in finds the account by it. The real
 * ProfileController, UserService and page, over a mocked repository. No Spring context, no database.
 */
class ProfileEmailReadOnlyTest {

    private static final String EMAIL = "nami@example.com";

    private final UserRepository repository = mock(UserRepository.class);
    private final User account = new User();
    private final Authentication signedIn = new UsernamePasswordAuthenticationToken(
            EMAIL, "n/a", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        account.setId(7L);
        account.setUsername(EMAIL);
        account.setEmail(EMAIL);
        account.setFullName("Nami");
        account.setRole(User.Role.CUSTOMER);
        when(repository.findByUsername(EMAIL)).thenReturn(Optional.of(account));
        when(repository.save(any(User.class))).thenAnswer(call -> call.getArgument(0));
        UserService users = new UserService();
        ReflectionTestUtils.setField(users, "userRepository", repository);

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

        mvc = MockMvcBuilders.standaloneSetup(new ProfileController(users, mock(NotificationService.class),
                        mock(ProfilePhotoService.class)))
                .setControllerAdvice(new GlobalNavAttributes(users, mock(ProfilePhotoService.class)))
                .setValidator(validator)
                .setViewResolvers(views).build();
    }

    private MockHttpServletRequestBuilder save() {
        return post("/profile/edit").principal(signedIn)
                .param("fullName", "Nami Updated")
                .param("address", "2 New Road")
                .param("contactNumber", "09171112222");
    }

    private static String emailInput(String html) {
        Matcher m = Pattern.compile("<input[^>]*id=\"email\"[^>]*>").matcher(html);
        assertTrue(m.find(), "no email field in: " + html);
        return m.group();
    }

    @Test
    void thePageShowsTheEmailInAReadOnlyFieldThatSubmitsNothing() throws Exception {
        String html = mvc.perform(get("/profile/edit").principal(signedIn))
                .andReturn().getResponse().getContentAsString();

        String input = emailInput(html);
        assertTrue(input.contains("value=\"" + EMAIL + "\""), input);
        assertTrue(input.contains("readonly"), input);
        assertFalse(input.contains("name="), input);
        assertFalse(html.contains("name=\"email\""), "nothing on the page submits an email");
    }

    @ParameterizedTest
    @ValueSource(strings = {"someone.else@example.com", "not-an-email", ""})
    void aSubmittedEmailIsIgnoredAndTheRestIsStillSaved(String forged) throws Exception {
        String redirect = mvc.perform(save().param("email", forged)).andReturn().getResponse().getRedirectedUrl();

        assertEquals("/profile/edit?saved", redirect);
        verify(repository).save(account);
        assertEquals(EMAIL, account.getEmail());
        assertEquals("Nami Updated", account.getFullName());
        assertEquals("2 New Road", account.getAddress());
        assertEquals("0917 111 2222", account.getContactNumber());
    }

    @Test
    void theFormObjectHasNothingASubmittedEmailCouldBindTo() {
        assertFalse(new BeanWrapperImpl(ProfileDto.class).isWritableProperty("email"));
    }

    // Two values bind to a single String as "mine,theirs", which fails @Email: what a forged second
    // input did to the old page. A validation error would re-render the page instead of redirecting.
    @Test
    void twoSubmittedEmailsCauseNoValidationErrorAndChangeNothing() throws Exception {
        String html = mvc.perform(save().param("email", EMAIL).param("email", "someone.else@example.com"))
                .andExpect(redirectedUrl("/profile/edit?saved"))
                .andReturn().getResponse().getContentAsString();

        assertFalse(html.contains("Invalid email address"), html);
        assertEquals(EMAIL, account.getEmail());
        assertEquals("Nami Updated", account.getFullName());
    }

    @Test
    void savingWithNoEmailAtAllWorks() throws Exception {
        String redirect = mvc.perform(save()).andReturn().getResponse().getRedirectedUrl();

        assertEquals("/profile/edit?saved", redirect);
        assertEquals(EMAIL, account.getEmail());
    }

    @Test
    void aRejectedSaveStillShowsTheAccountsEmailNotTheSubmittedOne() throws Exception {
        String html = mvc.perform(post("/profile/edit").principal(signedIn)
                        .param("fullName", "")
                        .param("address", "2 New Road")
                        .param("contactNumber", "09171112222")
                        .param("email", "someone.else@example.com"))
                .andReturn().getResponse().getContentAsString();

        assertTrue(emailInput(html).contains("value=\"" + EMAIL + "\""), html);
        assertFalse(html.contains("someone.else@example.com"), html);
    }
}
