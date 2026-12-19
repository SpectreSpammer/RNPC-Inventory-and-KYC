package com.rnpc.inventory.service;

import com.rnpc.inventory.dto.ClientDeleteSummary;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Appointment.RefundStatus;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.Order.OrderStatus;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.RepairRecord.RepairStatus;
import com.rnpc.inventory.entity.TypedContact;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.repository.ClientRepository;
import com.rnpc.inventory.repository.OrderRepository;
import com.rnpc.inventory.repository.RepairRecordRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Removing a customer keeps every sale and deletes the rest (customers batch D1). Repositories are
 * mocked and uploaded files live in a temp folder - no Spring context, no database, nothing under
 * the real public/images. Transaction commit is simulated by driving the registered
 * TransactionSynchronization by hand.
 */
class ClientRemovalServiceTest {

    @TempDir
    Path images;

    private final ClientRepository repo = mock(ClientRepository.class);
    private final RepairRecordRepository repairs = mock(RepairRecordRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final AppointmentRepository appointments = mock(AppointmentRepository.class);
    private final ClientService service = new ClientService(repo, repairs, orders, appointments);

    private Client nami;

    @BeforeEach
    void setUp() throws IOException {
        service.imageDirectory = images;
        nami = new Client();
        nami.setClientId(12L);
        nami.setFullName("nami san");
        nami.setContactNumber("0917 234 5678");
        nami.setEmail("nami@example.com");
        nami.setAddress("1 Grand Line");
        nami.setImageFileName("nami-id.png");
        User account = new User();
        account.setUsername("nami");
        nami.setUser(account);
        file("nami-id.png");
        when(repo.findById(12L)).thenReturn(Optional.of(nami));
        records(List.of(), List.of(), List.of());
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ---- Fixtures ---------------------------------------------------------------------------------

    private void records(List<RepairRecord> r, List<Order> o, List<Appointment> a) {
        when(repairs.findByClient_ClientIdOrderByRepairDateDesc(12L)).thenReturn(r);
        when(orders.findByClient_ClientIdOrderByOrderIdDesc(12L)).thenReturn(o);
        when(appointments.findByClient_ClientId(12L)).thenReturn(a);
    }

    private Path file(String name) throws IOException {
        return Files.writeString(images.resolve(name), "x");
    }

    private boolean exists(String name) {
        return Files.exists(images.resolve(name));
    }

    private static long next = 100;

    private static RepairRecord repair(RepairStatus status, double cost, String photo) {
        RepairRecord r = new RepairRecord();
        r.setRepairId(next++);
        r.setStatus(status);
        r.setCost(cost);
        r.setImageFileName(photo);
        return r;
    }

    private static Order order(OrderStatus status, Order.RefundStatus refund, String receipt) {
        Order o = new Order();
        o.setOrderId(next++);
        o.setStatus(status);
        o.setRefundStatus(refund);
        o.setReceiptFileName(receipt);
        return o;
    }

    private static Appointment appointment(Appointment.Status status, RefundStatus refund, String receipt) {
        Appointment a = new Appointment();
        a.setAppointmentId(next++);
        a.setStatus(status);
        a.setRefundStatus(refund);
        a.setReceiptFileName(receipt);
        return a;
    }

    private static Order order(OrderStatus status) {
        return order(status, Order.RefundStatus.NOT_APPLICABLE, null);
    }

    private static Appointment appointment(Appointment.Status status) {
        return appointment(status, RefundStatus.NOT_APPLICABLE, null);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static List<Object> deleted(org.springframework.data.jpa.repository.JpaRepository repo) {
        ArgumentCaptor<Iterable> captor = ArgumentCaptor.forClass(Iterable.class);
        verify(repo).deleteAll(captor.capture());
        List<Object> out = new java.util.ArrayList<>();
        captor.getValue().forEach(out::add);
        return out;
    }

    // ---- A client with sales is archived ---------------------------------------------------------

    @Test
    void aClientWithSalesIsArchivedItsDetailsAndPhotoAreClearedAndTheSignInStaysLinked() {
        RepairRecord finished = repair(RepairStatus.COMPLETED, 2500, null);
        RepairRecord pullOut = repair(RepairStatus.PENDING, 0, null);
        Order paid = order(OrderStatus.PAID);
        Order unpaid = order(OrderStatus.AWAITING_PAYMENT);
        Appointment confirmed = appointment(Appointment.Status.CONFIRMED);
        Appointment cancelled = appointment(Appointment.Status.CANCELLED);
        records(List.of(finished, pullOut), List.of(paid, unpaid), List.of(confirmed, cancelled));
        User account = nami.getUser();

        ClientDeleteSummary done = service.removeClient(12L);

        assertTrue(done.isArchive());
        assertEquals(1, done.getKeptRepairs());
        assertEquals(1, done.getKeptOrders());
        assertEquals(1, done.getKeptAppointments());
        assertEquals(3, done.keptCount());

        // the client row is kept and archived, not deleted
        verify(repo).save(nami);
        verify(repo, never()).delete(any());
        assertNotNull(nami.getArchivedAt());
        assertTrue(nami.isArchived());
        assertEquals("nami san", nami.getFullName());
        assertNull(nami.getContactNumber());
        assertNull(nami.getEmail());
        assertNull(nami.getAddress());
        assertNull(nami.getImageFileName());
        assertSame(account, nami.getUser(), "the sign-in account stays linked");

        // only the non-sales are deleted; the sales are never passed to a delete
        assertEquals(List.of(pullOut), deleted(repairs));
        assertEquals(List.of(unpaid), deleted(orders));
        assertEquals(List.of(cancelled), deleted(appointments));
    }

    @Test
    void keptSalesLoseTheirTypedCopiesSoTheArchiveRuleStillHolds() {
        Order paid = order(OrderStatus.PAID);
        paid.setClient(nami);
        paid.setTypedContact(TypedContact.of("Nami", "09172345678", "nami@example.com", "2 Delivery Road"));
        Appointment confirmed = appointment(Appointment.Status.CONFIRMED);
        confirmed.setClient(nami);
        confirmed.setTypedContact(TypedContact.of("Nami", "09172345678", "nami@example.com", "1 Grand Line"));
        records(List.of(), List.of(paid), List.of(confirmed));

        service.removeClient(12L);

        assertNull(paid.getTypedContact());
        assertNull(confirmed.getTypedContact());
        verify(orders).saveAll(List.of(paid));
        verify(appointments).saveAll(List.of(confirmed));
        // what a page then shows is the archived record: the name and nothing else
        assertEquals("nami san", paid.getContact().getName());
        assertNull(paid.getContact().getNumber());
        assertNull(paid.getContact().getEmail());
        assertNull(paid.getContact().getAddress());
        assertNull(confirmed.getContact().getNumber());
    }

    @Test
    void eachKindOfSaleIsKept() {
        records(List.of(
                        repair(RepairStatus.COMPLETED, 0, null),
                        repair(RepairStatus.RELEASED, 0, null),
                        repair(RepairStatus.CANCELLED, 500, null)),
                List.of(
                        order(OrderStatus.PAID),
                        order(OrderStatus.CANCELLATION_REQUESTED),
                        order(OrderStatus.CANCELLED, Order.RefundStatus.PENDING, null),
                        order(OrderStatus.AWAITING_PAYMENT, Order.RefundStatus.NOT_APPLICABLE, "receipt.png")),
                List.of(
                        appointment(Appointment.Status.CONFIRMED),
                        appointment(Appointment.Status.CANCELLED, RefundStatus.NOT_REFUNDABLE, null),
                        appointment(Appointment.Status.CANCELLED, RefundStatus.PENDING, null),
                        appointment(Appointment.Status.PENDING, RefundStatus.NOT_APPLICABLE, "receipt.png")));

        ClientDeleteSummary summary = service.deleteSummaryFor(nami);

        assertEquals(3, summary.getKeptRepairs());
        assertEquals(4, summary.getKeptOrders());
        assertEquals(4, summary.getKeptAppointments());
        assertEquals(0, summary.getDeletedRepairs());
        assertEquals(0, summary.getDeletedOrders());
        assertEquals(0, summary.getDeletedAppointments());
        assertTrue(summary.isArchive());
    }

    @Test
    void eachKindOfNonSaleIsDeleted() {
        records(List.of(
                        repair(RepairStatus.PENDING, 0, null),
                        repair(RepairStatus.IN_PROGRESS, 0, null),
                        repair(RepairStatus.CANCELLED, 0, null)),
                List.of(
                        order(OrderStatus.AWAITING_PAYMENT),
                        order(OrderStatus.CANCELLED),
                        order(OrderStatus.CANCELLED, Order.RefundStatus.REFUNDED, "receipt.png")),
                List.of(
                        appointment(Appointment.Status.PENDING),
                        appointment(Appointment.Status.CANCELLED),
                        appointment(Appointment.Status.CANCELLED, RefundStatus.REFUNDED, "receipt.png")));

        ClientDeleteSummary summary = service.deleteSummaryFor(nami);

        assertEquals(0, summary.keptCount());
        assertEquals(3, summary.getDeletedRepairs());
        assertEquals(3, summary.getDeletedOrders());
        assertEquals(3, summary.getDeletedAppointments());
        assertFalse(summary.isArchive());
    }

    @Test
    void anAppointmentAKeptRepairPointsAtIsKeptEvenWhenItIsNotASale() {
        Appointment pending = appointment(Appointment.Status.PENDING);
        RepairRecord finished = repair(RepairStatus.COMPLETED, 1200, null);
        finished.setAppointment(pending);
        records(List.of(finished), List.of(), List.of(pending));

        ClientDeleteSummary summary = service.deleteSummaryFor(nami);

        assertEquals(1, summary.getKeptAppointments());
        assertEquals(0, summary.getDeletedAppointments());
    }

    // ---- A client without sales is deleted with everything -----------------------------------------

    @Test
    void aClientWithoutSalesIsDeletedWithAllItsRecordsIncludingAHiddenAppointmentRepair() {
        Appointment unconfirmed = appointment(Appointment.Status.PENDING);
        RepairRecord hidden = repair(RepairStatus.PENDING, 0, null);
        hidden.setAppointment(unconfirmed); // appointment-sourced and unconfirmed: not visible in Repair History
        assertFalse(hidden.isVisibleToCustomer());
        RepairRecord pullOut = repair(RepairStatus.CANCELLED, 0, null);
        Order cancelled = order(OrderStatus.CANCELLED);
        records(List.of(hidden, pullOut), List.of(cancelled), List.of(unconfirmed));

        ClientDeleteSummary done = service.removeClient(12L);

        assertFalse(done.isArchive());
        assertEquals(2, done.getDeletedRepairs());
        assertEquals(1, done.getDeletedOrders());
        assertEquals(1, done.getDeletedAppointments());
        verify(repo).delete(nami);
        verify(repo, never()).save(any());
        assertNull(nami.getArchivedAt());
        assertEquals(List.of(hidden, pullOut), deleted(repairs));
        assertEquals(List.of(cancelled), deleted(orders));
        assertEquals(List.of(unconfirmed), deleted(appointments));
    }

    @Test
    void recordsAreDeletedInForeignKeyOrderAndTheClientRowLast() {
        Appointment unconfirmed = appointment(Appointment.Status.PENDING);
        RepairRecord hidden = repair(RepairStatus.PENDING, 0, null);
        hidden.setAppointment(unconfirmed);
        records(List.of(hidden), List.of(order(OrderStatus.CANCELLED)), List.of(unconfirmed));

        service.removeClient(12L);

        InOrder order = inOrder(repairs, orders, appointments, repo);
        order.verify(repairs).deleteAll(any(Iterable.class));
        order.verify(orders).deleteAll(any(Iterable.class));
        order.verify(appointments).deleteAll(any(Iterable.class));
        order.verify(repo).delete(nami);
    }

    // ---- Files: deleted only after the commit ------------------------------------------------------

    @Test
    void storedFilesAreDeletedOnlyAfterTheTransactionCommitsAndKeptSalesKeepTheirs() throws IOException {
        file("pullout.png");
        file("unpaid-receipt.png");
        file("cancelled-receipt.png");
        file("kept-repair.png");
        file("kept-receipt.png");
        records(List.of(repair(RepairStatus.PENDING, 0, "pullout.png"),
                        repair(RepairStatus.COMPLETED, 900, "kept-repair.png")),
                List.of(order(OrderStatus.CANCELLED, Order.RefundStatus.NOT_APPLICABLE, "unpaid-receipt.png"),
                        order(OrderStatus.PAID, Order.RefundStatus.NOT_APPLICABLE, "kept-receipt.png")),
                List.of(appointment(Appointment.Status.CANCELLED, RefundStatus.NOT_APPLICABLE, "cancelled-receipt.png")));
        TransactionSynchronizationManager.initSynchronization();

        service.removeClient(12L);

        // the work is done but nothing has committed yet: every file is still there
        for (String name : List.of("nami-id.png", "pullout.png", "unpaid-receipt.png", "cancelled-receipt.png",
                "kept-repair.png", "kept-receipt.png")) {
            assertTrue(exists(name), name + " must survive until the commit");
        }

        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }

        assertFalse(exists("nami-id.png"), "the client photo goes");
        assertFalse(exists("pullout.png"));
        assertFalse(exists("unpaid-receipt.png"));
        assertFalse(exists("cancelled-receipt.png"));
        assertTrue(exists("kept-repair.png"), "a kept sale keeps its photo");
        assertTrue(exists("kept-receipt.png"), "a kept sale keeps its receipt");
    }

    @Test
    void aRolledBackRemovalLeavesEveryFileWhereItIs() throws IOException {
        file("pullout.png");
        records(List.of(repair(RepairStatus.PENDING, 0, "pullout.png")), List.of(), List.of());
        TransactionSynchronizationManager.initSynchronization();

        service.removeClient(12L);
        // the commit never happens (a rollback only calls afterCompletion), so nothing is deleted
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        }

        assertTrue(exists("pullout.png"));
        assertTrue(exists("nami-id.png"));
    }

    @Test
    void filesAreKeptWhenTheRemovalFails() throws IOException {
        file("pullout.png");
        records(List.of(), List.of(order(OrderStatus.CANCELLED, Order.RefundStatus.NOT_APPLICABLE, "pullout.png")),
                List.of());
        doThrow(new IllegalStateException("foreign key")).when(orders).deleteAll(any(Iterable.class));
        TransactionSynchronizationManager.initSynchronization();

        assertThrows(IllegalStateException.class, () -> service.removeClient(12L));

        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty(),
                "nothing may be scheduled for deletion when a step failed");
        assertTrue(exists("pullout.png"));
        assertTrue(exists("nami-id.png"));
        verify(repo, never()).delete(any());
        verify(repo, never()).save(any());
    }

    // ---- Unknown and archived ids ------------------------------------------------------------------

    @Test
    void anUnknownIdIsRejectedAndNothingIsDeleted() {
        when(repo.findById(99L)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.removeClient(99L));
        verify(repairs, never()).deleteAll(any(Iterable.class));
        verify(repo, never()).delete(any());
    }

    @Test
    void anAlreadyArchivedClientIsRejectedAndNothingIsDeleted() {
        nami.setArchivedAt(new Date());

        assertThrows(IllegalArgumentException.class, () -> service.removeClient(12L));
        assertThrows(IllegalArgumentException.class, () -> service.getActiveClientById(12L));
        assertTrue(service.isArchived(12L));
        verify(repairs, never()).deleteAll(any(Iterable.class));
        verify(repo, never()).save(any());
        verify(repo, never()).delete(any());
    }

    // ---- Archived clients are hidden ---------------------------------------------------------------

    @Test
    void theClientListReadsOnlyUnarchivedClients() {
        Client active = new Client();
        active.setClientId(3L);
        when(repo.findByArchivedAtIsNullOrderByClientIdDesc()).thenReturn(List.of(active));

        assertEquals(List.of(active), service.getActiveClients());
        verify(repo, never()).findAll();
        verify(repo, never()).findAll(any(Sort.class));
    }

    @Test
    void theArchivedListIsTheArchivedClientsNewestArchivedFirst() {
        Client newest = new Client();
        Client older = new Client();
        when(repo.findByArchivedAtIsNotNullOrderByArchivedAtDesc()).thenReturn(List.of(newest, older));

        assertEquals(List.of(newest, older), service.getArchivedClients());
        verify(repo, never()).findAll();
    }

    @Test
    void aNewBookingTicketOrCheckoutNeverMatchesAnArchivedClient() {
        // even if an archived row somehow still held its number, it must not be found
        nami.setArchivedAt(new Date());
        when(repo.findAll(any(Sort.class))).thenReturn(List.of(nami));

        assertTrue(firstWithNumber("0917 234 5678").isEmpty());
        assertTrue(service.findOtherWithContactNumber("0917 234 5678", null).isEmpty());
    }

    @Test
    void theListSummariesCoverEveryClientFromOneOrdersQueryAndOneAppointmentsQuery() {
        Order paid = order(OrderStatus.PAID);
        paid.setClient(nami);
        Appointment cancelled = appointment(Appointment.Status.CANCELLED);
        cancelled.setClient(nami);
        when(orders.findAll()).thenReturn(List.of(paid));
        when(appointments.findAll()).thenReturn(List.of(cancelled));
        RepairRecord pullOut = repair(RepairStatus.PENDING, 0, null);

        var summaries = service.deleteSummaries(List.of(nami), java.util.Map.of(12L, List.of(pullOut)));

        ClientDeleteSummary s = summaries.get(12L);
        assertEquals(1, s.getKeptOrders());
        assertEquals(1, s.getDeletedAppointments());
        assertEquals(1, s.getDeletedRepairs());
        verify(orders).findAll();
        verify(appointments).findAll();
    }

    private Optional<Client> firstWithNumber(String number) {
        return service.findAllByContactNumber(number).stream().findFirst();
    }
}
