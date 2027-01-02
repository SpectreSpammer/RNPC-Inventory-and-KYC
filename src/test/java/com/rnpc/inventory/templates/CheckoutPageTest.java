package com.rnpc.inventory.templates;

import com.rnpc.inventory.controller.OrderController;
import com.rnpc.inventory.dto.BuildPartView;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * /order/review and /order/place on the shared layout: the real OrderController behind a real
 * ThymeleafViewResolver, with mocked services. No Spring context, no database. No JavaScript runs, so
 * the QR, the confirm popup, the guard on "Paid" and the upload limit are checked only in the text.
 *
 * The field list is the contract with /order/place: a field dropped or renamed here would break a
 * payment without anything on screen looking wrong.
 */
class CheckoutPageTest {

    /** Every control the form posts, in page order: name, then id where it has one. */
    private static final List<String> FIELDS = List.of(
            "cpuId", "gpuId", "motherboardId", "ramId", "storageSsdId", "storageHddId", "psuId", "caseId",
            "coolerId",
            "fullName#fullName", "contactNumber#contactNumber", "email#email", "address#address",
            "fulfilmentMethod#fmPickup", "fulfilmentMethod#fmDelivery",
            "paymentMethod#pmGcash", "paymentMethod#pmMaribank", "paymentMethod#pmBpi", "paymentMethod#pmRcbc",
            "referenceNumber#referenceNumber", "receiptFile#receiptFile");

    private final OrderService orderService = mock(OrderService.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final ClientService clients = mock(ClientService.class);
    private final MockMvc mvc;

    private final Authentication admin = new UsernamePasswordAuthenticationToken(
            "admin@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    private final Authentication customer = new UsernamePasswordAuthenticationToken(
            "customer@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));

    CheckoutPageTest() {
        ClassLoaderTemplateResolver templates = new ClassLoaderTemplateResolver();
        templates.setPrefix("templates/");
        templates.setSuffix(".html");
        templates.setTemplateMode(TemplateMode.HTML);
        templates.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(templates);
        ThymeleafViewResolver views = new ThymeleafViewResolver();
        views.setTemplateEngine(engine);
        views.setCharacterEncoding("UTF-8");
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(orderService, clients,
                mock(UserService.class), notifications, org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class))).setViewResolvers(views).build();

        LinkedHashMap<String, BuildPartView> parts = new LinkedHashMap<>();
        parts.put("CPU", new BuildPartView(3, "CPU", "Acme", "Model X", null, null, "", 8760.0, 4));
        when(orderService.resolveSelections(any())).thenReturn(parts);
    }

    private String render(MockHttpServletRequestBuilder request, Authentication who) throws Exception {
        request.flashAttr("navIsAdmin", who == admin).flashAttr("navAuthenticated", who != null);
        if (who != null) {
            request.principal(who);
        }
        return new String(mvc.perform(request).andReturn().getResponse().getContentAsByteArray(),
                StandardCharsets.UTF_8);
    }

    private String review(Authentication who) throws Exception {
        return render(post("/order/review").param("cpuId", "3"), who);
    }

    private static final String NOTICE = "<strong>Test site. Do not send money.</strong>";

    /** Also what happens when nothing says whether payments are live: warn. */
    @Test
    void unlessPaymentsAreLiveTheFormAndThePopupSayItIsATestSite() throws Exception {
        String html = review(customer);

        assertEquals(1, count(form(html), NOTICE));
        assertEquals(2, count(html, NOTICE));
        assertTrue(html.contains("id=\"qrDisplay\" hidden data-live=\"false\""));
        assertTrue(html.contains("Test site, do not pay. Method:"));
        assertFalse(html.contains("sent the payment."));
    }

    @Test
    void theLiveSiteHasNoNoticeAndTheUsualWording() throws Exception {
        String html = render(post("/order/review").param("cpuId", "3").flashAttr("paymentsLive", true), customer);

        assertEquals(0, count(html, NOTICE));
        assertTrue(html.contains("id=\"qrDisplay\" hidden data-live=\"true\""));
        assertTrue(html.contains(">Scan to Pay via</span>"));
        assertTrue(html.contains("<p>Please confirm you&#39;ve already sent the payment.</p>")
                || html.contains("<p>Please confirm you've already sent the payment.</p>"));
    }

    /** A new screen that shows the code or takes a receipt must carry the notice too. */
    @Test
    void everyScreenThatAsksForPaymentOrAReceiptCarriesTheNotice() throws Exception {
        Path root = Path.of("src/main/resources/templates");
        Map<String, Integer> screens = new TreeMap<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".html")).toList()) {
                String source = Files.readString(file);
                if (source.contains("data-qr-image") || source.contains("name=\"receiptFile\"")
                        || source.contains("*{receiptFile}\" class=\"form-control\"")) {
                    String name = root.relativize(file).toString().replace('\\', '/');
                    screens.put(name, count(source, "~{fragments/test-site :: notice}"));
                }
            }
        }
        // booking: the payment step, Review & Confirm and its popup; checkout: the form and its popup
        assertEquals(Map.of("appointments/appointmentCreate.html", 3, "appointments/appointmentView.html", 1,
                "orders/orderCheckout.html", 2, "orders/orderConfirmation.html", 1, "orders/orderIndex.html", 1),
                screens);
    }

    private static int count(String html, String part) {
        Matcher m = Pattern.compile(Pattern.quote(part)).matcher(html);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static String form(String html) {
        int start = html.indexOf("<form id=\"checkoutForm\"");
        assertTrue(start >= 0, "no checkout form");
        return html.substring(start, html.indexOf("</form>", start));
    }

    private static String attribute(String tag, String name) {
        Matcher m = Pattern.compile("\\s" + name + "=\"([^\"]*)\"").matcher(tag);
        return m.find() ? m.group(1) : null;
    }

    private static List<String> fields(String html) {
        List<String> found = new ArrayList<>();
        Matcher m = Pattern.compile("<(input|select|textarea)\\b[^>]*>").matcher(form(html));
        while (m.find()) {
            String id = attribute(m.group(), "id");
            found.add(attribute(m.group(), "name") + (id == null ? "" : "#" + id));
        }
        return found;
    }

    private static void assertCheckoutOnSharedLayout(String html) {
        assertTrue(html.contains("<meta name=\"viewport\""));
        assertTrue(html.contains("id=\"sidebar\""));
        assertTrue(html.contains("id=\"sidebarToggle\""));
        assertEquals(1, count(html, "bootstrap.bundle.min.js"));
        assertEquals(1, count(html, "src=\"/js/upload-limit.js\""));
        assertEquals(1, count(html, "src=\"/js/phone-format.js\""));
        assertEquals(1, count(html, "src=\"/js/payment-qr.js\""));
        assertFalse(html.contains("demo.css"));
        assertFalse(html.contains("history.back()"));

        assertEquals(FIELDS, fields(html));
        String form = form(html);
        assertTrue(form.startsWith("<form id=\"checkoutForm\" action=\"/order/place\" method=\"post\""));
        assertTrue(form.contains("enctype=\"multipart/form-data\""));
        assertTrue(form.contains("data-phone-format"));
        assertTrue(form.contains("data-max-mb=\"5\""));
        assertTrue(form.contains("<button type=\"submit\" class=\"btn btn-primary\">Paid</button>"));
        assertTrue(form.contains("href=\"/build\""));
        for (String id : List.of("qrDisplay", "confirmPaidModal", "confirmBankName", "confirmRefNumber",
                "confirmPaidBtn", "confirmFulfilment")) {
            assertEquals(1, count(html, "id=\"" + id + "\""), id);
        }
        assertPaidFailsClosed(html);
    }

    /**
     * "Paid" must never send the form by itself. The one thing listening for the submit holds it, sits
     * ahead of every downloaded script, and says what to do when the popup cannot be opened.
     */
    private static void assertPaidFailsClosed(String html) {
        assertTrue(form(html).contains("id=\"confirmUnavailable\" role=\"alert\" hidden>"
                + "Couldn't load the confirmation step. Refresh the page and try again.</p>"));

        int afterForm = html.indexOf("</form>", html.indexOf("<form id=\"checkoutForm\""));
        int guard = html.indexOf("form.addEventListener('submit'");
        assertTrue(guard > afterForm);
        assertTrue(guard < html.indexOf("bootstrap.bundle.min.js"));
        assertEquals(1, count(html, "form.addEventListener('submit'"));
        String held = html.substring(guard, html.indexOf("</script>", guard));
        assertTrue(held.indexOf("e.preventDefault();") < held.indexOf("window.openPaymentConfirmation();"));
        assertTrue(held.contains("unavailable.hidden = false;"));
        // No way past it: nothing returns before the form is held.
        assertFalse(held.substring(0, held.indexOf("e.preventDefault();")).contains("return"));

        // The popup script hands itself over only once the popup and its button are ready.
        assertTrue(html.indexOf("window.openPaymentConfirmation = openConfirmation;")
                > html.indexOf("getElementById('confirmPaidBtn').addEventListener"));
        assertEquals(1, count(html, "form.submit();"));
    }

    @Test
    void aSignedOutVisitorGetsTheFormWithAnEmptyBellAndNoUserMenu() throws Exception {
        String html = review(null);

        assertCheckoutOnSharedLayout(html);
        assertFalse(html.contains("class=\"user-menu\""));
        assertTrue(html.contains("Acme Model X"));
        verifyNoInteractions(notifications);
    }

    @Test
    void aCustomerGetsTheirOwnNameAndNotifications() throws Exception {
        when(notifications.getUnreadCountForUser("customer@example.com")).thenReturn(3L);

        String html = review(customer);

        assertCheckoutOnSharedLayout(html);
        assertTrue(html.contains("class=\"user-menu\""));
        assertTrue(html.contains(">Customer<"));
        assertTrue(html.contains("class=\"bell-count\">3<"));
    }

    @Test
    void anAdminGetsTheShopsNotifications() throws Exception {
        when(notifications.getUnreadCountForAdmin()).thenReturn(5L);

        String html = review(admin);

        assertCheckoutOnSharedLayout(html);
        assertTrue(html.contains(">Admin<"));
        assertTrue(html.contains("class=\"bell-count\">5<"));
    }

    @Test
    void aFormSentBackWithErrorsKeepsTheLayoutTheEntriesAndTheFields() throws Exception {
        String html = render(post("/order/place").param("cpuId", "3")
                .param("fullName", "Sample Person")
                .param("fulfilmentMethod", "DELIVERY")
                .param("paymentMethod", "BPI"), customer);

        assertCheckoutOnSharedLayout(html);
        assertTrue(html.contains("class=\"user-menu\""));
        assertTrue(html.contains("value=\"Sample Person\""));
        assertTrue(html.contains("The reference number is required!"));
        assertTrue(html.contains("The address is required for delivery orders!"));
        assertTrue(Pattern.compile("id=\"pmBpi\"[^>]*checked").matcher(html).find());
    }

    /**
     * A customer who chose Delivery and hits any validation error must get the form back still on
     * Delivery, with no order placed - otherwise the next "Paid" silently sends a Pickup order.
     */
    @Test
    void deliveryStaysChosenThroughEveryValidationError() throws Exception {
        String[][] cases = {
                {"fullName", "", "The full name is required!"},
                {"contactNumber", "abc", "Invalid contact number"},
                {"email", "nope", "Invalid email address"},
                {"address", "", "The address is required for delivery orders!"},
                {"address", "   ", "The address is required for delivery orders!"},
                {"address", "a".repeat(501), "The address cannot exceed 500 characters"},
                {"paymentMethod", "CASH", "Invalid payment method selected"},
                {"referenceNumber", "", "The reference number is required!"},
                {"receiptFile", "not a picture", "Choose a valid JPG or PNG image."},
        };
        for (String[] bad : cases) {
            Map<String, String> fields = new LinkedHashMap<>();
            fields.put("cpuId", "3");
            fields.put("fullName", "Sample Person");
            fields.put("contactNumber", "0917 234 5678");
            fields.put("email", "sample@example.com");
            fields.put("address", "1 Sample St");
            fields.put("fulfilmentMethod", "DELIVERY");
            fields.put("paymentMethod", "BPI");
            fields.put("referenceNumber", "REF-1");
            MockMultipartHttpServletRequestBuilder request = multipart("/order/place");
            if (bad[0].equals("receiptFile")) {
                request.file(new MockMultipartFile("receiptFile", "r.png", "image/png", bad[1].getBytes()));
            } else {
                fields.put(bad[0], bad[1]);
            }
            fields.forEach((name, value) -> request.param(name, value));

            String html = render(request, customer);
            String which = bad[0] + ": " + bad[2];

            assertTrue(html.contains(bad[2]), which);
            assertTrue(Pattern.compile("id=\"fmDelivery\"[^>]*checked").matcher(html).find(), which);
            assertFalse(Pattern.compile("id=\"fmPickup\"[^>]*checked").matcher(html).find(), which);
        }
        verifyNoInteractions(clients);
        verify(orderService, never()).createOrder(any(), any(), any(), any(), any(), any(), any());
    }
}
