package com.rnpc.inventory.controller;

import com.rnpc.inventory.dto.ClientDto;
import com.rnpc.inventory.dto.AdminRepairView;
import com.rnpc.inventory.dto.ClientDeleteSummary;
import com.rnpc.inventory.dto.ClientView;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import com.rnpc.inventory.util.DisplayNames;
import com.rnpc.inventory.util.Redirects;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.text.SimpleDateFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Controller
@RequestMapping("client")
public class ClientController {

    private static final Logger log = LoggerFactory.getLogger(ClientController.class);

    private final ClientService service;
    private final RepairRecordService repairRecordService;
    private final NotificationService notificationService;
    private final UserService userService;

    @Autowired
    public ClientController(ClientService service, RepairRecordService repairRecordService,
                            NotificationService notificationService, UserService userService) {
        this.service = service;
        this.repairRecordService = repairRecordService;
        this.notificationService = notificationService;
        this.userService = userService;
    }

    // Topbar chrome for the shared layout-app shell, same shape as LaptopPartsController's. These
    // routes are admin-only via the filter chain (SecurityConfig.ADMIN_ONLY_CUSTOMER_PATHS), so the
    // admin inbox is always the right one and no isAdmin check belongs here.
    private void addShellAttributes(Authentication authentication, Model model) {
        model.addAttribute("currentUsername", authentication != null ? authentication.getName() : null);
        model.addAttribute("currentRole", "Admin");
        model.addAttribute("unreadNotifications", notificationService.getUnreadCountForAdmin());
        model.addAttribute("recentNotifications",
                notificationService.getForAdmin().stream().limit(15).collect(Collectors.toList()));
    }

    @GetMapping({"", "/"})
    public String showClientList(@RequestParam(value = "view", required = false) String view,
                                 Authentication authentication, Model model) {
        // Two tabs, kept in the URL: Active (the default, and what any unknown value falls back to)
        // and Archived. Both lists are read because each tab label carries its own total.
        boolean archivedView = "archived".equals(view);
        List<Client> active = service.getActiveClients();
        List<Client> archived = service.getArchivedClients();
        // Display-ready rows, serialized into the page as ALL_CLIENTS - same approach as /laptop.
        // Clients are read first, then every repair record in ONE query and grouped by client,
        // rather than a count and a list per client.
        List<Client> clients = archivedView ? archived : active;
        Map<Long, List<RepairRecord>> repairsByClient = repairRecordService.getRepairRecordsGroupedByClient();
        model.addAttribute("clients", clients.stream()
                .map(c -> ClientView.from(c, repairsByClient.get(c.getClientId())))
                .collect(Collectors.toList()));
        model.addAttribute("archivedView", archivedView);
        model.addAttribute("activeCount", active.size());
        model.addAttribute("archivedCount", archived.size());
        // When each archived client was removed, serialized into the page as ARCHIVED.
        model.addAttribute("archivedInfo", archivedView ? archivedInfo(archived) : Map.of());
        // What removing each client would do, serialized into the page as DELETE_INFO for the modal.
        // Archived rows have no Delete, so there is nothing to work out on that tab.
        model.addAttribute("deleteInfo",
                archivedView ? Map.of() : service.deleteSummaries(clients, repairsByClient));
        addShellAttributes(authentication, model);
        return "clients/clientIndex";
    }

    // Display date and sort key for each archived client, by client id.
    private static Map<Long, Map<String, Object>> archivedInfo(List<Client> archived) {
        SimpleDateFormat day = new SimpleDateFormat("MMM d, yyyy", Locale.ENGLISH);
        Map<Long, Map<String, Object>> out = new HashMap<>();
        for (Client c : archived) {
            out.put(c.getClientId(),
                    Map.of("date", day.format(c.getArchivedAt()), "epoch", c.getArchivedAt().getTime()));
        }
        return out;
    }

    /**
     * Read-only details for one client (customers batch C1). An unknown id is a 404 here only -
     * the edit route still throws on one. The job orders are the repairs Repair History shows
     * (RepairRecordService.getRepairRecordsByClient), as AdminRepairView rows for the status label
     * and cost text; the template never prints their remarks.
     */
    @GetMapping("/view/{id}")
    public String showClientDetails(@PathVariable("id") Long id, Authentication authentication, Model model) {
        Client client;
        try {
            client = service.getClientById(id);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Client not found");
        }
        List<RepairRecord> repairs = repairRecordService.getRepairRecordsByClient(id);

        model.addAttribute("view", ClientView.from(client, repairs));
        // An archived client stays reachable here, read-only: the page shows a banner, "Removed"
        // contact fields and the kept job orders, and none of the Edit, Add repair or Delete buttons.
        boolean archived = client.isArchived();
        model.addAttribute("archived", archived);
        model.addAttribute("archivedOn", archived
                ? new SimpleDateFormat("MMM d, yyyy", Locale.ENGLISH).format(client.getArchivedAt()) : "");
        if (!archived) {
            model.addAttribute("deleteSummary", service.deleteSummaryFor(client));
        }
        model.addAttribute("walkIn", client.getUser() == null);
        model.addAttribute("account", accountLabel(client.getUser()));
        addLinkAttributes(client, model);
        // Only used to decide whether there is a photo; the page loads it from /files/client/{id}/photo.
        String photo = client.getImageFileName();
        model.addAttribute("photoFile", photo == null || photo.isBlank() ? null : photo);
        model.addAttribute("repairs", repairs.stream().map(AdminRepairView::from).collect(Collectors.toList()));
        addShellAttributes(authentication, model);
        return "clients/clientView";
    }

    // What the Account section offers: Unlink for a linked record (with who and when), Link for each
    // account whose number matches an unlinked one, and nothing for an archived one.
    private void addLinkAttributes(Client client, Model model) {
        User owner = client.getUser();
        model.addAttribute("ownerName", owner == null ? "" : holderName(owner));
        model.addAttribute("linkedNote", client.getLinkedAt() == null ? "Date not recorded"
                : new SimpleDateFormat("MMM d, yyyy", Locale.ENGLISH).format(client.getLinkedAt())
                        + (client.getLinkedBy() == null ? "" : " - " + client.getLinkedBy()));
        List<Map<String, Object>> linkable = owner != null || client.isArchived() ? List.of()
                : service.accountsMatching(client, userService.findAll()).stream()
                        .map(ClientController::accountRow)
                        .collect(Collectors.toList());
        model.addAttribute("linkable", linkable);
    }

    private static Map<String, Object> accountRow(User user) {
        return Map.of("id", user.getId(), "name", holderName(user), "email", accountLabel(user));
    }

    /**
     * The customer accounts holding a typed number, for the offer on the walk-in ticket and admin
     * booking forms (static/js/account-match.js). It says whether an account exists, so it is
     * admin-only through /client/**. A POST, to keep the number out of URLs and access logs.
     */
    @PostMapping("/account-matches")
    @ResponseBody
    public List<Map<String, Object>> accountMatches(@RequestParam("number") String number) {
        return service.accountsForNumber(number, userService.findAll()).stream()
                .map(ClientController::accountRow)
                .collect(Collectors.toList());
    }

    /**
     * Links a record to an account whose contact number matches it (ClientService.linkAccount).
     * Admin-only through the filter chain, like the rest of /client/**.
     */
    @PostMapping("/link/{id}")
    public String linkAccount(@PathVariable("id") Long id, @RequestParam("userId") Long userId,
                              Authentication authentication, RedirectAttributes redirect) {
        requireActive(id);
        Optional<User> linked = service.linkAccount(id, userId, userService.findAll(),
                staffOrigin(authentication, "linked by hand"));
        if (linked.isPresent()) {
            redirect.addFlashAttribute("linkMessage", "Linked to " + holderName(linked.get())
                    + ". They can now see this record's history.");
        } else {
            redirect.addFlashAttribute("linkError", "Nothing was linked. The record may already be linked, "
                    + "or that account's number no longer matches.");
        }
        return "redirect:/client/view/" + id;
    }

    @PostMapping("/unlink/{id}")
    public String unlinkAccount(@PathVariable("id") Long id, Authentication authentication,
                                RedirectAttributes redirect) {
        requireActive(id);
        Optional<User> was = service.unlinkAccount(id, staffOrigin(authentication, "unlinked by hand"));
        if (was.isPresent()) {
            redirect.addFlashAttribute("linkMessage",
                    "Unlinked from " + holderName(was.get()) + ". Nothing was deleted.");
        } else {
            redirect.addFlashAttribute("linkError", "Nothing was changed: the record was not linked.");
        }
        return "redirect:/client/view/" + id;
    }

    // Unknown and archived records are a 404, as for edit, update and delete.
    private void requireActive(Long id) {
        try {
            service.getActiveClientById(id);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Client not found");
        }
    }

    // Who holds an account: their full name, else what the Sign-in account row shows - this page
    // shows the email, never the username, unless there is nothing else.
    private static String holderName(User user) {
        return user.getFullName() == null || user.getFullName().isBlank()
                ? accountLabel(user) : user.getFullName().trim();
    }

    /** "Walk-in client" without a linked sign-in account; otherwise their email, else their username. */
    private static String accountLabel(User user) {
        if (user == null) {
            return "Walk-in client";
        }
        if (user.getEmail() != null && !user.getEmail().isBlank()) {
            return user.getEmail().trim();
        }
        if (user.getUsername() != null && !user.getUsername().isBlank()) {
            return user.getUsername().trim();
        }
        return "Linked account";
    }

    @GetMapping("/create")
    public String showCreatePage(Authentication authentication, Model model) {
        model.addAttribute("clientDto", new ClientDto());
        addShellAttributes(authentication, model);
        return "clients/clientCreate";
    }

    @PostMapping("/create")
    public String createClient(@Valid @ModelAttribute ClientDto clientDto, BindingResult result,
                                Authentication authentication, Model model,
                                RedirectAttributes redirectAttributes) {
        if (!result.hasErrors()) {
            try {
                Client saved = service.saveClient(clientDto, staffOrigin(authentication, "added by hand"));
                noteSharedNumber(clientDto, saved.getClientId(), redirectAttributes);
                return "redirect:/client";
            } catch (IllegalArgumentException ex) {
                result.rejectValue("imageFile", "invalid", ex.getMessage());
            }
        }
        addShellAttributes(authentication, model);
        return "clients/clientCreate";
    }

    @GetMapping("/edit/{id}")
    public String showEditClientForm(@PathVariable("id") Long id, Authentication authentication, Model model) {
        Client client = service.getClientById(id);
        if (client.isArchived()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Client not found");
        }

        ClientDto clientDto = new ClientDto();
        clientDto.setFullName(client.getFullName());
        clientDto.setContactNumber(client.getContactNumber());
        clientDto.setEmail(client.getEmail());
        clientDto.setAddress(client.getAddress());

        model.addAttribute("clientDto", clientDto);
        model.addAttribute("clientId", id);
        model.addAttribute("currentImage", client.getImageFileName());
        addShellAttributes(authentication, model);
        return "clients/clientEdit";
    }

    @PutMapping("/update/{id}")
    public String updateClient(@PathVariable("id") Long id,
                                @Valid @ModelAttribute ClientDto clientDto,
                                BindingResult result,
                                Authentication authentication,
                                Model model, RedirectAttributes redirectAttributes) {
        if (service.isArchived(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Client not found");
        }
        if (!result.hasErrors()) {
            try {
                service.updateClient(id, clientDto);
                noteSharedNumber(clientDto, id, redirectAttributes);
                return "redirect:/client";
            } catch (IllegalArgumentException ex) {
                result.rejectValue("imageFile", "invalid", ex.getMessage());
            }
        }
        model.addAttribute("clientId", id);
        model.addAttribute("currentImage", service.getClientById(id).getImageFileName());
        addShellAttributes(authentication, model);
        return "clients/clientEdit";
    }

    // Recorded as linkedBy by the staff actions here, worded like the other staff flows'.
    private String staffOrigin(Authentication authentication, String how) {
        String label = authentication == null ? null
                : userService.findByUsername(authentication.getName())
                        .map(u -> u.getEmployeeLabel(DisplayNames.googleFirstName(authentication)))
                        .orElse(null);
        return (label == null ? "Staff" : "Staff " + label) + ", " + how;
    }

    // Records may share a number (see ClientService.clientForBooking), so this never refuses a save.
    // It names one other record with the number, so an accidental second entry is still noticed.
    private void noteSharedNumber(ClientDto clientDto, Long savedId, RedirectAttributes redirectAttributes) {
        service.findOtherWithContactNumber(clientDto.getContactNumber(), savedId).ifPresent(other ->
                redirectAttributes.addFlashAttribute("sharedNumberNotice",
                        clientDto.getFullName() + " was saved. " + other.getFullName() + " (client #"
                                + other.getClientId() + ") has the same contact number."));
    }

    // A bare "redirect:" is a 302, which fetch's DELETE would re-send as DELETE on follow, 405ing
    // against the GET-only edit route - see Redirects. This is called by fetch, not a form, so it
    // needs the 303.
    @DeleteMapping("/removePhoto/{id}")
    public ResponseEntity<Void> removePhoto(@PathVariable("id") Long id) {
        service.removePhoto(id);
        return Redirects.seeOther("/client/edit/" + id);
    }

    /**
     * Removes a customer, keeping every sale (see ClientService.removeClient). An unknown or already
     * archived id is a 404; any other failure comes back to the list as a message, never a 500 - the
     * removal is one transaction, so a failure has deleted nothing.
     */
    @DeleteMapping("/delete/{id}")
    public String deleteClient(@PathVariable("id") Long id, RedirectAttributes redirect) {
        Client client;
        try {
            client = service.getActiveClientById(id);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Client not found");
        }
        String name = client.getFullName() == null || client.getFullName().isBlank()
                ? "The customer" : client.getFullName().trim();
        try {
            ClientDeleteSummary done = service.removeClient(id);
            redirect.addFlashAttribute("removedMessage", removedMessage(name, done.keptCount()));
        } catch (RuntimeException ex) {
            log.warn("Could not remove client {}", id, ex);
            redirect.addFlashAttribute("removeError",
                    name + " could not be removed, so nothing was deleted. Please try again.");
        }
        return "redirect:/client";
    }

    private static String removedMessage(String name, int salesKept) {
        if (salesKept == 0) {
            return name + " was removed.";
        }
        return name + " was removed. " + salesKept
                + (salesKept == 1 ? " sale record was kept." : " sale records were kept.");
    }
}
