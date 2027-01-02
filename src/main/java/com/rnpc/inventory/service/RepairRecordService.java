package com.rnpc.inventory.service;

import com.rnpc.inventory.dto.AppointmentDto;
import com.rnpc.inventory.dto.RepairRecordDto;
import com.rnpc.inventory.dto.TicketDto;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.repository.ClientRepository;
import com.rnpc.inventory.repository.RepairRecordRepository;
import com.rnpc.inventory.util.ImageUploadValidator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class RepairRecordService {

    // Where uploads are written and deleted. On a host whose disk is wiped on redeploy, point this at
    // a volume (APP_UPLOADDIRECTORY); StoredFiles still reads the files committed in public/images.
    @Value("${app.upload-directory:public/images}")
    private String uploadDirectory = "public/images";
    private final RepairRecordRepository repo;
    private final ClientRepository clientRepo;

    @Autowired
    public RepairRecordService(RepairRecordRepository repo, ClientRepository clientRepo) {
        this.repo = repo;
        this.clientRepo = clientRepo;
    }

    // The admin's view of every repair: an appointment-sourced record is left out until an admin
    // confirms that appointment, except that the record of a booking that expired or was cancelled is
    // kept - see RepairRecord.isVisibleToAdmin. Also feeds the sales report and the admin dashboard.
    public List<RepairRecord> getAllRepairRecords() {
        return repo.findAll(Sort.by(Sort.Direction.DESC, "repairDate")).stream()
                .filter(RepairRecord::isVisibleToAdmin)
                .collect(Collectors.toList());
    }

    // One client's repairs as the admin sees them (the repair list filtered by client, the ticket list and
    // the customer details page) - the same admin rule as getAllRepairRecords.
    public List<RepairRecord> getRepairRecordsByClient(Long clientId) {
        return repo.findByClient_ClientIdOrderByRepairDateDesc(clientId).stream()
                .filter(RepairRecord::isVisibleToAdmin)
                .collect(Collectors.toList());
    }

    /**
     * Every repair record, hidden ones included, grouped by client id and newest first within each
     * client - ONE query for the whole Customers list, instead of a count and a list per client.
     * Deliberately unfiltered: the caller decides which are visible (RepairRecord.isVisible) and
     * still needs the full number for the delete warning.
     */
    public Map<Long, List<RepairRecord>> getRepairRecordsGroupedByClient() {
        return repo.findAll(Sort.by(Sort.Direction.DESC, "repairDate")).stream()
                .collect(Collectors.groupingBy(r -> r.getClient().getClientId()));
    }

    public long getRepairCountByClient(Long clientId) {
        return repo.countByClient_ClientId(clientId);
    }

    public RepairRecord getRepairRecordById(Long id) {
        return repo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Invalid repair record Id: " + id));
    }

    public RepairRecord saveRepairRecord(RepairRecordDto repairRecordDto) {
        validatePhoto(repairRecordDto.getImageFile());
        RepairRecord repairRecord = new RepairRecord();
        applyDto(repairRecord, repairRecordDto);
        repairRecord.setCreatedAt(new Date());
        repairRecord.setJobOrderNumber("PENDING");
        repairRecord.setImageFileName(handleFileUpload(repairRecordDto.getImageFile()));
        repairRecord = repo.save(repairRecord);

        repairRecord.setJobOrderNumber(generateJobOrderNumber(repairRecord.getRepairId()));
        return repo.save(repairRecord);
    }

    private String generateJobOrderNumber(Long repairId) {
        return String.format("JO-%05d", repairId);
    }

    public RepairRecord createFromTicket(Client client, TicketDto ticketDto, String receivedByEmployeeId) {
        RepairRecord repairRecord = new RepairRecord();
        repairRecord.setClient(client);
        repairRecord.setDeviceType(ticketDto.getDeviceType());
        repairRecord.setBrand(blankToNull(ticketDto.getBrand()));
        repairRecord.setModelName(ticketDto.getModelName());
        repairRecord.setSerialNumber(blankToNull(ticketDto.getSerialNumber()));
        repairRecord.setIssueDescription(ticketDto.getIssueDescription());
        repairRecord.setCost(ticketDto.getEstimatedCost());
        repairRecord.setRepairDate(new Date());
        repairRecord.setStatus(RepairRecord.RepairStatus.PENDING);
        repairRecord.setCreatedAt(new Date());
        repairRecord.setReceivedByEmployeeId(receivedByEmployeeId);
        repairRecord.setJobOrderNumber("PENDING");
        repairRecord = repo.save(repairRecord);

        repairRecord.setJobOrderNumber(generateJobOrderNumber(repairRecord.getRepairId()));
        return repo.save(repairRecord);
    }

    // A scheduled appointment (see AppointmentController) is the customer's own intake form for a
    // walk-in repair - it should show up in Repair History right away so admins can see it's
    // coming, with only the fields the customer actually provided. Everything else (brand, model,
    // serial number, technician, cost, fix, recommendation, final status) is filled in later by
    // an admin via the normal /repair/edit form once the device is physically received.
    public RepairRecord createFromAppointment(Client client, AppointmentDto appointmentDto, Appointment appointment) {
        RepairRecord repairRecord = new RepairRecord();
        repairRecord.setClient(client);
        repairRecord.setAppointment(appointment);
        repairRecord.setDeviceType(appointmentDto.getDeviceType());
        repairRecord.setIssueDescription(appointmentDto.getIssueDescription());
        repairRecord.setRepairDate(slotToDate(appointmentDto.getPreferredDate(), appointmentDto.getPreferredTime()));
        repairRecord.setStatus(RepairRecord.RepairStatus.PENDING);
        repairRecord.setCreatedAt(new Date());
        repairRecord.setJobOrderNumber("PENDING");
        repairRecord = repo.save(repairRecord);

        repairRecord.setJobOrderNumber(generateJobOrderNumber(repairRecord.getRepairId()));
        return repo.save(repairRecord);
    }

    // A customer's own Repair History: everything tied to a Client their account is linked to,
    // minus any appointment-sourced record whose appointment isn't CONFIRMED - never one closed because
    // its booking expired or was cancelled (see RepairRecord.isVisibleToCustomer).
    public List<RepairRecord> getRepairRecordsForUser(String username) {
        return repo.findByClient_User_UsernameOrderByRepairDateDesc(username).stream()
                .filter(RepairRecord::isVisibleToCustomer)
                .collect(Collectors.toList());
    }

    // The repair's date is the booking's slot, in the app's own zone.
    private static Date slotToDate(LocalDate date, LocalTime time) {
        return Date.from(date.atTime(time).atZone(ZoneId.systemDefault()).toInstant());
    }

    // A booking moved to a new slot (any reschedule, by the customer or an admin): the repair it created
    // follows, so its date is never left on the old slot. Only a repair that is still PENDING moves - one
    // in progress, completed or released has its own history and is left alone.
    // When the booking was EXPIRED and is being revived by an admin (revived = true), a repair that the
    // expiry closed is reopened first: CANCELLED with a cost of exactly 0 goes back to PENDING (it stays
    // hidden, because its booking is PENDING again). A cancelled repair with a cost, or one an admin has
    // since edited into any other state, is never overwritten.
    public void followRescheduledSlot(Appointment appointment, boolean revived) {
        Date slot = slotToDate(appointment.getPreferredDate(), appointment.getPreferredTime());
        for (RepairRecord repair : repo.findByAppointment_AppointmentId(appointment.getAppointmentId())) {
            if (revived && repair.getStatus() == RepairRecord.RepairStatus.CANCELLED && repair.getCost() == 0) {
                repair.setStatus(RepairRecord.RepairStatus.PENDING);
            }
            if (repair.getStatus() == RepairRecord.RepairStatus.PENDING) {
                repair.setRepairDate(slot);
                repo.save(repair);
            }
        }
    }

    // Closes the repair a booking created, because the booking ended without the visit happening (it
    // expired, or it was cancelled). Only a repair that is still PENDING is closed - one already in progress,
    // completed or released is never touched, so work in hand is not cancelled by a booking change. The
    // record is kept, not deleted: it is the audit trail, and its job order number is never reused. Returns
    // how many repairs were closed.
    public int closeForAppointment(Appointment appointment) {
        int closed = 0;
        for (RepairRecord repair : repo.findByAppointment_AppointmentId(appointment.getAppointmentId())) {
            if (repair.getStatus() == RepairRecord.RepairStatus.PENDING) {
                repair.setStatus(RepairRecord.RepairStatus.CANCELLED);
                repo.save(repair);
                closed++;
            }
        }
        return closed;
    }

    public RepairRecord updateRepairRecord(Long id, RepairRecordDto repairRecordDto) {
        // Before the record is loaded and changed: a refused photo must leave the saved repair untouched.
        validatePhoto(repairRecordDto.getImageFile());
        RepairRecord repairRecord = getRepairRecordById(id);
        applyDto(repairRecord, repairRecordDto);

        if (repairRecordDto.getImageFile() != null && !repairRecordDto.getImageFile().isEmpty()) {
            deleteImageFile(repairRecord.getImageFileName());
            repairRecord.setImageFileName(handleFileUpload(repairRecordDto.getImageFile()));
        }

        return repo.save(repairRecord);
    }

    public void removePhoto(Long id) {
        RepairRecord repairRecord = getRepairRecordById(id);
        deleteImageFile(repairRecord.getImageFileName());
        repairRecord.setImageFileName(null);
        repo.save(repairRecord);
    }

    public void deleteRepairRecord(Long id) {
        RepairRecord repairRecord = getRepairRecordById(id);
        deleteImageFile(repairRecord.getImageFileName());
        repo.delete(repairRecord);
    }

    private Client getClient(Long clientId) {
        return clientRepo.findById(clientId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid client Id: " + clientId));
    }

    private void applyDto(RepairRecord repairRecord, RepairRecordDto repairRecordDto) {
        repairRecord.setClient(getClient(repairRecordDto.getClientId()));
        repairRecord.setDeviceType(repairRecordDto.getDeviceType());
        repairRecord.setBrand(blankToNull(repairRecordDto.getBrand()));
        repairRecord.setModelName(blankToNull(repairRecordDto.getModelName()));
        repairRecord.setSerialNumber(blankToNull(repairRecordDto.getSerialNumber()));
        repairRecord.setIssueDescription(repairRecordDto.getIssueDescription());
        repairRecord.setTechnician(repairRecordDto.getTechnician());
        repairRecord.setCost(repairRecordDto.getCost());
        repairRecord.setRepairDate(repairRecordDto.getRepairDate());
        repairRecord.setWarrantyEndDate(repairRecordDto.getWarrantyEndDate());
        repairRecord.setStatus(RepairRecord.RepairStatus.valueOf(repairRecordDto.getStatus()));
        repairRecord.setRemarks(repairRecordDto.getRemarks());
        repairRecord.setFix(repairRecordDto.getFix());
        repairRecord.setRecommendation(repairRecordDto.getRecommendation());
    }

    // Optional text is stored as null, never "" - same rule ClientService applies to email and
    // address - so display code only ever has to ask "is it null" (see RepairRecord.getBrandModel).
    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    // A new upload is screened (ImageUploadValidator: 5 MB, PNG or JPEG by its bytes, 16 million
    // pixels) before anything is written; no upload at all (null or empty) is not an error. Photos
    // already stored are not re-checked.
    private void validatePhoto(MultipartFile file) {
        if (file != null && !file.isEmpty()) {
            ImageUploadValidator.validate(file);
        }
    }

    private String handleFileUpload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }

        Path target = null;
        try {
            Path uploadPath = Paths.get(uploadDirectory);

            if (!Files.exists(uploadPath)) {
                Files.createDirectories(uploadPath);
            }

            String fileName = new Date().getTime() + "_" + file.getOriginalFilename();
            target = uploadPath.resolve(fileName);
            try (InputStream inputStream = file.getInputStream()) {
                Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
            }

            return fileName;
        } catch (Exception ex) {
            // A copy that failed part-way must not leave a truncated file behind.
            if (target != null) {
                try {
                    Files.deleteIfExists(target);
                } catch (Exception ignored) {
                    // nothing more to do; the original failure is the one worth reporting
                }
            }
            throw new RuntimeException("Failed to upload file: " + ex.getMessage());
        }
    }

    private void deleteImageFile(String fileName) {
        if (fileName != null && !fileName.isEmpty()) {
            try {
                Path filePath = Paths.get(uploadDirectory, fileName);
                Files.deleteIfExists(filePath);
            } catch (Exception ex) {
                System.out.println("Error deleting file: " + ex.getMessage());
            }
        }
    }
}
