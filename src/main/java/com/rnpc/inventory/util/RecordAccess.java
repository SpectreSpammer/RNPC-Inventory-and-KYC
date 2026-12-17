package com.rnpc.inventory.util;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.RepairRecord;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.HashSet;
import java.util.Set;

/**
 * Who may see one order, appointment or repair (batch S1). The order and appointment pages and the
 * private file routes all ask here, so a page and its receipt can never disagree.
 *
 * An admin sees everything. A signed-in customer sees what belongs to a client linked to their
 * account. A browser session that has just placed an order or booked an appointment sees that one
 * record, which is what lets a signed-out visitor see their own confirmation page and receipt.
 */
public final class RecordAccess {

    private static final String PLACED_ORDERS = "rnpc.placedOrders";
    private static final String PLACED_APPOINTMENTS = "rnpc.placedAppointments";

    private RecordAccess() {
    }

    public static boolean isSignedIn(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
    }

    public static boolean isAdmin(Authentication authentication) {
        return isSignedIn(authentication) && authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
    }

    /** True when this client record is linked to the signed-in account. */
    public static boolean owns(Authentication authentication, Client client) {
        return isSignedIn(authentication) && client != null && client.getUser() != null
                && client.getUser().getUsername() != null
                && client.getUser().getUsername().equals(authentication.getName());
    }

    public static void rememberPlacedOrder(HttpSession session, Long orderId) {
        remember(session, PLACED_ORDERS, orderId);
    }

    public static void rememberPlacedAppointment(HttpSession session, Long appointmentId) {
        remember(session, PLACED_APPOINTMENTS, appointmentId);
    }

    /** @param session the current session, or null when the visitor has none */
    public static boolean canViewOrder(Order order, Authentication authentication, HttpSession session) {
        return isAdmin(authentication) || owns(authentication, order.getClient())
                || remembered(session, PLACED_ORDERS, order.getOrderId());
    }

    /** @param session the current session, or null when the visitor has none */
    public static boolean canViewAppointment(Appointment appointment, Authentication authentication,
                                             HttpSession session) {
        return isAdmin(authentication) || owns(authentication, appointment.getClient())
                || remembered(session, PLACED_APPOINTMENTS, appointment.getAppointmentId());
    }

    /**
     * A repair photo: the owner only once the repair is visible to them (an appointment-sourced
     * repair stays hidden until the appointment is confirmed, as on the repair details modal).
     */
    public static boolean canViewRepairPhoto(RepairRecord repair, Authentication authentication) {
        return isAdmin(authentication) || (owns(authentication, repair.getClient()) && repair.isVisibleToCustomer());
    }

    private static void remember(HttpSession session, String key, Long id) {
        if (session == null || id == null) {
            return;
        }
        Set<Long> ids = new HashSet<>(ids(session, key));
        ids.add(id);
        session.setAttribute(key, ids);
    }

    private static boolean remembered(HttpSession session, String key, Long id) {
        return session != null && id != null && ids(session, key).contains(id);
    }

    @SuppressWarnings("unchecked")
    private static Set<Long> ids(HttpSession session, String key) {
        Object value = session.getAttribute(key);
        return value instanceof Set<?> set ? (Set<Long>) set : Set.of();
    }
}
