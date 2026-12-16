package com.rnpc.inventory.controller;

import com.rnpc.inventory.dto.PsuPartsDto;
import com.rnpc.inventory.entity.PsuParts;
import com.rnpc.inventory.service.PsuPartsService;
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
@RequestMapping("psu")
public class PsuPartsController {

    private final PsuPartsService service;
    private final NotificationService notificationService;

    @Autowired
    public PsuPartsController(PsuPartsService service,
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
        return "redirect:/computer?category=PSU";
    }

    @GetMapping("/create")
    public String showCreatePage(Authentication authentication, Model model) {
        model.addAttribute("psuPartsDto", new PsuPartsDto());
        addDropdownOptions(model);
        addShellAttributes(authentication, model);
        return "products/psuCreateParts";
    }

    @PostMapping("/create")
    public String createPart(@Valid @ModelAttribute PsuPartsDto psuPartsDto, BindingResult result,
                              Authentication authentication, Model model) {
        if (result.hasErrors()) {
            addDropdownOptions(model);
            addShellAttributes(authentication, model);
            return "products/psuCreateParts";
        }

        service.saveComponent(psuPartsDto);
        return "redirect:/computer?category=PSU";
    }

    @GetMapping("/edit/{id}")
    public String showEditForm(@PathVariable("id") int id, Authentication authentication, Model model) {
        PsuParts part = service.getPartById(id);

        PsuPartsDto dto = new PsuPartsDto();
        dto.setBrand(part.getBrand());
        dto.setModelName(part.getModelName());
        dto.setWattageW(part.getWattageW());
        dto.setPlusRating(part.getPlusRating());
        dto.setModularity(part.getModularity());
        dto.setFormFactor(part.getFormFactor());
        dto.setWarrantyYears(part.getWarrantyYears());
        dto.setNotes(part.getNotes());
        dto.setPrice(part.getPrice());
        dto.setStocks(part.getStocks());

        model.addAttribute("psuPartsDto", dto);
        model.addAttribute("partId", id);
        model.addAttribute("currentImage", part.getImageFileName());
        addDropdownOptions(model);
        addShellAttributes(authentication, model);
        return "products/psuEditParts";
    }

    @PutMapping("/update/{id}")
    public String updatePart(@PathVariable("id") int id,
                              @Valid @ModelAttribute PsuPartsDto psuPartsDto,
                              BindingResult result,
                              Authentication authentication,
                              Model model) {
        if (result.hasErrors()) {
            model.addAttribute("partId", id);
            model.addAttribute("currentImage", service.getPartById(id).getImageFileName());
            addDropdownOptions(model);
            addShellAttributes(authentication, model);
            return "products/psuEditParts";
        }

        service.updateComponent(id, psuPartsDto);
        return "redirect:/computer?category=PSU";
    }

    private void addDropdownOptions(Model model) {
        model.addAttribute("brandOptions", service.getDistinctBrands());
        model.addAttribute("plusRatingOptions", service.getDistinctPlusRatings());
        model.addAttribute("modularityOptions", service.getDistinctModularityOptions());
        model.addAttribute("formFactorOptions", service.getDistinctFormFactors());
    }

    // Called by fetch (see fragments/parts-form :: remove-photo-script), not a form, so this needs
    // a 303 - a bare "redirect:" (302) would have fetch's DELETE re-sent as DELETE on follow,
    // 405ing against the GET-only edit route. See Redirects.
    @DeleteMapping("/removePhoto/{id}")
    public ResponseEntity<Void> removePhoto(@PathVariable("id") int id) {
        service.removePhoto(id);
        return Redirects.seeOther("/psu/edit/" + id);
    }

    @DeleteMapping("/delete/{id}")
    public String deletePart(@PathVariable("id") int id) {
        service.deleteComponent(id);
        return "redirect:/computer?category=PSU";
    }
}
