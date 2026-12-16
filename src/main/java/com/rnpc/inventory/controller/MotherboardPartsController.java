package com.rnpc.inventory.controller;

import com.rnpc.inventory.dto.MotherboardPartsDto;
import com.rnpc.inventory.entity.MotherboardParts;
import com.rnpc.inventory.service.MotherboardPartsService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.util.Redirects;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.stream.Collectors;

@Controller
@RequestMapping("motherboard")
public class MotherboardPartsController {

    private final MotherboardPartsService service;
    private final NotificationService notificationService;

    @Autowired
    public MotherboardPartsController(MotherboardPartsService service,
                                       NotificationService notificationService) {
        this.service = service;
        this.notificationService = notificationService;
    }

    // Topbar chrome for the shared layout-app shell, the same helper CpuPartsController uses.
    // These routes are admin-only via the filter chain (SecurityConfig.ADMIN_ONLY_PARTS_PATHS), so
    // the admin inbox is always the right one and no isAdmin check belongs here. Called from all
    // four paths that render a form, including the two validation-error paths, which re-render the
    // form and would otherwise lose the shell the moment a submit failed.
    private void addShellAttributes(Authentication authentication, Model model) {
        model.addAttribute("currentUsername", authentication != null ? authentication.getName() : null);
        model.addAttribute("currentRole", "Admin");
        model.addAttribute("unreadNotifications", notificationService.getUnreadCountForAdmin());
        model.addAttribute("recentNotifications",
                notificationService.getForAdmin().stream().limit(15).collect(Collectors.toList()));
    }

    // There is no list page here: /computer lists every category. Kept so an old bookmark still lands.
    @GetMapping({"", "/"})
    public String redirectToAllParts() {
        return "redirect:/computer?category=Motherboard";
    }

    @GetMapping("/create")
    public String showCreatePage(Authentication authentication, Model model) {
        model.addAttribute("motherboardPartsDto", new MotherboardPartsDto());
        addDropdownOptions(model);
        addShellAttributes(authentication, model);
        return "products/motherboardCreateParts";
    }

    @PostMapping("/create")
    public String createPart(@Valid @ModelAttribute MotherboardPartsDto motherboardPartsDto, BindingResult result,
                              Authentication authentication, Model model) {
        if (result.hasErrors()) {
            addDropdownOptions(model);
            addShellAttributes(authentication, model);
            return "products/motherboardCreateParts";
        }

        service.saveComponent(motherboardPartsDto);
        return "redirect:/computer?category=Motherboard";
    }

    @GetMapping("/edit/{id}")
    public String showEditForm(@PathVariable("id") int id, Authentication authentication, Model model) {
        MotherboardParts part = service.getPartById(id);

        MotherboardPartsDto dto = new MotherboardPartsDto();
        dto.setBrand(part.getBrand());
        dto.setModelName(part.getModelName());
        dto.setChipset(part.getChipset());
        dto.setSocket(part.getSocket());
        dto.setCpuPlatform(part.getCpuPlatform());
        dto.setFormFactor(part.getFormFactor());
        dto.setMemoryType(part.getMemoryType());
        dto.setRamSlots(part.getRamSlots());
        dto.setMaxRam(part.getMaxRam());
        dto.setM2Slots(part.getM2Slots());
        dto.setPcieVersion(part.getPcieVersion());
        dto.setNotableFeatures(part.getNotableFeatures());
        dto.setPrice(part.getPrice());
        dto.setStocks(part.getStocks());

        model.addAttribute("motherboardPartsDto", dto);
        model.addAttribute("partId", id);
        model.addAttribute("currentImage", part.getImageFileName());
        addDropdownOptions(model);
        addShellAttributes(authentication, model);
        return "products/motherboardEditParts";
    }

    @PutMapping("/update/{id}")
    public String updatePart(@PathVariable("id") int id,
                              @Valid @ModelAttribute MotherboardPartsDto motherboardPartsDto,
                              BindingResult result,
                              Authentication authentication,
                              Model model) {
        if (result.hasErrors()) {
            model.addAttribute("partId", id);
            model.addAttribute("currentImage", service.getPartById(id).getImageFileName());
            addDropdownOptions(model);
            addShellAttributes(authentication, model);
            return "products/motherboardEditParts";
        }

        service.updateComponent(id, motherboardPartsDto);
        return "redirect:/computer?category=Motherboard";
    }

    private void addDropdownOptions(Model model) {
        model.addAttribute("brandOptions", service.getDistinctBrands());
        model.addAttribute("socketOptions", service.getDistinctSockets());
        model.addAttribute("formFactorOptions", service.getDistinctFormFactors());
        model.addAttribute("memoryTypeOptions", service.getDistinctMemoryTypes());
    }

    // Called by fetch (see fragments/parts-form :: remove-photo-script), not a form, so this needs
    // a 303 - a bare "redirect:" (302) would have fetch's DELETE re-sent as DELETE on follow,
    // 405ing against the GET-only edit route. See Redirects.
    @DeleteMapping("/removePhoto/{id}")
    public ResponseEntity<Void> removePhoto(@PathVariable("id") int id) {
        service.removePhoto(id);
        return Redirects.seeOther("/motherboard/edit/" + id);
    }

    @DeleteMapping("/delete/{id}")
    public String deletePart(@PathVariable("id") int id) {
        service.deleteComponent(id);
        return "redirect:/computer?category=Motherboard";
    }
}
