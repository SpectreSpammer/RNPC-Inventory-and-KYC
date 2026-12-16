package com.rnpc.inventory.templates;

import com.rnpc.inventory.config.GlobalNavAttributes;
import com.rnpc.inventory.controller.CasePartsController;
import com.rnpc.inventory.controller.CoolerPartsController;
import com.rnpc.inventory.controller.CpuPartsController;
import com.rnpc.inventory.controller.GpuPartsController;
import com.rnpc.inventory.controller.MotherboardPartsController;
import com.rnpc.inventory.controller.PartsController;
import com.rnpc.inventory.controller.PsuPartsController;
import com.rnpc.inventory.controller.RamPartsController;
import com.rnpc.inventory.controller.StoragePartsController;
import com.rnpc.inventory.dto.BuildPartView;
import com.rnpc.inventory.entity.CaseParts;
import com.rnpc.inventory.entity.CoolerParts;
import com.rnpc.inventory.entity.CpuParts;
import com.rnpc.inventory.entity.GpuParts;
import com.rnpc.inventory.entity.MotherboardParts;
import com.rnpc.inventory.entity.PsuParts;
import com.rnpc.inventory.entity.RamParts;
import com.rnpc.inventory.entity.StorageParts;
import com.rnpc.inventory.service.CasePartsService;
import com.rnpc.inventory.service.CoolerPartsService;
import com.rnpc.inventory.service.CpuPartsService;
import com.rnpc.inventory.service.GpuPartsService;
import com.rnpc.inventory.service.MotherboardPartsService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.ProfilePhotoService;
import com.rnpc.inventory.service.PsuPartsService;
import com.rnpc.inventory.service.RamPartsService;
import com.rnpc.inventory.service.StoragePartsService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The eight separate PC parts list pages are gone. Their addresses redirect to /computer with the
 * category selected, /computer still lists all eight, and the create, edit and delete routes beside
 * them behave as before. Real controllers and templates over mocked services.
 */
class PcPartsListRemovalTest {

    /** Old address -> the category /computer should open on. */
    private static final Map<String, String> OLD_ADDRESSES = new LinkedHashMap<>();

    static {
        OLD_ADDRESSES.put("cpu", "CPU");
        OLD_ADDRESSES.put("gpu", "GPU");
        OLD_ADDRESSES.put("motherboard", "Motherboard");
        OLD_ADDRESSES.put("ram", "RAM");
        OLD_ADDRESSES.put("storage", "Storage");
        OLD_ADDRESSES.put("psu", "PSU");
        OLD_ADDRESSES.put("case", "Case");
        OLD_ADDRESSES.put("cooler", "CPU%20Cooler");
    }

    private final CpuPartsService cpu = mock(CpuPartsService.class);
    private final GpuPartsService gpu = mock(GpuPartsService.class);
    private final MotherboardPartsService motherboard = mock(MotherboardPartsService.class);
    private final RamPartsService ram = mock(RamPartsService.class);
    private final StoragePartsService storage = mock(StoragePartsService.class);
    private final PsuPartsService psu = mock(PsuPartsService.class);
    private final CasePartsService cases = mock(CasePartsService.class);
    private final CoolerPartsService cooler = mock(CoolerPartsService.class);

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

        NotificationService notifications = mock(NotificationService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new PartsController(cpu, gpu, motherboard, ram, storage, psu, cases, cooler,
                                notifications),
                        new CpuPartsController(cpu, notifications),
                        new GpuPartsController(gpu, notifications),
                        new MotherboardPartsController(motherboard, notifications),
                        new RamPartsController(ram, notifications),
                        new StoragePartsController(storage, notifications),
                        new PsuPartsController(psu, notifications),
                        new CasePartsController(cases, notifications),
                        new CoolerPartsController(cooler, notifications))
                .setControllerAdvice(new GlobalNavAttributes(mock(UserService.class),
                        mock(ProfilePhotoService.class)))
                .setViewResolvers(views).build();
    }

    @Test
    void everyOldListAddressRedirectsToItsCategory() throws Exception {
        for (Map.Entry<String, String> old : OLD_ADDRESSES.entrySet()) {
            for (String address : new String[]{"/" + old.getKey(), "/" + old.getKey() + "/"}) {
                var response = mvc.perform(get(address)).andReturn().getResponse();

                assertEquals(302, response.getStatus(), address);
                assertEquals("/computer?category=" + old.getValue(), response.getRedirectedUrl(), address);
            }
        }
        // a redirect reads no parts
        verifyNoInteractions(cpu, gpu, motherboard, ram, storage, psu, cases, cooler);
    }

    @Test
    void computerStillListsEveryPartTypeAndOffersEveryRedirectedCategory() throws Exception {
        when(cpu.getAllAsBuildParts()).thenReturn(List.of(part("CPU", "Listed cpu")));
        when(gpu.getAllAsBuildParts()).thenReturn(List.of(part("GPU", "Listed gpu")));
        when(motherboard.getAllAsBuildParts()).thenReturn(List.of(part("MOTHERBOARD", "Listed motherboard")));
        when(ram.getAllAsBuildParts()).thenReturn(List.of(part("RAM", "Listed ram")));
        when(storage.getAllAsBuildParts()).thenReturn(List.of(part("STORAGE", "Listed storage")));
        when(psu.getAllAsBuildParts()).thenReturn(List.of(part("PSU", "Listed psu")));
        when(cases.getAllAsBuildParts()).thenReturn(List.of(part("CASE", "Listed case")));
        when(cooler.getAllAsBuildParts()).thenReturn(List.of(part("COOLER", "Listed cooler")));

        MvcResult result = mvc.perform(get("/computer")).andReturn();
        String html = result.getResponse().getContentAsString();
        Collection<?> categories = (Collection<?>) result.getModelAndView().getModel().get("categories");

        assertEquals(200, result.getResponse().getStatus());
        assertEquals(8, categories.size());
        for (Map.Entry<String, String> old : OLD_ADDRESSES.entrySet()) {
            String category = URLDecoder.decode(old.getValue(), StandardCharsets.UTF_8);
            assertTrue(categories.contains(category), "/computer has no category " + category);
            assertTrue(html.contains("Listed " + old.getKey()), "not listed: " + old.getKey());
            assertTrue(html.contains("href=\"/" + old.getKey() + "/create\""), "no Add link: " + old.getKey());
        }
    }

    @Test
    void theAddPagesStillRender() throws Exception {
        for (String slug : OLD_ADDRESSES.keySet()) {
            MvcResult result = mvc.perform(get("/" + slug + "/create")).andReturn();

            assertEquals(200, result.getResponse().getStatus(), slug);
            assertEquals("products/" + slug + "CreateParts", result.getModelAndView().getViewName());
            assertNull(result.getResponse().getRedirectedUrl(), slug);
        }
    }

    @Test
    void theEditPagesStillRender() throws Exception {
        when(cpu.getPartById(7)).thenReturn(new CpuParts());
        when(gpu.getPartById(7)).thenReturn(new GpuParts());
        when(motherboard.getPartById(7)).thenReturn(new MotherboardParts());
        when(ram.getPartById(7)).thenReturn(new RamParts());
        when(storage.getPartById(7)).thenReturn(new StorageParts());
        when(psu.getPartById(7)).thenReturn(new PsuParts());
        when(cases.getPartById(7)).thenReturn(new CaseParts());
        when(cooler.getPartById(7)).thenReturn(new CoolerParts());

        for (String slug : OLD_ADDRESSES.keySet()) {
            MvcResult result = mvc.perform(get("/" + slug + "/edit/7")).andReturn();

            assertEquals(200, result.getResponse().getStatus(), slug);
            assertEquals("products/" + slug + "EditParts", result.getModelAndView().getViewName());
        }
    }

    @Test
    void deletingAPartStillReturnsToItsCategory() throws Exception {
        for (Map.Entry<String, String> old : OLD_ADDRESSES.entrySet()) {
            var response = mvc.perform(delete("/" + old.getKey() + "/delete/7")).andReturn().getResponse();

            assertEquals("/computer?category=" + old.getValue(), response.getRedirectedUrl(), old.getKey());
        }
        verify(cpu).deleteComponent(7);
        verify(gpu).deleteComponent(7);
        verify(motherboard).deleteComponent(7);
        verify(ram).deleteComponent(7);
        verify(storage).deleteComponent(7);
        verify(psu).deleteComponent(7);
        verify(cases).deleteComponent(7);
        verify(cooler).deleteComponent(7);
    }

    private static BuildPartView part(String category, String model) {
        BuildPartView view = new BuildPartView(1, category, "Brand", model, null, null, "", 100, 3);
        view.setFields(new LinkedHashMap<>(Map.of("Brand", "Brand", "Model", model)));
        return view;
    }
}
