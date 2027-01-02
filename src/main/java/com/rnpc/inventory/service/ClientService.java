package com.rnpc.inventory.service;

import com.rnpc.inventory.dto.ClientDeleteSummary;
import com.rnpc.inventory.dto.ClientDto;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.repository.ClientRepository;
import com.rnpc.inventory.repository.OrderRepository;
import com.rnpc.inventory.repository.RepairRecordRepository;
import com.rnpc.inventory.util.ImageUploadValidator;
import com.rnpc.inventory.util.PhoneNumbers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Date;
import java.util.stream.Collectors;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class ClientService {
    private static final Logger log = LoggerFactory.getLogger(ClientService.class);

    private final ClientRepository repo;
    private final RepairRecordRepository repairRepo;
    private final OrderRepository orderRepo;
    private final AppointmentRepository appointmentRepo;

    // Where uploads are written and deleted. On a host whose disk is wiped on redeploy, point this at
    // a volume (APP_UPLOADDIRECTORY). Not final so a test can point it at a temp folder.
    Path imageDirectory = Paths.get("public/images");

    @Value("${app.upload-directory:public/images}")
    void setUploadDirectory(String directory) {
        this.imageDirectory = Paths.get(directory);
    }

    @Autowired
    public ClientService(ClientRepository repo, RepairRecordRepository repairRepo,
                         OrderRepository orderRepo, AppointmentRepository appointmentRepo) {
        this.repo = repo;
        this.repairRepo = repairRepo;
        this.orderRepo = orderRepo;
        this.appointmentRepo = appointmentRepo;
    }

    /**
     * Every client that has not been archived, newest first. This is the one list the Customers page
     * and the repair client pickers read, so an archived client (customers batch D1) never appears
     * in either.
     */
    public List<Client> getActiveClients() {
        return repo.findByArchivedAtIsNullOrderByClientIdDesc();
    }

    /** The archived clients, newest archived first. Only the Customers list's Archived tab reads this. */
    public List<Client> getArchivedClients() {
        return repo.findByArchivedAtIsNotNullOrderByArchivedAtDesc();
    }

    public Client getClientById(Long id) {
        return repo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Invalid client Id: " + id));
    }

    /** An existing client that has not been archived; unknown and archived ids both throw. */
    public Client getActiveClientById(Long id) {
        Client client = getClientById(id);
        if (client.isArchived()) {
            throw new IllegalArgumentException("Client is archived: " + id);
        }
        return client;
    }

    /** True for an existing archived client. An unknown id throws, like {@link #getClientById}. */
    public boolean isArchived(Long id) {
        return getClientById(id).isArchived();
    }

    /**
     * Every client whose number is the same phone as this one (see PhoneNumbers.matchKey), oldest
     * first. Compared on digits alone, in Java, because the stored form is not guaranteed to be
     * canonical (a landline keeps what was typed, and rows from before the format rule are raw) -
     * fine at shop scale; a stored digits column would be the next step if the table gets large.
     */
    public List<Client> findAllByContactNumber(String contactNumber) {
        String key = PhoneNumbers.matchKey(contactNumber);
        if (key.isEmpty()) {
            return List.of();
        }
        // An archived client has no contact number left, so it cannot match; the explicit filter keeps
        // a new booking, ticket or checkout from ever being filed under one.
        return repo.findAll(Sort.by(Sort.Direction.ASC, "clientId")).stream()
                .filter(c -> !c.isArchived())
                .filter(c -> key.equals(PhoneNumbers.matchKey(c.getContactNumber())))
                .toList();
    }

    /**
     * A client other than {@code excludeClientId} (null when creating) who already has this number,
     * for rejecting a new or edited client. Empty means the number is free to use.
     */
    public Optional<Client> findOtherWithContactNumber(String contactNumber, Long excludeClientId) {
        return findAllByContactNumber(contactNumber).stream()
                .filter(c -> !c.getClientId().equals(excludeClientId))
                .findFirst();
    }

    /**
     * The client a booking or checkout is filed under. An account is only ever linked to a record
     * created for it, never to one that already existed: typing a phone number proves nothing, and a
     * link shows that account everything filed under the record.
     *
     * <ul>
     *   <li>Signed in: the account's own record (the one with the typed number if it has several,
     *       else its oldest), or a new one created already linked - even when an unlinked record has
     *       the same number, which is left as it is.</li>
     *   <li>Signed out, or staff acting for somebody (a walk-in ticket, an admin's booking or
     *       checkout): an unlinked record with that number, or a new one. Never a linked record: a
     *       stranger may have typed that number first, and their account would see what was filed
     *       under it.</li>
     * </ul>
     *
     * @param account the signed-in customer's account, or null when signed out or staff
     * @param staff   true when an admin is entering this for a customer
     * @param origin  recorded with the time, as linkedBy / linkedAt, on whatever record this creates -
     *                on an unlinked one (staff or guest) the columns say how it came to exist. A
     *                reused record is not restamped.
     */
    public Client clientForBooking(ClientDto typed, User account, boolean staff, String origin) {
        if (staff || account == null) {
            return findAllByContactNumber(typed.getContactNumber()).stream()
                    .filter(c -> c.getUser() == null)
                    .findFirst()
                    .orElseGet(() -> createStamped(typed, null, origin));
        }

        List<Client> own = repo.findAll(Sort.by(Sort.Direction.ASC, "clientId")).stream()
                .filter(c -> !c.isArchived())
                .filter(c -> c.getUser() != null && c.getUser().getId().equals(account.getId()))
                .toList();
        if (!own.isEmpty()) {
            String key = PhoneNumbers.matchKey(typed.getContactNumber());
            return own.stream()
                    .filter(c -> key.equals(PhoneNumbers.matchKey(c.getContactNumber())))
                    .findFirst()
                    .orElse(own.get(0));
        }

        return createStamped(typed, account, origin);
    }

    /**
     * The accounts staff may link this record to: customer accounts whose contact number is the
     * record's, either on their profile or on a record that is already theirs. There is deliberately
     * no other way to choose an account. Empty for a linked or archived record, or one with no number.
     * A match only means somebody typed that number, so staff confirm who it is.
     */
    public List<User> accountsMatching(Client record, List<User> accounts) {
        return record.getUser() != null || record.isArchived()
                ? List.of() : accountsForNumber(record.getContactNumber(), accounts);
    }

    /**
     * The customer accounts holding this number, on their profile or on a record that is theirs. An
     * account with no email is left out: Google sign-in finds accounts by email, so nobody can open it
     * and linking to it would show the customer nothing. An existing link to one is not touched.
     */
    public List<User> accountsForNumber(String contactNumber, List<User> accounts) {
        String key = PhoneNumbers.matchKey(contactNumber);
        if (key.isEmpty()) {
            return List.of();
        }
        Set<Long> owners = findAllByContactNumber(contactNumber).stream()
                .filter(c -> c.getUser() != null)
                .map(c -> c.getUser().getId())
                .collect(Collectors.toSet());
        return accounts.stream()
                .filter(u -> u.getRole() == User.Role.CUSTOMER)
                .filter(u -> u.getEmail() != null && !u.getEmail().isBlank())
                .filter(u -> owners.contains(u.getId()) || key.equals(PhoneNumbers.matchKey(u.getContactNumber())))
                .sorted(Comparator.comparing(User::getId))
                .toList();
    }

    /** What the walk-in and booking forms say when a ticked account does not hold the typed number. */
    public static final String LINK_MISMATCH =
            "That account does not have this number, so nothing was saved. Check the number and the tick box.";

    /** The account staff ticked at the counter, only while it still holds the typed number. */
    public Optional<User> accountToLink(String contactNumber, Long userId, List<User> accounts) {
        return accountsForNumber(contactNumber, accounts).stream()
                .filter(u -> u.getId().equals(userId))
                .findFirst();
    }

    /**
     * The record for a walk-in ticket or admin booking when staff confirm the customer is this
     * account (see accountToLink): the account's own record with the typed number, else a new one,
     * linked. An unlinked record with the number is deliberately not reused - linking it would show
     * the account its earlier history, which only the Link button on the record's page does.
     */
    public Client clientForCounterLink(ClientDto typed, User account, String origin) {
        return findAllByContactNumber(typed.getContactNumber()).stream()
                .filter(c -> c.getUser() != null && c.getUser().getId().equals(account.getId()))
                .findFirst()
                .orElseGet(() -> createStamped(typed, account, origin));
    }

    /**
     * Staff linking a record by hand, which shows that account everything filed under it. The match
     * is worked out again here, so a stale page or a forged account id links nothing.
     *
     * @return the account linked, or empty when this record may not be linked to it
     */
    @Transactional
    public Optional<User> linkAccount(Long clientId, Long userId, List<User> accounts, String origin) {
        Client record = getActiveClientById(clientId);
        Optional<User> match = accountsMatching(record, accounts).stream()
                .filter(u -> u.getId().equals(userId))
                .findFirst();
        match.ifPresent(user -> setOwner(record, user, origin));
        return match;
    }

    /**
     * Takes the record away from its account. Nothing filed under it changes; the stamp says who did.
     *
     * @return the account it was linked to, or empty when it had none
     */
    @Transactional
    public Optional<User> unlinkAccount(Long clientId, String origin) {
        Client record = getActiveClientById(clientId);
        Optional<User> owner = Optional.ofNullable(record.getUser());
        owner.ifPresent(user -> setOwner(record, null, origin));
        return owner;
    }

    private void setOwner(Client record, User owner, String origin) {
        record.setUser(owner);
        record.setLinkedAt(new Date());
        record.setLinkedBy(origin);
        repo.save(record);
    }

    private Client createStamped(ClientDto typed, User account, String origin) {
        Client created = mapToEntity(typed);
        created.setCreatedAt(new Date());
        created.setUser(account);
        created.setLinkedAt(new Date());
        created.setLinkedBy(origin);
        return repo.save(created);
    }

    /**
     * Fills blanks on an existing client with freshly typed details, without ever overwriting a
     * value already on file. Used when a walk-in ticket's contact number matches an existing client
     * (batch 5): the typed name/email/address might just confirm what's already there, or might
     * fill a gap for a client who was created with less information the first time - but a walk-in
     * typo must never silently replace a value the client already gave.
     */
    public void fillMissingDetails(Client client, String fullName, String email, String address) {
        boolean changed = false;
        if (blankToNull(client.getFullName()) == null && blankToNull(fullName) != null) {
            client.setFullName(fullName.trim());
            changed = true;
        }
        if (client.getEmail() == null && blankToNull(email) != null) {
            client.setEmail(blankToNull(email));
            changed = true;
        }
        if (client.getAddress() == null && blankToNull(address) != null) {
            client.setAddress(blankToNull(address));
            changed = true;
        }
        if (changed) {
            repo.save(client);
        }
    }

    /** A record staff add by hand on the Customers page. Unlinked; {@code origin} says who added it. */
    public Client saveClient(ClientDto clientDto, String origin) {
        String storageFileName = handleFileUpload(clientDto.getImageFile());
        Client client = mapToEntity(clientDto);
        client.setCreatedAt(new Date());
        client.setLinkedAt(client.getCreatedAt());
        client.setLinkedBy(origin);
        client.setImageFileName(storageFileName);
        return repo.save(client);
    }

    public Client updateClient(Long id, ClientDto clientDto) {
        Client client = getClientById(id);
        updateEntity(client, clientDto);

        if (clientDto.getImageFile() != null && !clientDto.getImageFile().isEmpty()) {
            deleteImageFile(client.getImageFileName());
            String storageFileName = handleFileUpload(clientDto.getImageFile());
            client.setImageFileName(storageFileName);
        }

        return repo.save(client);
    }

    public void removePhoto(Long id) {
        Client client = getClientById(id);
        deleteImageFile(client.getImageFileName());
        client.setImageFileName(null);
        repo.save(client);
    }

    // ---- Removing a customer (customers batch D1) ---------------------------------------------------
    //
    // "Delete customer" keeps every sale and removes everything else. A SALE is a record money
    // changed hands for (or is still owed on); everything else is deleted with its stored files. A
    // client with at least one kept record is ARCHIVED - the row stays so those records keep the
    // name - and one with none is deleted. The linked sign-in account is never touched.

    /** A repair is a sale once it is finished, or cancelled after a fee (cost above zero) was kept. */
    static boolean isSale(RepairRecord r) {
        RepairRecord.RepairStatus status = r.getStatus();
        if (status == null) {
            return true; // unclassifiable: never delete what cannot be recognised as a non-sale
        }
        return switch (status) {
            case COMPLETED, RELEASED -> true;
            case CANCELLED -> r.getCost() > 0;
            case PENDING, IN_PROGRESS -> false;
        };
    }

    /** An order is a sale when paid, being cancelled, owing a refund, or awaiting payment with a receipt. */
    static boolean isSale(Order o) {
        Order.OrderStatus status = o.getStatus();
        if (status == null) {
            return true;
        }
        if (o.getRefundStatus() == Order.RefundStatus.PENDING) {
            return true;
        }
        return switch (status) {
            case PAID, CANCELLATION_REQUESTED -> true;
            case AWAITING_PAYMENT -> hasText(o.getReceiptFileName());
            case CANCELLED -> false;
        };
    }

    /**
     * An appointment is a sale when confirmed, when the reservation fee is kept (NOT_REFUNDABLE) or
     * owed back (refund PENDING), or while pending with a receipt uploaded. An EXPIRED one with a payment
     * on record is already a sale by the refund check (its fee is kept); the case below is only reached
     * by one with no payment recorded, which is not.
     */
    static boolean isSale(Appointment a) {
        Appointment.Status status = a.getStatus();
        if (status == null) {
            return true;
        }
        Appointment.RefundStatus refund = a.getRefundStatus();
        if (refund == Appointment.RefundStatus.NOT_REFUNDABLE || refund == Appointment.RefundStatus.PENDING) {
            return true;
        }
        return switch (status) {
            case CONFIRMED -> true;
            case PENDING -> hasText(a.getReceiptFileName());
            case CANCELLED, EXPIRED -> false;
        };
    }

    /** Which of a client's records are kept and which are deleted. */
    static final class RemovalPlan {
        final List<RepairRecord> keepRepairs = new ArrayList<>();
        final List<RepairRecord> deleteRepairs = new ArrayList<>();
        final List<Order> keepOrders = new ArrayList<>();
        final List<Order> deleteOrders = new ArrayList<>();
        final List<Appointment> keepAppointments = new ArrayList<>();
        final List<Appointment> deleteAppointments = new ArrayList<>();

        static RemovalPlan of(List<RepairRecord> repairs, List<Order> orders, List<Appointment> appointments) {
            RemovalPlan plan = new RemovalPlan();
            Set<Long> pointedAtByKeptRepairs = new HashSet<>();
            for (RepairRecord r : repairs) {
                if (isSale(r)) {
                    plan.keepRepairs.add(r);
                    if (r.getAppointment() != null) {
                        pointedAtByKeptRepairs.add(r.getAppointment().getAppointmentId());
                    }
                } else {
                    plan.deleteRepairs.add(r);
                }
            }
            for (Order o : orders) {
                (isSale(o) ? plan.keepOrders : plan.deleteOrders).add(o);
            }
            // An appointment a kept repair points at stays too, or the repair's foreign key would fail.
            for (Appointment a : appointments) {
                boolean keep = isSale(a) || pointedAtByKeptRepairs.contains(a.getAppointmentId());
                (keep ? plan.keepAppointments : plan.deleteAppointments).add(a);
            }
            return plan;
        }

        boolean hasSales() {
            return !(keepRepairs.isEmpty() && keepOrders.isEmpty() && keepAppointments.isEmpty());
        }
    }

    private static ClientDeleteSummary summarise(Client client, RemovalPlan plan) {
        return new ClientDeleteSummary(client.getFullName(), client.getUser() != null,
                plan.keepRepairs.size(), plan.keepOrders.size(), plan.keepAppointments.size(),
                plan.deleteRepairs.size(), plan.deleteOrders.size(), plan.deleteAppointments.size());
    }

    /** What removing this one client would do - for the details page's confirmation. */
    public ClientDeleteSummary deleteSummaryFor(Client client) {
        Long id = client.getClientId();
        return summarise(client, RemovalPlan.of(
                repairRepo.findByClient_ClientIdOrderByRepairDateDesc(id),
                orderRepo.findByClient_ClientIdOrderByOrderIdDesc(id),
                appointmentRepo.findByClient_ClientId(id)));
    }

    /**
     * The same for a whole list, for the Customers page: orders and appointments are read once and
     * grouped by client (the caller already has every repair grouped), not queried per client.
     */
    public Map<Long, ClientDeleteSummary> deleteSummaries(List<Client> clients,
                                                          Map<Long, List<RepairRecord>> repairsByClient) {
        Map<Long, List<Order>> ordersByClient = new HashMap<>();
        for (Order o : orderRepo.findAll()) {
            ordersByClient.computeIfAbsent(o.getClient().getClientId(), k -> new ArrayList<>()).add(o);
        }
        Map<Long, List<Appointment>> appointmentsByClient = new HashMap<>();
        for (Appointment a : appointmentRepo.findAll()) {
            appointmentsByClient.computeIfAbsent(a.getClient().getClientId(), k -> new ArrayList<>()).add(a);
        }
        Map<Long, ClientDeleteSummary> out = new HashMap<>();
        for (Client c : clients) {
            Long id = c.getClientId();
            out.put(id, summarise(c, RemovalPlan.of(
                    repairsByClient.getOrDefault(id, List.of()),
                    ordersByClient.getOrDefault(id, List.of()),
                    appointmentsByClient.getOrDefault(id, List.of()))));
        }
        return out;
    }

    /**
     * Removes a customer, keeping every sale. One transaction, in foreign-key order: non-sale
     * repairs, then orders (their items go with them), then appointments, then the client row is
     * either deleted (no sales) or archived (sales kept: archived_at set, contact details, address
     * and photo cleared, along with the typed copies on kept orders and appointments; name and
     * sign-in link kept). Stored files are deleted only after the
     * transaction commits, so a failed removal never loses a photo or receipt.
     *
     * @throws IllegalArgumentException for an unknown or already archived id
     */
    @Transactional
    public ClientDeleteSummary removeClient(Long id) {
        Client client = getActiveClientById(id);
        RemovalPlan plan = RemovalPlan.of(
                repairRepo.findByClient_ClientIdOrderByRepairDateDesc(id),
                orderRepo.findByClient_ClientIdOrderByOrderIdDesc(id),
                appointmentRepo.findByClient_ClientId(id));
        ClientDeleteSummary done = summarise(client, plan);

        List<String> files = new ArrayList<>();
        plan.deleteRepairs.forEach(r -> addFile(files, r.getImageFileName()));
        plan.deleteOrders.forEach(o -> addFile(files, o.getReceiptFileName()));
        plan.deleteAppointments.forEach(a -> addFile(files, a.getReceiptFileName()));
        addFile(files, client.getImageFileName());

        repairRepo.deleteAll(plan.deleteRepairs);
        repairRepo.flush();
        orderRepo.deleteAll(plan.deleteOrders);
        orderRepo.flush();
        appointmentRepo.deleteAll(plan.deleteAppointments);
        appointmentRepo.flush();

        if (plan.hasSales()) {
            client.setArchivedAt(new Date());
            client.setContactNumber(null);
            client.setEmail(null);
            client.setAddress(null);
            client.setImageFileName(null);
            repo.save(client);
            // The kept sales carry their own copies of those details; clear them too, so these
            // records fall back to the archived one, which has only the name.
            plan.keepOrders.forEach(o -> o.setTypedContact(null));
            orderRepo.saveAll(plan.keepOrders);
            plan.keepAppointments.forEach(a -> a.setTypedContact(null));
            appointmentRepo.saveAll(plan.keepAppointments);
        } else {
            repo.delete(client);
        }

        deleteFilesAfterCommit(files);
        return done;
    }

    private static void addFile(List<String> files, String name) {
        if (hasText(name)) {
            files.add(name);
        }
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    /**
     * Registered last, after every database step has succeeded, and run only from afterCommit - a
     * rollback (or an exception before this line) leaves every file where it is. Outside a
     * transaction there is nothing to wait for, so the files go straight away.
     */
    private void deleteFilesAfterCommit(List<String> names) {
        if (names.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    names.forEach(ClientService.this::deleteStoredFile);
                }
            });
        } else {
            names.forEach(this::deleteStoredFile);
        }
    }

    private void deleteStoredFile(String name) {
        try {
            Path base = imageDirectory.toAbsolutePath().normalize();
            Path target = base.resolve(name).normalize();
            if (target.startsWith(base)) {
                Files.deleteIfExists(target);
            }
        } catch (Exception ex) {
            // The rows are already gone; a leftover file is harmless and must not turn a successful
            // removal into an error.
            log.warn("Could not delete stored file {}: {}", name, ex.getMessage());
        }
    }

    /**
     * Same rules as ProfilePhotoService.save, since a client's photo is the same kind of identity
     * check - now held in one place, ImageUploadValidator (shared with the repair photos). Unlike
     * ProfilePhotoService, the file is stored as uploaded rather than re-encoded - the validator only
     * screens it before handleFileUpload writes it.
     */
    private void validatePhoto(MultipartFile file) {
        ImageUploadValidator.validate(file);
    }

    private String handleFileUpload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }
        validatePhoto(file);

        try {
            Path uploadPath = imageDirectory;

            if (!Files.exists(uploadPath)) {
                Files.createDirectories(uploadPath);
            }

            String fileName = new Date().getTime() + "_" + file.getOriginalFilename();
            try (InputStream inputStream = file.getInputStream()) {
                Files.copy(inputStream, uploadPath.resolve(fileName), StandardCopyOption.REPLACE_EXISTING);
            }

            return fileName;
        } catch (Exception ex) {
            throw new RuntimeException("Failed to upload file: " + ex.getMessage());
        }
    }

    private void deleteImageFile(String fileName) {
        if (fileName != null && !fileName.isEmpty()) {
            try {
                Path filePath = imageDirectory.resolve(fileName);
                Files.deleteIfExists(filePath);
            } catch (Exception ex) {
                System.out.println("Error deleting file: " + ex.getMessage());
            }
        }
    }

    private Client mapToEntity(ClientDto clientDto) {
        Client client = new Client();
        client.setFullName(clientDto.getFullName());
        client.setContactNumber(PhoneNumbers.format(clientDto.getContactNumber()));
        client.setEmail(blankToNull(clientDto.getEmail()));
        client.setAddress(blankToNull(clientDto.getAddress()));
        return client;
    }

    private void updateEntity(Client client, ClientDto clientDto) {
        client.setFullName(clientDto.getFullName());
        client.setContactNumber(PhoneNumbers.format(clientDto.getContactNumber()));
        client.setEmail(blankToNull(clientDto.getEmail()));
        client.setAddress(blankToNull(clientDto.getAddress()));
    }

    /** Email and address are optional (batch 4); a blank field is stored as null, not "". */
    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
