package com.rnpc.inventory.entity;

import com.rnpc.inventory.dto.ClientView;
import com.rnpc.inventory.entity.RepairRecord.RepairStatus;
import com.rnpc.inventory.repository.ClientRepository;
import com.rnpc.inventory.repository.RepairRecordRepository;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.util.RecordAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Appointments batch, step 4: a repair has two visibility rules. The customer sees it only when there is no
 * appointment or the appointment is CONFIRMED. The admin sees that too, plus the record of a booking that
 * expired or was cancelled once it is no longer PENDING (closed by the shop, or worked on since). Checked on
 * the entity, then through every place the rule is used.
 */
class RepairVisibilityTest {

    private static final String OWNER = "owner@example.com";

    private final RepairRecordRepository repo = mock(RepairRecordRepository.class);
    private final RepairRecordService service = new RepairRecordService(repo, mock(ClientRepository.class));

    private Client client;

    @BeforeEach
    void setUp() {
        User account = new User();
        account.setUsername(OWNER);
        client = new Client();
        client.setClientId(7L);
        client.setUser(account);
    }

    private RepairRecord repair(Long id, Appointment.Status booking, RepairStatus status) {
        RepairRecord r = new RepairRecord();
        r.setRepairId(id);
        r.setJobOrderNumber("JO-" + String.format("%05d", id));
        r.setClient(client);
        r.setStatus(status);
        if (booking != null) {
            Appointment a = new Appointment();
            a.setStatus(booking);
            r.setAppointment(a);
        }
        return r;
    }

    // ---- The entity --------------------------------------------------------------------------------------

    @Test
    void aWalkInRepairWithNoAppointmentIsVisibleToBoth() {
        RepairRecord r = repair(1L, null, RepairStatus.PENDING);

        assertTrue(r.isVisibleToCustomer());
        assertTrue(r.isVisibleToAdmin());
    }

    @Test
    void aRepairOfAConfirmedBookingIsVisibleToBoth() {
        RepairRecord r = repair(1L, Appointment.Status.CONFIRMED, RepairStatus.PENDING);

        assertTrue(r.isVisibleToCustomer());
        assertTrue(r.isVisibleToAdmin());
    }

    @Test
    void aRepairOfAStillPendingBookingIsHiddenFromBoth() {
        RepairRecord r = repair(1L, Appointment.Status.PENDING, RepairStatus.PENDING);

        assertFalse(r.isVisibleToCustomer());
        assertFalse(r.isVisibleToAdmin());
    }

    @Test
    void aRepairClosedBecauseItsBookingExpiredIsAdminOnly() {
        RepairRecord r = repair(1L, Appointment.Status.EXPIRED, RepairStatus.CANCELLED);

        assertFalse(r.isVisibleToCustomer());
        assertTrue(r.isVisibleToAdmin());
    }

    @Test
    void aRepairClosedBecauseItsBookingWasCancelledIsAdminOnly() {
        RepairRecord r = repair(1L, Appointment.Status.CANCELLED, RepairStatus.CANCELLED);

        assertFalse(r.isVisibleToCustomer());
        assertTrue(r.isVisibleToAdmin());
    }

    @Test
    void aRepairWorkedOnBehindACancelledOrExpiredBookingIsStillAdminVisibleAndNeverCustomerVisible() {
        for (Appointment.Status booking : List.of(Appointment.Status.EXPIRED, Appointment.Status.CANCELLED)) {
            for (RepairStatus status : List.of(RepairStatus.IN_PROGRESS, RepairStatus.COMPLETED,
                    RepairStatus.RELEASED)) {
                RepairRecord r = repair(1L, booking, status);
                assertFalse(r.isVisibleToCustomer(), booking + " / " + status);
                assertTrue(r.isVisibleToAdmin(), booking + " / " + status);
            }
        }
    }

    @Test
    void anOldStrandedPendingRepairBehindACancelledBookingStaysHiddenAsItAlwaysWas() {
        // Cancelled before the repair was ever closed (no backfill): it must not surface as an open ticket.
        RepairRecord stranded = repair(1L, Appointment.Status.CANCELLED, RepairStatus.PENDING);

        assertFalse(stranded.isVisibleToCustomer());
        assertFalse(stranded.isVisibleToAdmin());
    }

    // ---- The service lists -------------------------------------------------------------------------------

    private List<RepairRecord> mixed() {
        return List.of(
                repair(1L, null, RepairStatus.PENDING),
                repair(2L, Appointment.Status.CONFIRMED, RepairStatus.PENDING),
                repair(3L, Appointment.Status.EXPIRED, RepairStatus.CANCELLED),
                repair(4L, Appointment.Status.CANCELLED, RepairStatus.CANCELLED),
                repair(5L, Appointment.Status.PENDING, RepairStatus.PENDING),
                repair(6L, Appointment.Status.CANCELLED, RepairStatus.PENDING));
    }

    private static List<Long> ids(List<RepairRecord> repairs) {
        return repairs.stream().map(RepairRecord::getRepairId).toList();
    }

    @Test
    void theAdminListsIncludeTheClosedRepairsOfExpiredAndCancelledBookings() {
        when(repo.findAll(any(Sort.class))).thenReturn(mixed());
        when(repo.findByClient_ClientIdOrderByRepairDateDesc(7L)).thenReturn(mixed());

        assertEquals(List.of(1L, 2L, 3L, 4L), ids(service.getAllRepairRecords()));
        assertEquals(List.of(1L, 2L, 3L, 4L), ids(service.getRepairRecordsByClient(7L)));
    }

    @Test
    void theCustomersOwnListNeverIncludesThem() {
        when(repo.findByClient_User_UsernameOrderByRepairDateDesc(OWNER)).thenReturn(mixed());

        assertEquals(List.of(1L, 2L), ids(service.getRepairRecordsForUser(OWNER)));
    }

    // ---- The other places the rule is used ---------------------------------------------------------------

    @Test
    void theCustomersListChipsAreTheAdminsView() {
        ClientView view = ClientView.from(client, mixed());

        assertEquals(4, view.getJobOrderCount());
        assertEquals(6, view.getRepairCount());
    }

    @Test
    void anOwnerIsRefusedTheClosedRepairsPhotoButTheAdminIsNot() {
        RepairRecord closed = repair(3L, Appointment.Status.EXPIRED, RepairStatus.CANCELLED);
        Authentication owner = new UsernamePasswordAuthenticationToken(OWNER, "x",
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        Authentication admin = new UsernamePasswordAuthenticationToken("admin@example.com", "x",
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        assertFalse(RecordAccess.canViewRepairPhoto(closed, owner));
        assertTrue(RecordAccess.canViewRepairPhoto(closed, admin));
    }
}
