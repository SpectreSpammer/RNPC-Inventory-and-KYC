package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.OrderRepository;
import com.rnpc.inventory.service.CasePartsService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.CoolerPartsService;
import com.rnpc.inventory.service.CpuPartsService;
import com.rnpc.inventory.service.GpuPartsService;
import com.rnpc.inventory.service.MotherboardPartsService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.PsuPartsService;
import com.rnpc.inventory.service.RamPartsService;
import com.rnpc.inventory.service.StoragePartsService;
import com.rnpc.inventory.service.UserService;
import com.rnpc.inventory.util.RecordAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Who may cancel an order: an admin, the owning customer, or the session that placed it, and nobody
 * else. The real OrderService over a mocked repository, so each test shows what happens to the
 * order's status and refund.
 */
class OrderCancelAccessTest {

    private final OrderRepository repo = mock(OrderRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final Order order = new Order();
    private MockMvc mvc;

    private final Authentication admin = signedIn("shop@example.com", "ROLE_ADMIN");
    private final Authentication owner = signedIn("nami@example.com", "ROLE_CUSTOMER");
    private final Authentication other = signedIn("robin@example.com", "ROLE_CUSTOMER");

    private static Authentication signedIn(String username, String role) {
        return new UsernamePasswordAuthenticationToken(username, "n/a", List.of(new SimpleGrantedAuthority(role)));
    }

    @BeforeEach
    void setUp() {
        User account = new User();
        account.setUsername("nami@example.com");
        Client client = new Client();
        client.setClientId(12L);
        client.setFullName("nami san");
        client.setUser(account);

        order.setOrderId(40L);
        order.setOrderNumber("ORD-00040");
        order.setClient(client);
        order.setStatus(Order.OrderStatus.AWAITING_PAYMENT);
        order.setCreatedAt(new Date());
        when(repo.findById(40L)).thenReturn(Optional.of(order));

        OrderService orders = new OrderService(repo, mock(CpuPartsService.class), mock(GpuPartsService.class),
                mock(MotherboardPartsService.class), mock(RamPartsService.class),
                mock(StoragePartsService.class), mock(PsuPartsService.class), mock(CasePartsService.class),
                mock(CoolerPartsService.class));
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(orders, mock(ClientService.class),
                        mock(UserService.class), notifications, org.mockito.Mockito.mock(com.rnpc.inventory.service.BuildDraftService.class)))
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();
    }

    private static MockHttpServletRequestBuilder cancel(long id) {
        return put("/order/cancel/" + id);
    }

    private static MockHttpSession sessionThatPlaced(long id) {
        MockHttpSession session = new MockHttpSession();
        RecordAccess.rememberPlacedOrder(session, id);
        return session;
    }

    private int statusOf(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private void assertUntouched() {
        assertEquals(Order.OrderStatus.AWAITING_PAYMENT, order.getStatus());
        verify(repo, never()).save(any());
        verifyNoInteractions(notifications);
    }

    private void assertCancelled() {
        assertEquals(Order.OrderStatus.CANCELLED, order.getStatus());
        assertEquals(Order.RefundStatus.NOT_APPLICABLE, order.getRefundStatus());
        verify(repo).save(order);
    }

    // ---- Refused ------------------------------------------------------------------------------------

    @Test
    void signedOutWithNoSessionIsA404AndNothingChanges() throws Exception {
        assertEquals(404, statusOf(cancel(40)));
        assertUntouched();
    }

    @Test
    void aSessionThatPlacedADifferentOrderIsA404() throws Exception {
        assertEquals(404, statusOf(cancel(40).session(sessionThatPlaced(41))));
        assertUntouched();
    }

    @Test
    void anotherCustomerIsA404() throws Exception {
        assertEquals(404, statusOf(cancel(40).principal(other)));
        assertUntouched();
    }

    @Test
    void anUnknownIdIsTheSame404() throws Exception {
        assertEquals(404, statusOf(cancel(99)));
        assertEquals(404, statusOf(cancel(99).principal(admin)));
        assertUntouched();
    }

    @Test
    void aStrangerGetsA404BeforeTheSevenDayWindowIsLookedAt() throws Exception {
        order.setCreatedAt(new Date(System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000));

        assertEquals(404, statusOf(cancel(40).principal(other)));
        assertEquals(302, statusOf(cancel(40).principal(owner)));
        assertUntouched();
    }

    // ---- Allowed ------------------------------------------------------------------------------------

    @Test
    void theOwnerMayCancel() throws Exception {
        assertEquals(302, statusOf(cancel(40).principal(owner)));
        assertCancelled();
    }

    @Test
    void theSessionThatPlacedItMayCancelSignedOut() throws Exception {
        assertEquals(302, statusOf(cancel(40).session(sessionThatPlaced(40))));
        assertCancelled();
    }

    @Test
    void anAdminMayCancel() throws Exception {
        assertEquals(302, statusOf(cancel(40).principal(admin)));
        assertCancelled();
    }

    // ---- Already paid: unchanged by this fix --------------------------------------------------------

    @Test
    void onAPaidOrderTheOwnerOnlyFilesARequest() throws Exception {
        order.setStatus(Order.OrderStatus.PAID);

        assertEquals(302, statusOf(cancel(40).principal(owner)));

        assertEquals(Order.OrderStatus.CANCELLATION_REQUESTED, order.getStatus());
        assertEquals(Order.RefundStatus.NOT_APPLICABLE, order.getRefundStatus());
    }

    @Test
    void onAPaidOrderAnAdminCancelsAndARefundIsOwed() throws Exception {
        order.setStatus(Order.OrderStatus.PAID);

        assertEquals(302, statusOf(cancel(40).principal(admin)));

        assertEquals(Order.OrderStatus.CANCELLED, order.getStatus());
        assertEquals(Order.RefundStatus.PENDING, order.getRefundStatus());
    }

    @Test
    void onAPaidOrderAGuestsSessionChangesNothingAndAStrangerGetsA404() throws Exception {
        order.setStatus(Order.OrderStatus.PAID);

        assertEquals(302, statusOf(cancel(40).session(sessionThatPlaced(40))));
        assertEquals(404, statusOf(cancel(40).principal(other)));

        assertEquals(Order.OrderStatus.PAID, order.getStatus());
        verify(repo, never()).save(any());
    }

    // ---- Already cancelled: nothing changes and nobody is told ---------------------------------------

    @Test
    void cancellingAnAlreadyCancelledOrderChangesNothingAndNotifiesNobody() throws Exception {
        order.setStatus(Order.OrderStatus.CANCELLED);
        order.setRefundStatus(Order.RefundStatus.PENDING);

        assertEquals(302, statusOf(cancel(40).principal(owner)));
        assertEquals(302, statusOf(cancel(40).principal(admin)));
        assertEquals(302, statusOf(cancel(40).session(sessionThatPlaced(40))));

        assertEquals(Order.OrderStatus.CANCELLED, order.getStatus());
        assertEquals(Order.RefundStatus.PENDING, order.getRefundStatus(), "the refund owed is kept");
        verify(repo, never()).save(any());
        verifyNoInteractions(notifications);
    }

    @Test
    void aSecondCancelRightAfterTheFirstDoesNothingMore() throws Exception {
        assertEquals(302, statusOf(cancel(40).principal(owner)));
        assertEquals(302, statusOf(cancel(40).principal(owner)));

        verify(repo, times(1)).save(order);
        verify(notifications, times(1)).notifyCustomer(any(), any(), any(), any());
    }

    // ---- A cancellation request is pending -----------------------------------------------------------

    @Test
    void theOwnerPressingCancelAgainDoesNotSkipTheApproval() throws Exception {
        order.setStatus(Order.OrderStatus.PAID);

        assertEquals(302, statusOf(cancel(40).principal(owner)));
        assertEquals(302, statusOf(cancel(40).principal(owner)));
        assertEquals(302, statusOf(cancel(40).session(sessionThatPlaced(40))));

        assertEquals(Order.OrderStatus.CANCELLATION_REQUESTED, order.getStatus());
        assertEquals(Order.RefundStatus.NOT_APPLICABLE, order.getRefundStatus());
        // one request: saved once, the admin told once, the customer told once
        verify(repo, times(1)).save(order);
        verify(notifications, times(1)).notifyAdmin(any(), any(), any());
        verify(notifications, times(1)).notifyCustomer(any(), any(), any(), any());
    }

    @Test
    void approvingTheOwnersRequestRecordsTheRefundAsOwed() throws Exception {
        order.setStatus(Order.OrderStatus.PAID);
        assertEquals(302, statusOf(cancel(40).principal(owner)));

        assertEquals(302, statusOf(put("/order/approveCancellation/40").principal(admin)));

        assertEquals(Order.OrderStatus.CANCELLED, order.getStatus());
        assertEquals(Order.RefundStatus.PENDING, order.getRefundStatus());
    }

    @Test
    void anAdminCancellingWithARequestPendingRecordsTheRefundAsOwed() throws Exception {
        order.setStatus(Order.OrderStatus.CANCELLATION_REQUESTED);

        assertEquals(302, statusOf(cancel(40).principal(admin)));

        assertEquals(Order.OrderStatus.CANCELLED, order.getStatus());
        assertEquals(Order.RefundStatus.PENDING, order.getRefundStatus());
        verify(notifications, times(1)).notifyCustomer(any(), contains("eligible for a refund"), any(), any());
    }
}
