package com.rnpc.inventory.service;

import com.rnpc.inventory.dto.AppointmentDto;
import com.rnpc.inventory.dto.CalendarDay;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.TypedContact;
import com.rnpc.inventory.repository.AppointmentRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.rnpc.inventory.util.ImageUploadValidator;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class AppointmentService {

    // Where uploads are written and deleted. On a host whose disk is wiped on redeploy, point this at
    // a volume (APP_UPLOADDIRECTORY); StoredFiles still reads the files committed in public/images.
    @Value("${app.upload-directory:public/images}")
    private String uploadDirectory = "public/images";

    private final AppointmentRepository repo;
    private final RepairRecordService repairs;

    @Autowired
    public AppointmentService(AppointmentRepository repo, RepairRecordService repairs) {
        this.repo = repo;
        this.repairs = repairs;
    }

    public List<Appointment> getAllAppointments() {
        return repo.findAll(Sort.by(Sort.Direction.DESC, "appointmentId"));
    }

    public Appointment getAppointmentById(Long id) {
        return repo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Invalid appointment Id: " + id));
    }

    public Appointment createAppointment(Client client, AppointmentDto dto) {
        screenReceipt(dto.getReceiptFile());
        Appointment appointment = new Appointment();
        appointment.setClient(client);
        appointment.setTypedContact(TypedContact.of(dto.getFullName(), dto.getContactNumber(),
                dto.getEmail(), dto.getAddress()));
        appointment.setDeviceType(dto.getDeviceType());
        appointment.setServiceType(dto.getServiceType());
        appointment.setDeviceCategory(dto.getDeviceCategory());
        appointment.setItemDescription(dto.getItemDescription());
        appointment.setHistory(dto.getHistory());
        appointment.setPreferredDate(dto.getPreferredDate());
        appointment.setPreferredTime(dto.getPreferredTime());
        appointment.setIssueDescription(dto.getIssueDescription());
        appointment.setPaymentMethod(com.rnpc.inventory.entity.Order.PaymentMethod.valueOf(dto.getPaymentMethod()));
        appointment.setReferenceNumber(dto.getReferenceNumber());
        appointment.setReceiptFileName(handleFileUpload(dto.getReceiptFile()));
        appointment.setStatus(Appointment.Status.PENDING);
        appointment.setCreatedAt(new Date());
        return repo.save(appointment);
    }

    // The customer's own follow-up upload if they skipped the receipt when booking (or an admin
    // asks for one to verify the reference number) - mirrors OrderService.updateReceipt.
    public void updateReceipt(Long id, MultipartFile receiptFile) {
        if (receiptFile == null || receiptFile.isEmpty()) {
            return;
        }
        screenReceipt(receiptFile);
        Appointment appointment = getAppointmentById(id);
        deleteImageFile(appointment.getReceiptFileName());
        appointment.setReceiptFileName(handleFileUpload(receiptFile));
        repo.save(appointment);
    }

    // A receipt is screened like a client or repair photo (ImageUploadValidator: 5 MB, PNG or JPEG by
    // its bytes, 16 million pixels) before anything is saved, written or deleted. No receipt at all
    // (null or empty) is not an error - it is optional. Throws InvalidPhotoException.
    private void screenReceipt(MultipartFile file) {
        if (file != null && !file.isEmpty()) {
            ImageUploadValidator.validate(file);
        }
    }

    private void deleteImageFile(String fileName) {
        if (fileName != null && !fileName.isEmpty()) {
            try {
                Files.deleteIfExists(Paths.get(uploadDirectory, fileName));
            } catch (Exception ex) {
                System.out.println("Error deleting file: " + ex.getMessage());
            }
        }
    }

    private String handleFileUpload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }

        try {
            Path uploadPath = Paths.get(uploadDirectory);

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

    // Confirming an appointment that has a reservation payment attached also stands in for
    // validating that payment (there's no separate "Mark Paid" step for appointments the way
    // there is for orders) - so it gets the same verifiedByEmployeeId/verifiedAt attribution.
    // Returns false, changing nothing, for an EXPIRED appointment: it is only ever revived by an admin
    // reschedule, never by a stale Confirm button. The caller must not announce a confirmation then.
    public boolean confirmAppointment(Long id, String verifiedByEmployeeId) {
        Appointment appointment = getAppointmentById(id);
        if (appointment.getStatus() == Appointment.Status.EXPIRED) {
            return false;
        }
        appointment.setStatus(Appointment.Status.CONFIRMED);
        if (appointment.getPaymentMethod() != null) {
            appointment.setVerifiedByEmployeeId(verifiedByEmployeeId);
            appointment.setVerifiedAt(new Date());
        }
        repo.save(appointment);
        return true;
    }

    // Returns false, changing nothing, for an EXPIRED appointment (its fee is already kept, and the
    // refund must not be recalculated). The caller must not announce a cancellation then.
    @Transactional
    public boolean cancelAppointment(Long id) {
        Appointment appointment = getAppointmentById(id);
        if (appointment.getStatus() == Appointment.Status.EXPIRED) {
            return false;
        }
        applyCancellation(appointment);
        repo.save(appointment);
        return true;
    }

    public List<Appointment> getAppointmentsForUser(String username) {
        return repo.findByClient_User_UsernameOrderByPreferredDateDescPreferredTimeDesc(username);
    }

    // Customer-triggered cancel: only allowed on an appointment their own account is linked to,
    // and only outside the 12-hour cutoff (see Appointment.isCancellableByCustomer) - anything
    // else is silently ignored rather than erroring, matching how the rest of this app handles
    // an ineligible action (the button simply isn't shown for it in the template either).
    @Transactional
    public void cancelAppointmentAsCustomer(Long id, String username) {
        Appointment appointment = getAppointmentById(id);
        boolean owns = appointment.getClient().getUser() != null
                && username.equals(appointment.getClient().getUser().getUsername());
        if (owns && appointment.isCancellableByCustomer()) {
            applyCancellation(appointment);
            repo.save(appointment);
        }
    }

    // Sets CANCELLED and, if a reservation payment was ever attached, decides refund eligibility.
    // Once the shop has confirmed a slot it's committed the resources for it, so a CONFIRMED
    // appointment is never refundable regardless of how far out it still is. A PENDING appointment
    // (never confirmed) still follows the 5-hour timer: more than 5 hours out -> PENDING (owed a
    // manual refund - see markRefunded); 5 hours or less -> NOT_REFUNDABLE.
    // The repair the booking created is closed with it (only if still PENDING - see
    // RepairRecordService.closeForAppointment), in the same transaction as the cancellation.
    private void applyCancellation(Appointment appointment) {
        boolean hadPayment = appointment.getPaymentMethod() != null;
        boolean refundEligible = appointment.getStatus() != Appointment.Status.CONFIRMED
                && appointment.isRefundEligibleNow();
        appointment.setStatus(Appointment.Status.CANCELLED);
        // The refund is decided once, the first time a paid booking is cancelled. Any decision already made
        // stands: a fee kept at expiry (a revived booking) is never turned back into one that is owed, an
        // owed refund is not recalculated, and a REFUNDED one never goes back to owed. That is also why a
        // repeated cancel of the same booking changes nothing about its refund.
        if (hadPayment && (appointment.getRefundStatus() == null
                || appointment.getRefundStatus() == Appointment.RefundStatus.NOT_APPLICABLE)) {
            appointment.setRefundStatus(refundEligible
                    ? Appointment.RefundStatus.PENDING
                    : Appointment.RefundStatus.NOT_REFUNDABLE);
        }
        repairs.closeForAppointment(appointment);
    }

    // How a reschedule ended: DONE, or the one reason it was refused, in words the person can act on. The
    // controller shows the message; nothing is changed or saved for anything but DONE.
    public enum RescheduleResult {
        DONE(null),
        NOT_YOURS("You can only reschedule your own appointments."),
        CANCELLED("That appointment was cancelled, so it can't be rescheduled."),
        EXPIRED("That appointment was missed. Message the shop and we'll rebook it for you."),
        TOO_CLOSE("You can only reschedule an appointment more than 12 hours before its time. "
                + "Message the shop to change it."),
        DATE_PASSED("The new date has already passed. Choose today or a later date."),
        TIME_PASSED("That time has already passed today. Choose a later time, or a later date.");

        private final String message;

        RescheduleResult(String message) {
            this.message = message;
        }

        public boolean isDone() {
            return this == DONE;
        }

        public String getMessage() {
            return message;
        }
    }

    // The new slot must still be ahead of us: an earlier date is refused, and so is today with a time that
    // has already gone. DONE means the slot is acceptable.
    private static RescheduleResult checkNewSlot(LocalDate newDate, LocalTime newTime) {
        LocalDateTime now = LocalDateTime.now();
        if (newDate.isBefore(now.toLocalDate())) {
            return RescheduleResult.DATE_PASSED;
        }
        if (!LocalDateTime.of(newDate, newTime).isAfter(now)) {
            return RescheduleResult.TIME_PASSED;
        }
        return RescheduleResult.DONE;
    }

    // Moves the booking to its new slot and back to PENDING (payment and refund status carry over as they
    // are), and the repair it created follows - including reopening the one the expiry closed when an admin
    // revives an EXPIRED booking (see RepairRecordService.followRescheduledSlot).
    private void moveToNewSlot(Appointment appointment, LocalDate newDate, LocalTime newTime) {
        boolean revived = appointment.getStatus() == Appointment.Status.EXPIRED;
        appointment.setPreferredDate(newDate);
        appointment.setPreferredTime(newTime);
        appointment.setStatus(Appointment.Status.PENDING);
        repo.save(appointment);
        repairs.followRescheduledSlot(appointment, revived);
    }

    // A customer picking a new date/time for their own appointment - only allowed under the same
    // conditions as a self-cancel (owns it, not already cancelled, still outside the 12h cutoff),
    // since rescheduling is really "cancel this slot, ask for a different one" from the shop's side.
    // Sends it back to PENDING so an admin re-confirms the new slot; any reservation payment already
    // made carries over untouched. Anything else is refused with the reason, and changes nothing.
    @Transactional
    public RescheduleResult rescheduleAsCustomer(Long id, String username, LocalDate newDate, LocalTime newTime) {
        Appointment appointment = getAppointmentById(id);
        boolean owns = appointment.getClient().getUser() != null
                && username.equals(appointment.getClient().getUser().getUsername());
        if (!owns) {
            return RescheduleResult.NOT_YOURS;
        }
        if (appointment.getStatus() == Appointment.Status.CANCELLED) {
            return RescheduleResult.CANCELLED;
        }
        // Only the shop rebooks a customer who missed their slot.
        if (appointment.getStatus() == Appointment.Status.EXPIRED) {
            return RescheduleResult.EXPIRED;
        }
        if (!appointment.isCancellableByCustomer()) {
            return RescheduleResult.TOO_CLOSE;
        }
        RescheduleResult slot = checkNewSlot(newDate, newTime);
        if (!slot.isDone()) {
            return slot;
        }
        moveToNewSlot(appointment, newDate, newTime);
        return RescheduleResult.DONE;
    }

    // Admin-triggered reschedule: no ownership check and no 12h cutoff (see rescheduleAsCustomer) -
    // an admin has full rights to move any non-cancelled appointment to a new slot. Also sends it
    // back to PENDING so the change is visible as needing a fresh confirmation, same as the
    // customer path. An EXPIRED appointment is allowed on purpose: that is how the shop rebooks a
    // customer who missed their slot, and its payment details and refund status carry over untouched.
    @Transactional
    public RescheduleResult rescheduleAsAdmin(Long id, LocalDate newDate, LocalTime newTime) {
        Appointment appointment = getAppointmentById(id);
        if (appointment.getStatus() == Appointment.Status.CANCELLED) {
            return RescheduleResult.CANCELLED;
        }
        RescheduleResult slot = checkNewSlot(newDate, newTime);
        if (!slot.isDone()) {
            return slot;
        }
        moveToNewSlot(appointment, newDate, newTime);
        return RescheduleResult.DONE;
    }

    public void markRefunded(Long id, String refundedByEmployeeId) {
        Appointment appointment = getAppointmentById(id);
        appointment.setRefundStatus(Appointment.RefundStatus.REFUNDED);
        appointment.setRefundedByEmployeeId(refundedByEmployeeId);
        appointment.setRefundedAt(new Date());
        repo.save(appointment);
    }

    // Builds a full 6x7 month grid (Sun-Sat), borrowing leading/trailing days from the adjacent
    // months so every row is complete - the mock-up calendar renders this directly, one cell per
    // day, so it never has to special-case a short first/last week.
    public List<CalendarDay> getMonthGrid(int year, int month) {
        YearMonth yearMonth = YearMonth.of(year, month);
        LocalDate firstOfMonth = yearMonth.atDay(1);
        LocalDate lastOfMonth = yearMonth.atEndOfMonth();

        LocalDate gridStart = firstOfMonth.minusDays(firstOfMonth.getDayOfWeek() == DayOfWeek.SUNDAY
                ? 0 : firstOfMonth.getDayOfWeek().getValue());
        LocalDate gridEnd = gridStart.plusDays(41); // 6 weeks - 1 day

        Map<LocalDate, List<Appointment>> byDate = repo
                .findByPreferredDateBetweenOrderByPreferredDateAscPreferredTimeAsc(gridStart, gridEnd)
                .stream()
                .collect(Collectors.groupingBy(Appointment::getPreferredDate));

        LocalDate today = LocalDate.now();
        List<CalendarDay> days = new ArrayList<>();
        for (LocalDate date = gridStart; !date.isAfter(gridEnd); date = date.plusDays(1)) {
            boolean inMonth = !date.isBefore(firstOfMonth) && !date.isAfter(lastOfMonth);
            days.add(new CalendarDay(date, inMonth, date.equals(today),
                    byDate.getOrDefault(date, List.of())));
        }
        return days;
    }
}
