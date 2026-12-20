package com.rnpc.inventory.controller;

import com.rnpc.inventory.dto.AdminRepairView;
import com.rnpc.inventory.dto.ClientDto;
import com.rnpc.inventory.dto.TicketDto;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Notification;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.util.DisplayNames;
import com.rnpc.inventory.service.ClientCopyPdfService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.service.UserService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.stream.Collectors;

@Controller
@RequestMapping("ticket")
public class TicketController {

    private final ClientService clientService;
    private final RepairRecordService repairRecordService;
    private final NotificationService notificationService;
    private final UserService userService;
    // Stateless (it holds nothing between renders), so it is built here rather than injected.
    private final ClientCopyPdfService clientCopyPdfService = new ClientCopyPdfService();

    @Autowired
    public TicketController(ClientService clientService, RepairRecordService repairRecordService,
                             NotificationService notificationService, UserService userService) {
        this.clientService = clientService;
        this.repairRecordService = repairRecordService;
        this.notificationService = notificationService;
        this.userService = userService;
    }

    // Topbar chrome for the shared layout-app shell, same shape as ClientController's. /ticket/create
    // is admin-only via the filter chain (SecurityConfig.ADMIN_ONLY_CUSTOMER_PATHS), so the admin
    // inbox is always the right one and no isAdmin check belongs here.
    private void addShellAttributes(Authentication authentication, Model model) {
        model.addAttribute("currentUsername", authentication != null ? authentication.getName() : null);
        model.addAttribute("currentRole", "Admin");
        model.addAttribute("unreadNotifications", notificationService.getUnreadCountForAdmin());
        model.addAttribute("recentNotifications",
                notificationService.getForAdmin().stream().limit(15).collect(Collectors.toList()));
    }

    @GetMapping("/create")
    public String showCreatePage(Authentication authentication, Model model) {
        model.addAttribute("ticketDto", new TicketDto());
        addShellAttributes(authentication, model);
        return "tickets/ticketCreate";
    }

    @PostMapping("/create")
    public String createTicket(@Valid @ModelAttribute TicketDto ticketDto, BindingResult result,
                                @RequestParam(value = "linkUserId", required = false) Long linkUserId,
                                Authentication authentication, Model model) {
        // Ticked by staff when the typed number matched a customer account. Absent is the normal case.
        User link = null;
        if (linkUserId != null && !result.hasFieldErrors("contactNumber")) {
            link = clientService.accountToLink(ticketDto.getContactNumber(), linkUserId, userService.findAll())
                    .orElse(null);
            if (link == null) {
                result.rejectValue("contactNumber", "link.mismatch", ClientService.LINK_MISMATCH);
            }
        }
        if (result.hasErrors()) {
            addShellAttributes(authentication, model);
            model.addAttribute("linkUserId", linkUserId);
            return "tickets/ticketCreate";
        }

        // The acting admin's employee label (see RepairRecord.receivedByEmployeeId), the same
        // pattern OrderController.markPaid uses for verifiedByEmployeeId. authentication is
        // never null in practice (the filter chain requires an admin on this route), but every
        // other handler here still checks before dereferencing it - see addShellAttributes.
        String receivedByEmployeeId = authentication == null ? null
                : userService.findByUsername(authentication.getName()).map(u -> u.getEmployeeLabel(DisplayNames.googleFirstName(authentication))).orElse(null);

        // A walk-in goes on an unlinked record with this number, or a new one - never one linked to
        // an account (ClientService.clientForBooking) unless staff ticked that account, which files it
        // under their record or a new linked one (clientForCounterLink). A matched record keeps
        // whatever it already has: only a blank name/email/address is filled in from what was typed.
        ClientDto clientDto = new ClientDto();
        clientDto.setFullName(ticketDto.getFullName());
        clientDto.setContactNumber(ticketDto.getContactNumber());
        clientDto.setEmail(ticketDto.getEmail());
        clientDto.setAddress(ticketDto.getAddress());
        String staffLabel = receivedByEmployeeId == null ? "Staff" : "Staff " + receivedByEmployeeId;
        Client client = link == null
                ? clientService.clientForBooking(clientDto, null, true, staffLabel + ", walk-in ticket")
                : clientService.clientForCounterLink(clientDto, link, staffLabel + ", linked at the counter, walk-in ticket");
        clientService.fillMissingDetails(client, ticketDto.getFullName(), ticketDto.getEmail(), ticketDto.getAddress());

        RepairRecord repairRecord = repairRecordService.createFromTicket(client, ticketDto, receivedByEmployeeId);
        notificationService.notifyAdmin(
                "New ticket " + repairRecord.getJobOrderNumber() + " created for " + client.getFullName()
                        + " (" + ticketDto.getDeviceType() + ")",
                Notification.EntityType.REPAIR, repairRecord.getRepairId());
        return "redirect:/ticket/" + repairRecord.getRepairId();
    }

    @GetMapping("/{id}")
    public String showTicket(@PathVariable("id") Long id, Authentication authentication, Model model) {
        RepairRecord repairRecord = repairRecordService.getRepairRecordById(id);
        model.addAttribute("repair", repairRecord);
        model.addAttribute("client", repairRecord.getClient());
        // Precomputed rather than built in the template - avoids a ternary split across multiple
        // ${...} blocks (a past SpEL parse-error source here) and keeps the middle dot a real
        // UTF-8 character rather than an HTML entity, which th:text would render literally.
        model.addAttribute("ticketSubtitle", ticketSubtitle(repairRecord));
        // This page is the "ticket created" screen right after POST /ticket/create (always PENDING)
        // but also what the repair edit form's "View client copy" link opens for a repair in any
        // status. A PENDING repair keeps the "Ticket created" wording; any other status gets a
        // neutral title, heading and banner, with the status in words from the shared label.
        model.addAttribute("freshTicket", repairRecord.getStatus() == RepairRecord.RepairStatus.PENDING);
        AdminRepairView slipView = AdminRepairView.from(repairRecord);
        model.addAttribute("slipView", slipView);
        model.addAttribute("statusWords", slipView.getStatusLabel());
        addShellAttributes(authentication, model);
        return "tickets/ticketPrint";
    }

    private static String ticketSubtitle(RepairRecord repairRecord) {
        String device = repairRecord.deviceSummary(", ");
        return "Job order " + repairRecord.getJobOrderNumber() + " for " + repairRecord.getClient().getFullName()
                + (device.isEmpty() ? "" : " · " + device);
    }

    // The repair list's "Print" button fetches just the slip markup via JS and drops it into a
    // modal instead of navigating to the full /ticket/{id} page - reuses the exact same fragment.
    @GetMapping("/{id}/modal")
    public String showTicketModal(@PathVariable("id") Long id, Model model) {
        RepairRecord repairRecord = repairRecordService.getRepairRecordById(id);
        model.addAttribute("repair", repairRecord);
        model.addAttribute("client", repairRecord.getClient());
        model.addAttribute("slipView", AdminRepairView.from(repairRecord));
        return "tickets/ticketPrint :: ticketSlip";
    }

    // The same slip as a PDF (A5 portrait), opened inline in a new tab from the repair edit form's
    // "View client copy" link. Admin-only through the filter chain (ADMIN_ONLY_CUSTOMER_PATHS), like
    // the slip itself. Unlike /{id}, an unknown id is a 404 rather than an unhandled exception.
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> showClientCopyPdf(@PathVariable("id") Long id) {
        RepairRecord repairRecord;
        try {
            repairRecord = repairRecordService.getRepairRecordById(id);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No repair record " + id);
        }
        byte[] pdf = clientCopyPdfService.render(repairRecord);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(ClientCopyPdfService.fileName(repairRecord)).build().toString())
                .cacheControl(CacheControl.noStore())
                .body(pdf);
    }

    // "View Tickets" in the admin nav's Tickets dropdown links here. It is the same admin list as
    // /repair (repairs/repairIndex.html), in ticket mode: the "Tickets" wording, the New Ticket
    // button and the Tickets > View Tickets sidebar item. Only an admin sees that page - a customer's
    // own Repair History is /repair (the customer template), so anyone else is sent there.
    @GetMapping("/view")
    public String showTicketView(@RequestParam(value = "clientId", required = false) Long clientId,
                                  Authentication authentication, Model model) {
        if (!isAdmin(authentication)) {
            return "redirect:/repair";
        }
        List<RepairRecord> repairs = clientId != null
                ? repairRecordService.getRepairRecordsByClient(clientId)
                : repairRecordService.getAllRepairRecords();

        model.addAttribute("repairs", repairs);
        model.addAttribute("repairViews", repairs.stream().map(AdminRepairView::from).collect(Collectors.toList()));
        model.addAttribute("clientId", clientId);
        model.addAttribute("isAdmin", true);
        model.addAttribute("ticketMode", true);
        if (clientId != null) {
            model.addAttribute("client", clientService.getClientById(clientId));
        }
        addShellAttributes(authentication, model);
        return "repairs/repairIndex";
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
}
