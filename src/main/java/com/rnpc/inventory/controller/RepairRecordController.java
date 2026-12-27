package com.rnpc.inventory.controller;

import com.rnpc.inventory.dto.ClientOption;
import com.rnpc.inventory.dto.AdminRepairView;
import com.rnpc.inventory.dto.RepairRecordDto;
import com.rnpc.inventory.dto.RepairView;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Notification;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.util.ImageUploadValidator;
import com.rnpc.inventory.util.Redirects;
import jakarta.validation.groups.Default;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.SmartValidator;
import org.springframework.web.bind.annotation.*;

import java.beans.PropertyEditorSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@Controller
@RequestMapping("repair")
public class RepairRecordController {

    private final RepairRecordService service;
    private final ClientService clientService;
    private final NotificationService notificationService;
    private final SmartValidator validator;

    @Autowired
    public RepairRecordController(RepairRecordService service, ClientService clientService,
                                   NotificationService notificationService, SmartValidator validator) {
        this.service = service;
        this.clientService = clientService;
        this.notificationService = notificationService;
        this.validator = validator;
    }

    // A cleared cost field posts "" (or only spaces), which cannot be bound to the primitive double:
    // Spring records a generic typeMismatch ("Failed to convert property value ... empty String") and
    // Bean Validation never looks at the field. A blank cost is therefore bound as 0.0 for every
    // status. For COMPLETED and RELEASED the cost rule in RepairRecordDto then rejects that 0 with
    // the required-cost message; for the other statuses 0 is a valid cost. A non-numeric value such
    // as "abc" is still a typeMismatch in every status. Repairs batch 1b makes cost a nullable
    // Double: this editor can then go, since a blank binds to null and the @NotNull on the
    // finished-repair rule rejects it.
    @InitBinder("repairRecordDto")
    public void initBinder(WebDataBinder binder) {
        binder.registerCustomEditor(double.class, "cost", new PropertyEditorSupport() {
            @Override
            public void setAsText(String text) {
                setValue(text == null || text.isBlank() ? 0.0d : Double.valueOf(text.trim()));
            }
        });
    }

    // Default plus, only when the status makes the fix mandatory, the FixRequired group - see
    // RepairRecordDto. Run through the injected SmartValidator rather than @Valid because the group
    // depends on a posted field. Boot marks its defaultValidator bean primary, so this is unambiguous.
    private void validate(RepairRecordDto repairRecordDto, BindingResult result) {
        if (RepairRecordDto.requiresFix(repairRecordDto.getStatus())) {
            validator.validate(repairRecordDto, result, Default.class, RepairRecordDto.FixRequired.class);
        } else {
            validator.validate(repairRecordDto, result, Default.class, RepairRecordDto.NotFinished.class);
        }
    }

    @GetMapping({"", "/"})
    public String showRepairList(@RequestParam(value = "clientId", required = false) Long clientId,
                                  Authentication authentication, Model model) {
        boolean admin = isAdmin(authentication);
        List<RepairRecord> repairs;
        if (admin) {
            repairs = clientId != null
                    ? service.getRepairRecordsByClient(clientId)
                    : service.getAllRepairRecords();
        } else if (isSignedIn(authentication)) {
            clientId = null;
            repairs = service.getRepairRecordsForUser(authentication.getName());
        } else {
            clientId = null;
            repairs = List.of();
        }

        model.addAttribute("repairs", repairs);
        model.addAttribute("clientId", clientId);
        model.addAttribute("isAdmin", admin);
        // /repair keeps the admin's client-name drill-down link; /ticket/view (same template,
        // see TicketController.showTicketView) intentionally does not.
        model.addAttribute("linkClientName", admin);
        if (admin && clientId != null) {
            model.addAttribute("client", clientService.getClientById(clientId));
        }

        // Topbar chrome (username/role/notification bell+dropdown) - this page never set these
        // before the redesign, so the user-menu/bell silently never appeared (layout-app.html's
        // topbar guards currentUsername==null). Same admin/customer split notifyAdmin/notifyCustomer
        // already use elsewhere (NotificationService.java:51-57): admin sees the shared admin
        // inbox, a signed-in customer sees their own.
        if (isSignedIn(authentication)) {
            String username = authentication.getName();
            model.addAttribute("currentUsername", username);
            model.addAttribute("currentRole", admin ? "Admin" : "Customer");
            model.addAttribute("unreadNotifications",
                    admin ? notificationService.getUnreadCountForAdmin() : notificationService.getUnreadCountForUser(username));
            List<Notification> recent =
                    admin ? notificationService.getForAdmin() : notificationService.getForUser(username);
            model.addAttribute("recentNotifications", recent.stream().limit(15).collect(Collectors.toList()));
        }

        // A signed-in customer gets their own template, built from RepairView rows (the same split
        // /order makes between orderIndex.html and adminOrderIndex.html). Admins - and signed-out
        // visitors, who see an empty list - keep repairIndex.html, as does /ticket/view.
        if (isSignedIn(authentication) && !admin) {
            model.addAttribute("repairViews", repairs.stream().map(RepairView::from).collect(Collectors.toList()));
            return "repairs/customerRepairIndex";
        }
        // repairIndex.html is the admin list (repairs batch A1): its rows are AdminRepairViews, which
        // carry the client. A signed-out visitor has an empty list, so nothing private reaches them.
        model.addAttribute("repairViews", repairs.stream().map(AdminRepairView::from).collect(Collectors.toList()));
        model.addAttribute("ticketMode", false);
        return "repairs/repairIndex";
    }

    // Topbar chrome for the layout-app shell on the add / edit forms (repairs batch A2). Every route
    // that renders them is admin-only (the filter chain and the isAdmin checks below), so the admin
    // inbox is always the right one - the same shape TicketController.addShellAttributes uses.
    private void addShellAttributes(Authentication authentication, Model model) {
        model.addAttribute("currentUsername", authentication != null ? authentication.getName() : null);
        model.addAttribute("currentRole", "Admin");
        model.addAttribute("unreadNotifications", notificationService.getUnreadCountForAdmin());
        model.addAttribute("recentNotifications",
                notificationService.getForAdmin().stream().limit(15).collect(Collectors.toList()));
    }

    private boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                        .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }

    private boolean isSignedIn(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }

    // Notifications (and any other list) fetch this fragment via JS and drop it into a modal
    // instead of navigating to a full page - only an admin or the repair's own linked account may
    // fetch it (mirrors the visibility rule in RepairRecordService.getRepairRecordsForUser).
    @GetMapping("/{id}/modal")
    public String showRepairModal(@PathVariable("id") Long id, Authentication authentication, Model model) {
        RepairRecord repair = service.getRepairRecordById(id);
        boolean owns = isSignedIn(authentication) && repair.getClient().getUser() != null
                && repair.getClient().getUser().getUsername().equals(authentication.getName())
                && repair.isVisibleToCustomer();
        if (!isAdmin(authentication) && !owns) {
            return "redirect:/repair";
        }
        model.addAttribute("repair", repair);
        if (isAdmin(authentication)) {
            // Under its own name so it can never be mistaken for the customer's "view".
            model.addAttribute("adminView", AdminRepairView.from(repair));
            return "repairs/repairDetail :: repairCard";
        }
        // A customer gets the plain-words fragment, which reads only the RepairView - remarks, the
        // client's name and phone are not on it, so they cannot reach the page.
        model.addAttribute("view", RepairView.from(repair));
        return "repairs/repairDetail :: customerRepairCard";
    }

    @GetMapping("/create")
    public String showCreatePage(@RequestParam(value = "clientId", required = false) Long clientId,
                                  Authentication authentication, Model model) {
        if (!isAdmin(authentication)) {
            return "redirect:/repair";
        }
        RepairRecordDto repairRecordDto = new RepairRecordDto();
        List<Client> clients = clientService.getActiveClients();
        // Only a client the picker offers: the choice travels in a hidden field, so one the picker
        // cannot show would be posted without anyone seeing it.
        if (clientId != null && clients.stream().anyMatch(c -> clientId.equals(c.getClientId()))) {
            repairRecordDto.setClientId(clientId);
        }
        model.addAttribute("repairRecordDto", repairRecordDto);
        addClientPicker(model, clients, repairRecordDto);
        addShellAttributes(authentication, model);
        return "repairs/repairCreate";
    }

    @PostMapping("/create")
    public String createRepairRecord(@ModelAttribute RepairRecordDto repairRecordDto,
                                      BindingResult result, Authentication authentication, Model model) {
        if (!isAdmin(authentication)) {
            return "redirect:/repair";
        }
        validate(repairRecordDto, result);
        if (!result.hasErrors()) {
            try {
                service.saveRepairRecord(repairRecordDto);
                return "redirect:/repair?clientId=" + repairRecordDto.getClientId();
            } catch (ImageUploadValidator.InvalidPhotoException ex) {
                // The service screens the photo before anything is written; the form comes back
                // with every other entry and the reason under the photo field.
                result.rejectValue("imageFile", "invalid", ex.getMessage());
            }
        }
        addClientPicker(model, clientService.getActiveClients(), repairRecordDto);
        addShellAttributes(authentication, model);
        return "repairs/repairCreate";
    }

    @GetMapping("/edit/{id}")
    public String showEditForm(@PathVariable("id") Long id, Authentication authentication, Model model) {
        if (!isAdmin(authentication)) {
            return "redirect:/repair";
        }
        RepairRecord repairRecord = service.getRepairRecordById(id);

        RepairRecordDto repairRecordDto = new RepairRecordDto();
        repairRecordDto.setClientId(repairRecord.getClient().getClientId());
        repairRecordDto.setDeviceType(repairRecord.getDeviceType());
        repairRecordDto.setBrand(repairRecord.getBrand());
        repairRecordDto.setModelName(repairRecord.getModelName());
        repairRecordDto.setSerialNumber(repairRecord.getSerialNumber());
        repairRecordDto.setIssueDescription(repairRecord.getIssueDescription());
        repairRecordDto.setTechnician(repairRecord.getTechnician());
        repairRecordDto.setCost(repairRecord.getCost());
        repairRecordDto.setRepairDate(repairRecord.getRepairDate());
        repairRecordDto.setWarrantyEndDate(repairRecord.getWarrantyEndDate());
        repairRecordDto.setStatus(repairRecord.getStatus().name());
        repairRecordDto.setRemarks(repairRecord.getRemarks());
        repairRecordDto.setFix(repairRecord.getFix());
        repairRecordDto.setRecommendation(repairRecord.getRecommendation());

        model.addAttribute("repairRecordDto", repairRecordDto);
        model.addAttribute("repairId", id);
        model.addAttribute("jobOrderNumber", repairRecord.getJobOrderNumber());
        model.addAttribute("currentImage", repairRecord.getImageFileName());
        addClientPicker(model, pickerClients(repairRecord), repairRecordDto);
        // The saved record, for the header pill and the Record card - never the posted values.
        model.addAttribute("repair", repairRecord);
        addShellAttributes(authentication, model);
        return "repairs/repairEdit";
    }

    // What the client picker needs: the choices, and the chosen one's label for the box on load.
    private void addClientPicker(Model model, List<Client> clients, RepairRecordDto dto) {
        List<ClientOption> options = ClientOption.listFrom(clients);
        model.addAttribute("clientOptions", options);
        model.addAttribute("chosenClientLabel", options.stream()
                .filter(o -> o.getId().equals(dto.getClientId()))
                .map(ClientOption::getLabel).findFirst().orElse(null));
    }

    // The edit form's client picker: the active clients, plus this repair's own client when that one
    // has been archived (customers batch D1) - a kept sale still belongs to it, and without the
    // option the form could not be saved without moving the repair to someone else.
    private List<Client> pickerClients(RepairRecord repair) {
        List<Client> clients = clientService.getActiveClients();
        Client own = repair.getClient();
        if (own != null && own.isArchived()
                && clients.stream().noneMatch(c -> own.getClientId().equals(c.getClientId()))) {
            List<Client> withOwn = new ArrayList<>(clients);
            withOwn.add(own);
            return withOwn;
        }
        return clients;
    }

    @PutMapping("/update/{id}")
    public String updateRepairRecord(@PathVariable("id") Long id,
                                      @ModelAttribute RepairRecordDto repairRecordDto,
                                      BindingResult result,
                                      Authentication authentication,
                                      Model model) {
        if (!isAdmin(authentication)) {
            return "redirect:/repair";
        }
        validate(repairRecordDto, result);
        if (!result.hasErrors()) {
            try {
                service.updateRepairRecord(id, repairRecordDto);
                return "redirect:/repair?clientId=" + repairRecordDto.getClientId();
            } catch (ImageUploadValidator.InvalidPhotoException ex) {
                result.rejectValue("imageFile", "invalid", ex.getMessage());
            }
        }
        RepairRecord existing = service.getRepairRecordById(id);
        model.addAttribute("repairId", id);
        model.addAttribute("jobOrderNumber", existing.getJobOrderNumber());
        model.addAttribute("currentImage", existing.getImageFileName());
        addClientPicker(model, pickerClients(existing), repairRecordDto);
        model.addAttribute("repair", existing);
        addShellAttributes(authentication, model);
        return "repairs/repairEdit";
    }

    // Called by fetch (see fragments/parts-form :: remove-photo-script), not a form, so both
    // branches need a 303 - a bare "redirect:" (302) would have fetch's DELETE re-sent as DELETE
    // on follow, 405ing against a GET-only route (/repair/edit/{id}, or /repair itself). See
    // Redirects.
    @DeleteMapping("/removePhoto/{id}")
    public ResponseEntity<Void> removePhoto(@PathVariable("id") Long id, Authentication authentication) {
        if (!isAdmin(authentication)) {
            return Redirects.seeOther("/repair");
        }
        service.removePhoto(id);
        return Redirects.seeOther("/repair/edit/" + id);
    }

    @DeleteMapping("/delete/{id}")
    public String deleteRepairRecord(@PathVariable("id") Long id, Authentication authentication) {
        if (!isAdmin(authentication)) {
            return "redirect:/repair";
        }
        Long clientId = service.getRepairRecordById(id).getClient().getClientId();
        service.deleteRepairRecord(id);
        return "redirect:/repair?clientId=" + clientId;
    }
}
