package com.rnpc.inventory.templates;

import com.rnpc.inventory.controller.OrderController;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.UserService;
import com.rnpc.inventory.util.RecordAccess;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * /order/{id} on the shared layout: the real OrderController behind a real ThymeleafViewResolver,
 * with mocked services. No Spring context, no database, and no JavaScript runs.
 */
class OrderPageTest {

    private final OrderService orderService = mock(OrderService.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final MockMvc mvc;

    private final Authentication admin = new UsernamePasswordAuthenticationToken(
            "admin@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    private final Authentication owner = new UsernamePasswordAuthenticationToken(
            "owner@example.com", "n/a", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));

    OrderPageTest() {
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
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(orderService, mock(ClientService.class),
                mock(UserService.class), notifications, org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class))).setViewResolvers(views).build();

        User user = new User();
        user.setUsername("owner@example.com");
        Client client = new Client();
        client.setUser(user);
        client.setFullName("Sample Person");
        client.setContactNumber("0917 234 5678");
        Order order = new Order();
        order.setOrderId(7L);
        order.setOrderNumber("ORD-00007");
        order.setClient(client);
        order.setStatus(Order.OrderStatus.AWAITING_PAYMENT);
        order.setPaymentMethod(Order.PaymentMethod.BPI);
        order.setReferenceNumber("REF-7");
        order.setTotalAmount(8760.0);
        order.setCreatedAt(new Date());
        when(orderService.getOrderById(7L)).thenReturn(order);
    }

    private String render(String path, Authentication who) throws Exception {
        MockHttpSession session = new MockHttpSession();
        var request = get(path).session(session)
                .flashAttr("navIsAdmin", who == admin).flashAttr("navAuthenticated", who != null);
        if (who != null) {
            request.principal(who);
        } else {
            RecordAccess.rememberPlacedOrder(session, 7L);
        }
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static int count(String html, String part) {
        Matcher m = Pattern.compile(Pattern.quote(part)).matcher(html);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static void assertOrderPageOnSharedLayout(String html) {
        assertTrue(html.contains("<meta name=\"viewport\""));
        assertTrue(html.contains("id=\"sidebar\""));
        assertTrue(html.contains("id=\"sidebarToggle\""));
        assertEquals(1, count(html, "id=\"notifDetailModal\""));
        assertEquals(1, count(html, "bootstrap.bundle.min.js"));
        assertEquals(1, count(html, "bootstrap.min.css"));
        assertEquals(1, count(html, "src=\"/js/upload-limit.js\""));
        assertFalse(html.contains("demo.css"));
        assertFalse(html.contains("content-wrapper"));

        assertTrue(html.contains(">Order Placed</h1>"));
        assertTrue(html.contains("href=\"/order\" class=\"btn btn-outline-secondary btn-sm\">Go to Orders</a>"));
        assertTrue(html.contains("ORD-00007"));
        // "Request Receipt" is this page's own script; the shared layout has none.
        assertEquals(1, count(html, "id=\"requestReceiptSentModal\""));
        assertEquals(1, count(html, "closest('.request-receipt-btn')"));
    }

    @Test
    void theOwnerGetsTheirBellAndTheReceiptUpload() throws Exception {
        when(notifications.getUnreadCountForUser("owner@example.com")).thenReturn(3L);

        String html = render("/order/7", owner);

        assertOrderPageOnSharedLayout(html);
        assertTrue(html.contains("class=\"bell-count\">3<"));
        assertTrue(html.contains(">Customer<"));
        assertEquals(1, count(html, "id=\"uploadReceiptModal\""));
        assertEquals(0, count(html, "id=\"markPaidModal\""));
    }

    @Test
    void anAdminGetsTheShopsBellAndMarkAsPaid() throws Exception {
        when(notifications.getUnreadCountForAdmin()).thenReturn(5L);

        String html = render("/order/7", admin);

        assertOrderPageOnSharedLayout(html);
        assertTrue(html.contains("class=\"bell-count\">5<"));
        assertTrue(html.contains(">Admin<"));
        assertEquals(1, count(html, "id=\"markPaidModal\""));
        assertEquals(0, count(html, "id=\"uploadReceiptModal\""));
    }

    @Test
    void theGuestWhoPlacedItGetsThePageWithNoUserMenu() throws Exception {
        String html = render("/order/7", null);

        assertOrderPageOnSharedLayout(html);
        assertFalse(html.contains("class=\"user-menu\""));
        assertEquals(0, count(html, "id=\"uploadReceiptModal\""));
        assertEquals(0, count(html, "id=\"markPaidModal\""));
        verifyNoInteractions(notifications);
    }

    @Test
    void thePopupGetsTheCardAlone() throws Exception {
        String html = render("/order/7/modal", owner);

        assertTrue(html.trim().startsWith("<div class=\"card\">"));
        assertTrue(html.contains("ORD-00007"));
        assertFalse(html.contains("id=\"sidebar\""));
        assertFalse(html.contains("<script"));
    }
}
