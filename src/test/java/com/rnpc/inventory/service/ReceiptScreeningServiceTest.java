package com.rnpc.inventory.service;

import com.rnpc.inventory.dto.AppointmentDto;
import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.repository.AppointmentRepository;
import com.rnpc.inventory.repository.OrderRepository;
import com.rnpc.inventory.util.ImageUploadValidator.InvalidPhotoException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The services screen a receipt before saving, writing or deleting anything - the net under the
 * controllers, which also screen it earlier on the create paths. A rejected receipt writes no file,
 * saves nothing and leaves an earlier receipt in place; a valid PNG or JPEG goes through.
 */
class ReceiptScreeningServiceTest {

    private static final Path IMAGES = Paths.get("public/images");

    private final OrderRepository orderRepo = mock(OrderRepository.class);
    private final AppointmentRepository appointmentRepo = mock(AppointmentRepository.class);
    private final OrderService orders = new OrderService(orderRepo, mock(CpuPartsService.class),
            mock(GpuPartsService.class), mock(MotherboardPartsService.class), mock(RamPartsService.class),
            mock(StoragePartsService.class), mock(PsuPartsService.class), mock(CasePartsService.class),
            mock(CoolerPartsService.class));
    private final AppointmentService appointments = new AppointmentService(appointmentRepo, mock(RepairRecordService.class));

    private static MockMultipartFile textRenamedJpg() {
        return new MockMultipartFile("receiptFile", "receipt.jpg", "image/jpeg", "plain text".getBytes());
    }

    private static MockMultipartFile image(String format) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), format, bytes);
        return new MockMultipartFile("receiptFile", "receipt." + format, "image/" + format, bytes.toByteArray());
    }

    private static Set<String> storedFiles() throws IOException {
        if (!Files.isDirectory(IMAGES)) {
            return Set.of();
        }
        try (Stream<Path> files = Files.list(IMAGES)) {
            return files.map(f -> f.getFileName().toString()).collect(Collectors.toSet());
        }
    }

    /** A stand-in for an earlier receipt, so a wrongful delete would show. */
    private static String earlierReceipt() throws IOException {
        Files.createDirectories(IMAGES);
        String name = "receipt-screening-test-" + System.nanoTime() + ".png";
        Files.write(IMAGES.resolve(name), new byte[]{1});
        return name;
    }

    private Order orderWithReceipt(String receipt) {
        Order order = new Order();
        order.setOrderId(40L);
        order.setReceiptFileName(receipt);
        when(orderRepo.findById(40L)).thenReturn(Optional.of(order));
        return order;
    }

    private Appointment appointmentWithReceipt(String receipt) {
        Appointment appointment = new Appointment();
        appointment.setAppointmentId(50L);
        appointment.setReceiptFileName(receipt);
        when(appointmentRepo.findById(50L)).thenReturn(Optional.of(appointment));
        return appointment;
    }

    // ---- rejected: nothing written, saved or deleted -------------------------------------------------

    @Test
    void aRejectedReceiptOnANewOrderWritesNothingAndSavesNothing() throws IOException {
        Set<String> before = storedFiles();

        assertThrows(InvalidPhotoException.class,
                () -> orders.createOrder(null, null, null, null, null, null, textRenamedJpg()));

        assertEquals(before, storedFiles());
        verify(orderRepo, never()).save(any());
    }

    @Test
    void aRejectedReceiptOnANewAppointmentWritesNothingAndSavesNothing() throws IOException {
        Set<String> before = storedFiles();
        AppointmentDto dto = new AppointmentDto();
        dto.setReceiptFile(textRenamedJpg());

        assertThrows(InvalidPhotoException.class, () -> appointments.createAppointment(null, dto));

        assertEquals(before, storedFiles());
        verify(appointmentRepo, never()).save(any());
    }

    @Test
    void aRejectedReplacementKeepsTheEarlierOrderReceipt() throws IOException {
        String earlier = earlierReceipt();
        try {
            Order order = orderWithReceipt(earlier);
            Set<String> before = storedFiles();

            assertThrows(InvalidPhotoException.class, () -> orders.updateReceipt(40L, textRenamedJpg()));

            assertEquals(earlier, order.getReceiptFileName());
            assertTrue(Files.exists(IMAGES.resolve(earlier)), "the earlier receipt file is still there");
            assertEquals(before, storedFiles());
            verify(orderRepo, never()).save(any());
        } finally {
            Files.deleteIfExists(IMAGES.resolve(earlier));
        }
    }

    @Test
    void aRejectedReplacementKeepsTheEarlierAppointmentReceipt() throws IOException {
        String earlier = earlierReceipt();
        try {
            Appointment appointment = appointmentWithReceipt(earlier);
            Set<String> before = storedFiles();

            assertThrows(InvalidPhotoException.class, () -> appointments.updateReceipt(50L, textRenamedJpg()));

            assertEquals(earlier, appointment.getReceiptFileName());
            assertTrue(Files.exists(IMAGES.resolve(earlier)), "the earlier receipt file is still there");
            assertEquals(before, storedFiles());
            verify(appointmentRepo, never()).save(any());
        } finally {
            Files.deleteIfExists(IMAGES.resolve(earlier));
        }
    }

    // ---- accepted: a real PNG or JPEG goes through (the file written is removed again) ---------------

    @Test
    void aValidPngAndJpegReplaceAnOrderReceipt() throws IOException {
        for (String format : new String[]{"png", "jpg"}) {
            String earlier = earlierReceipt();
            Order order = orderWithReceipt(earlier);
            String written = null;
            try {
                orders.updateReceipt(40L, image(format));
                written = order.getReceiptFileName();

                assertNotEquals(earlier, written);
                assertTrue(Files.exists(IMAGES.resolve(written)));
                assertTrue(Files.notExists(IMAGES.resolve(earlier)), "the receipt it replaces is removed");
            } finally {
                Files.deleteIfExists(IMAGES.resolve(earlier));
                if (written != null) {
                    Files.deleteIfExists(IMAGES.resolve(written));
                }
            }
        }
    }

    @Test
    void aValidPngAndJpegReplaceAnAppointmentReceipt() throws IOException {
        for (String format : new String[]{"png", "jpg"}) {
            String earlier = earlierReceipt();
            Appointment appointment = appointmentWithReceipt(earlier);
            String written = null;
            try {
                appointments.updateReceipt(50L, image(format));
                written = appointment.getReceiptFileName();

                assertNotEquals(earlier, written);
                assertTrue(Files.exists(IMAGES.resolve(written)));
                assertTrue(Files.notExists(IMAGES.resolve(earlier)), "the receipt it replaces is removed");
            } finally {
                Files.deleteIfExists(IMAGES.resolve(earlier));
                if (written != null) {
                    Files.deleteIfExists(IMAGES.resolve(written));
                }
            }
        }
    }

    @Test
    void anEmptyUploadIsStillIgnoredAndKeepsTheEarlierReceipt() throws IOException {
        Order order = orderWithReceipt("kept.png");

        orders.updateReceipt(40L, new MockMultipartFile("receiptFile", new byte[0]));

        assertEquals("kept.png", order.getReceiptFileName());
        verify(orderRepo, never()).save(any());
    }
}
