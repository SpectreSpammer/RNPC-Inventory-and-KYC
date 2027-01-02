package com.rnpc.inventory.files;

import com.rnpc.inventory.entity.Appointment;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.RepairRecord;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.AppointmentService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.RepairRecordService;
import com.rnpc.inventory.util.RecordAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Who may load which uploaded file (batch S1). Real FileController and StoredFiles over a temp
 * folder, mocked services, and a mocked allow-list (PublicImagesTest covers it). No Spring context,
 * no database, nothing under the real public/images.
 */
class FileControllerTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1, 2, 3, 4, 5};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 9, 9, 9, 9, 9, 9, 9, 9, 9};

    @TempDir
    Path folder;

    private final PublicImages publicImages = mock(PublicImages.class);
    private final ClientService clients = mock(ClientService.class);
    private final RepairRecordService repairs = mock(RepairRecordService.class);
    private final OrderService orders = mock(OrderService.class);
    private final AppointmentService appointments = mock(AppointmentService.class);
    private MockMvc mvc;

    private final Authentication admin = signedIn("shop@example.com", "ROLE_ADMIN");
    private final Authentication nami = signedIn("nami@example.com", "ROLE_CUSTOMER");
    private final Authentication other = signedIn("robin@example.com", "ROLE_CUSTOMER");

    private static Authentication signedIn(String username, String role) {
        return new UsernamePasswordAuthenticationToken(username, "n/a", List.of(new SimpleGrantedAuthority(role)));
    }

    @BeforeEach
    void setUp() throws IOException {
        mvc = MockMvcBuilders.standaloneSetup(new FileController(publicImages, new StoredFiles(folder.toString(), false),
                clients, repairs, orders, appointments)).build();

        Files.write(folder.resolve("id.png"), PNG);
        Files.write(folder.resolve("repair.jpg"), JPEG);
        Files.write(folder.resolve("order receipt.png"), PNG);
        Files.write(folder.resolve("appt.png"), PNG);
        Files.write(folder.resolve("part.png"), PNG);
        Files.writeString(folder.resolve("receipt.html"), "<script>alert(1)</script>", StandardCharsets.UTF_8);

        User account = new User();
        account.setUsername("nami@example.com");
        Client client = new Client();
        client.setClientId(12L);
        client.setUser(account);
        client.setImageFileName("id.png");
        when(clients.getClientById(12L)).thenReturn(client);
        when(clients.getClientById(99L)).thenThrow(new IllegalArgumentException("Invalid client Id: 99"));

        RepairRecord repair = new RepairRecord();
        repair.setClient(client);
        repair.setImageFileName("repair.jpg");
        when(repairs.getRepairRecordById(5L)).thenReturn(repair);
        when(repairs.getRepairRecordById(99L)).thenThrow(new IllegalArgumentException("x"));

        Order order = new Order();
        order.setOrderId(40L);
        order.setClient(client);
        order.setReceiptFileName("order receipt.png");
        when(orders.getOrderById(40L)).thenReturn(order);
        when(orders.getOrderById(99L)).thenThrow(new IllegalArgumentException("x"));

        Appointment appointment = new Appointment();
        appointment.setAppointmentId(50L);
        appointment.setClient(client);
        appointment.setReceiptFileName("appt.png");
        when(appointments.getAppointmentById(50L)).thenReturn(appointment);
        when(appointments.getAppointmentById(99L)).thenThrow(new IllegalArgumentException("x"));
    }

    private static final String[] PRIVATE_URLS = {"/files/client/12/photo", "/files/repair/5/photo",
            "/files/order/40/receipt", "/files/appointment/50/receipt"};

    private int statusOf(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private void assertRefused(MockHttpServletRequestBuilder request, String what) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(404, response.getStatus(), what);
        assertEquals(0, response.getContentAsByteArray().length, what + " must send no bytes");
    }

    // ---- Signed out -------------------------------------------------------------------------------

    @Test
    void signedOutGetsNoPrivateFile() throws Exception {
        for (String url : PRIVATE_URLS) {
            assertRefused(get(url), url);
        }
    }

    // ---- Customers --------------------------------------------------------------------------------

    @Test
    void theOwnerGetsTheirRepairPhotoAndReceipts() throws Exception {
        var photo = mvc.perform(get("/files/repair/5/photo").principal(nami)).andReturn().getResponse();
        assertEquals(200, photo.getStatus());
        assertEquals("image/jpeg", photo.getContentType());
        assertArrayEquals(JPEG, photo.getContentAsByteArray());

        var receipt = mvc.perform(get("/files/order/40/receipt").principal(nami)).andReturn().getResponse();
        assertEquals(200, receipt.getStatus());
        assertEquals("image/png", receipt.getContentType());
        assertArrayEquals(PNG, receipt.getContentAsByteArray());

        assertEquals(200, statusOf(get("/files/appointment/50/receipt").principal(nami)));
    }

    @Test
    void theOwnerDoesNotGetTheClientPhotoWhichIsForAdminsOnly() throws Exception {
        assertRefused(get("/files/client/12/photo").principal(nami), "client photo to its own customer");
    }

    @Test
    void anotherCustomerGets404ForEveryPrivateFile() throws Exception {
        for (String url : PRIVATE_URLS) {
            assertRefused(get(url).principal(other), url);
        }
    }

    @Test
    void theOwnerCannotSeeThePhotoOfARepairThatIsStillHiddenFromThem() throws Exception {
        // appointment-sourced and not yet confirmed: hidden from Repair History, so no photo either
        Appointment pending = new Appointment();
        pending.setStatus(Appointment.Status.PENDING);
        repairs.getRepairRecordById(5L).setAppointment(pending);

        assertRefused(get("/files/repair/5/photo").principal(nami), "hidden repair photo");
        assertEquals(200, statusOf(get("/files/repair/5/photo").principal(admin)));
    }

    @Test
    void aSessionThatJustPlacedTheOrderGetsItsReceiptSignedOutButNothingElse() throws Exception {
        MockHttpSession session = new MockHttpSession();
        RecordAccess.rememberPlacedOrder(session, 40L);
        RecordAccess.rememberPlacedAppointment(session, 50L);

        assertEquals(200, statusOf(get("/files/order/40/receipt").session(session)));
        assertEquals(200, statusOf(get("/files/appointment/50/receipt").session(session)));
        assertRefused(get("/files/client/12/photo").session(session), "client photo");
        assertRefused(get("/files/repair/5/photo").session(session), "repair photo");
        assertRefused(get("/files/order/40/receipt").session(new MockHttpSession()), "another session");
    }

    // ---- Admin ------------------------------------------------------------------------------------

    @Test
    void anAdminGetsEveryPrivateFileUncachedBySharedCaches() throws Exception {
        for (String url : PRIVATE_URLS) {
            var response = mvc.perform(get(url).principal(admin)).andReturn().getResponse();
            assertEquals(200, response.getStatus(), url);
            assertEquals("private, no-store", response.getHeader("Cache-Control"), url);
            assertEquals("nosniff", response.getHeader("X-Content-Type-Options"), url);
        }
    }

    // ---- Unknown and unsafe -----------------------------------------------------------------------

    @Test
    void unknownRecordsAndMissingFilesAre404() throws Exception {
        for (String url : new String[]{"/files/client/99/photo", "/files/repair/99/photo",
                "/files/order/99/receipt", "/files/appointment/99/receipt", "/files/order/abc/receipt"}) {
            assertRefused(get(url).principal(admin), url);
        }
        Files.delete(folder.resolve("id.png"));
        assertRefused(get("/files/client/12/photo").principal(admin), "record whose file is gone");
    }

    @Test
    void aReceiptThatIsNotAPictureIsDownloadedNotRendered() throws Exception {
        orders.getOrderById(40L).setReceiptFileName("receipt.html");

        var response = mvc.perform(get("/files/order/40/receipt").principal(admin)).andReturn().getResponse();

        assertEquals("application/octet-stream", response.getContentType());
        assertTrue(response.getHeader("Content-Disposition").startsWith("attachment"),
                response.getHeader("Content-Disposition"));
    }

    @Test
    void aStoredNameCannotReachOutsideTheFolder() throws Exception {
        Files.write(folder.resolveSibling("outside-" + folder.getFileName() + ".png"), PNG);
        orders.getOrderById(40L).setReceiptFileName("../outside-" + folder.getFileName() + ".png");

        assertRefused(get("/files/order/40/receipt").principal(admin), "traversal");
        Files.delete(folder.resolveSibling("outside-" + folder.getFileName() + ".png"));
    }

    // ---- Public images ----------------------------------------------------------------------------

    @Test
    void aPartPhotoIsStillPublic() throws Exception {
        when(publicImages.isPublic("part.png")).thenReturn(true);

        var response = mvc.perform(get("/images/part.png")).andReturn().getResponse();

        assertEquals(200, response.getStatus());
        assertEquals("image/png", response.getContentType());
        assertArrayEquals(PNG, response.getContentAsByteArray());
    }

    @Test
    void aNameThatIsNotOnTheAllowListIs404EvenThoughTheFileExists() throws Exception {
        for (String name : new String[]{"id.png", "repair.jpg", "appt.png"}) {
            assertRefused(get("/images/{name}", name).principal(admin), name);
        }
        assertRefused(get("/images/{name}", "no-such-file.png"), "unknown name");
    }
}
