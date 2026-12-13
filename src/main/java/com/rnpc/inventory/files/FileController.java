package com.rnpc.inventory.files;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.util.RecordAccess;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.function.Supplier;

/**
 * Every uploaded file is served from here (batch S1); nothing under public/images/ is a static
 * resource any more.
 *
 * <ul>
 *   <li>/images/{name} - public: catalogue photos and the shop's own files (see PublicImages).</li>
 *   <li>/files/client/{id}/photo - admin only.</li>
 *   <li>/files/repair/{id}/photo - admin, or the customer who owns the repair.</li>
 *   <li>/files/order/{id}/receipt and /files/appointment/{id}/receipt - admin, the owning customer,
 *       or the session that just placed it.</li>
 * </ul>
 *
 * A file the viewer may not see is a 404, never a 403, so these routes do not confirm that one
 * exists. The private routes are addressed by record id, so the rule can be checked against the
 * record before any file name is looked at.
 *
 * This lives outside the controller package on purpose: GlobalNavAttributes is limited to that
 * package, so loading a picture does not run its database lookups.
 */
@Controller
public class FileController {

    private final PublicImages publicImages;
    private final StoredFiles files;
    private final ClientService clients;
    private final RepairRecordService repairs;
    private final OrderService orders;
    private final AppointmentService appointments;

    public FileController(PublicImages publicImages, StoredFiles files, ClientService clients,
                          RepairRecordService repairs, OrderService orders, AppointmentService appointments) {
        this.publicImages = publicImages;
        this.files = files;
        this.clients = clients;
        this.repairs = repairs;
        this.orders = orders;
        this.appointments = appointments;
    }

    @GetMapping("/images/{name}")
    public ResponseEntity<Resource> publicImage(@PathVariable("name") String name) {
        return publicImages.isPublic(name) ? files.serve(name, false) : notFound();
    }

    @GetMapping("/files/client/{id:[0-9]+}/photo")
    public ResponseEntity<Resource> clientPhoto(@PathVariable("id") Long id, Authentication authentication) {
        if (!RecordAccess.isAdmin(authentication)) {
            return notFound();
        }
        return privateFile(() -> clients.getClientById(id).getImageFileName());
    }

    @GetMapping("/files/repair/{id:[0-9]+}/photo")
    public ResponseEntity<Resource> repairPhoto(@PathVariable("id") Long id, Authentication authentication) {
        return privateFile(() -> {
            RepairRecord repair = repairs.getRepairRecordById(id);
            return RecordAccess.canViewRepairPhoto(repair, authentication) ? repair.getImageFileName() : null;
        });
    }

    @GetMapping("/files/order/{id:[0-9]+}/receipt")
    public ResponseEntity<Resource> orderReceipt(@PathVariable("id") Long id, Authentication authentication,
                                                 HttpServletRequest request) {
        return privateFile(() -> {
            Order order = orders.getOrderById(id);
            return RecordAccess.canViewOrder(order, authentication, request.getSession(false))
                    ? order.getReceiptFileName() : null;
        });
    }

    @GetMapping("/files/appointment/{id:[0-9]+}/receipt")
    public ResponseEntity<Resource> appointmentReceipt(@PathVariable("id") Long id, Authentication authentication,
                                                       HttpServletRequest request) {
        return privateFile(() -> {
            Appointment appointment = appointments.getAppointmentById(id);
            return RecordAccess.canViewAppointment(appointment, authentication, request.getSession(false))
                    ? appointment.getReceiptFileName() : null;
        });
    }

    /** An unknown record (the services throw), a refused viewer and a record with no file all read the same. */
    private ResponseEntity<Resource> privateFile(Supplier<String> fileName) {
        String name;
        try {
            name = fileName.get();
        } catch (IllegalArgumentException ex) {
            return notFound();
        }
        return files.serve(name, true);
    }

    private static ResponseEntity<Resource> notFound() {
        return ResponseEntity.notFound().build();
    }
}
