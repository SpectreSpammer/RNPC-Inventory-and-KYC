package com.rnpc.inventory.service;

import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.repository.OrderRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** When cancelling an order records a refund as owed, whoever calls it. */
class OrderServiceCancelTest {

    private final OrderRepository repo = mock(OrderRepository.class);
    private final OrderService service = new OrderService(repo, mock(CpuPartsService.class),
            mock(GpuPartsService.class), mock(MotherboardPartsService.class), mock(RamPartsService.class),
            mock(StoragePartsService.class), mock(PsuPartsService.class), mock(CasePartsService.class),
            mock(CoolerPartsService.class));

    private Order orderThatIs(Order.OrderStatus status) {
        Order order = new Order();
        order.setOrderId(40L);
        order.setStatus(status);
        when(repo.findById(40L)).thenReturn(Optional.of(order));
        return order;
    }

    @Test
    void aPaidOrderRecordsARefundAsOwed() {
        Order order = orderThatIs(Order.OrderStatus.PAID);

        assertTrue(service.cancelOrder(40L));

        assertEquals(Order.OrderStatus.CANCELLED, order.getStatus());
        assertEquals(Order.RefundStatus.PENDING, order.getRefundStatus());
    }

    @Test
    void soDoesOneWhoseCancellationRequestIsPending() {
        Order order = orderThatIs(Order.OrderStatus.CANCELLATION_REQUESTED);

        assertTrue(service.cancelOrder(40L));

        assertEquals(Order.OrderStatus.CANCELLED, order.getStatus());
        assertEquals(Order.RefundStatus.PENDING, order.getRefundStatus());
    }

    @Test
    void anOrderThatWasNeverPaidRecordsNone() {
        Order order = orderThatIs(Order.OrderStatus.AWAITING_PAYMENT);

        assertFalse(service.cancelOrder(40L));

        assertEquals(Order.OrderStatus.CANCELLED, order.getStatus());
        assertEquals(Order.RefundStatus.NOT_APPLICABLE, order.getRefundStatus());
    }

    @Test
    void anAlreadyCancelledOrderIsLeftAsItIs() {
        Order order = orderThatIs(Order.OrderStatus.CANCELLED);
        order.setRefundStatus(Order.RefundStatus.REFUNDED);

        assertFalse(service.cancelOrder(40L));

        assertEquals(Order.RefundStatus.REFUNDED, order.getRefundStatus());
        verify(repo, never()).save(any());
    }
}
