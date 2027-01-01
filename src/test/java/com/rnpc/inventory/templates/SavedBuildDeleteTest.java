package com.rnpc.inventory.templates;

import com.rnpc.inventory.controller.SavedBuildController;
import com.rnpc.inventory.entity.SavedBuild;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.SavedBuildRepository;
import com.rnpc.inventory.service.CasePartsService;
import com.rnpc.inventory.service.CoolerPartsService;
import com.rnpc.inventory.service.CpuPartsService;
import com.rnpc.inventory.service.GpuPartsService;
import com.rnpc.inventory.service.MotherboardPartsService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.PsuPartsService;
import com.rnpc.inventory.service.RamPartsService;
import com.rnpc.inventory.service.SavedBuildService;
import com.rnpc.inventory.service.StoragePartsService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Deleting a saved build from My Builds: the real SavedBuildController and SavedBuildService behind a
 * real ThymeleafViewResolver, with a mocked repository. No Spring context, no database. The clicks are
 * not run here - check them in a browser.
 */
class SavedBuildDeleteTest {

    private final SavedBuildRepository repo = mock(SavedBuildRepository.class);
    private final MockMvc mvc;

    private final Authentication owner = signedIn("owner@example.com");
    private final SavedBuild build = build(7L, "Test A", "owner@example.com");

    SavedBuildDeleteTest() {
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

        SavedBuildService service = new SavedBuildService(repo, mock(CpuPartsService.class),
                mock(GpuPartsService.class), mock(MotherboardPartsService.class), mock(RamPartsService.class),
                mock(StoragePartsService.class), mock(PsuPartsService.class), mock(CasePartsService.class),
                mock(CoolerPartsService.class));
        mvc = MockMvcBuilders.standaloneSetup(
                        new SavedBuildController(service, mock(UserService.class), mock(NotificationService.class)))
                .setViewResolvers(views).build();

        when(repo.findById(7L)).thenReturn(Optional.of(build));
    }

    private static Authentication signedIn(String username) {
        return new UsernamePasswordAuthenticationToken(username, "n/a",
                AuthorityUtils.createAuthorityList("ROLE_CUSTOMER"));
    }

    private static SavedBuild build(Long id, String name, String username) {
        User user = new User();
        user.setUsername(username);
        SavedBuild build = new SavedBuild();
        build.setSavedBuildId(id);
        build.setUser(user);
        build.setName(name);
        build.setItems(new ArrayList<>());
        return build;
    }

    private int deleteAs(Authentication who, long id) throws Exception {
        return mvc.perform(delete("/build/my-builds/" + id).principal(who)).andReturn().getResponse().getStatus();
    }

    @Test
    void theOwnerDeletesTheirBuild() throws Exception {
        assertEquals(200, deleteAs(owner, 7));
        verify(repo).delete(build);
    }

    @Test
    void anotherAccountCannotDeleteIt() throws Exception {
        assertEquals(403, deleteAs(signedIn("someone-else@example.com"), 7));
        verify(repo, never()).delete(any());
    }

    @Test
    void aSignedOutVisitorCannotDeleteIt() throws Exception {
        Authentication anonymous = new AnonymousAuthenticationToken("key", "anonymousUser",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

        assertEquals(403, deleteAs(anonymous, 7));
        verify(repo, never()).delete(any());
    }

    @Test
    void aBuildThatIsAlreadyGoneIsRefused() throws Exception {
        assertEquals(403, deleteAs(owner, 99));
        verify(repo, never()).delete(any());
    }

    @Test
    void everyCardHasADeleteButtonNamingItsBuildAndThePageAsksInItsOwnPopup() throws Exception {
        when(repo.findByUser_UsernameOrderBySavedBuildIdDesc("owner@example.com"))
                .thenReturn(List.of(build, build(8L, "Office PC", "owner@example.com")));

        String html = mvc.perform(get("/build/my-builds").principal(owner))
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("data-build-id=\"7\" aria-label=\"Delete Test A\""), html);
        assertTrue(html.contains("data-build-id=\"8\" aria-label=\"Delete Office PC\""), html);
        assertTrue(html.contains("id=\"deleteBuildModal\""), html);
        assertTrue(html.contains("data-bs-dismiss=\"modal\">Keep it</button>"), html);
        // The popup names the build from its card, and only its own button sends the request.
        assertTrue(html.contains("cardText(card, '.build-card-name')"), html);
        assertTrue(html.indexOf("method: 'DELETE'") > html.indexOf("deleteButton.addEventListener('click'"), html);
        assertTrue(!html.contains("confirm("), html);
    }

    /** Without these the buttons and the "Unavailable" badge show as the browser's plain ones. */
    @Test
    void thePageLoadsTheStylesForItsButtonsAndBadge() throws Exception {
        when(repo.findByUser_UsernameOrderBySavedBuildIdDesc("owner@example.com")).thenReturn(List.of(build));

        String html = mvc.perform(get("/build/my-builds").principal(owner))
                .andReturn().getResponse().getContentAsString();

        for (String rule : List.of(".btn-accent-sm{", ".table-action{", ".badge-pill{")) {
            assertTrue(html.contains(rule), rule);
        }
    }
}
