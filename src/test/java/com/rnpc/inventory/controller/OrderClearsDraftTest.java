package com.rnpc.inventory.controller;

import com.rnpc.inventory.entity.BuildDraft;
import com.rnpc.inventory.entity.Client;
import com.rnpc.inventory.entity.Order;
import com.rnpc.inventory.entity.User;
import com.rnpc.inventory.repository.BuildDraftRepository;
import com.rnpc.inventory.service.BuildDraftService;
import com.rnpc.inventory.service.ClientService;
import com.rnpc.inventory.service.NotificationService;
import com.rnpc.inventory.service.OrderService;
import com.rnpc.inventory.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

/**
 * Placing an order that holds exactly the account's build in progress empties that draft. Real
 * controller and draft service over a mocked repository; no Spring context, no database.
 */
class OrderClearsDraftTest {

    private static final Long USER = 5L;

    private final OrderService orders = mock(OrderService.class);
    private final BuildDraftRepository repo = mock(BuildDraftRepository.class);
    private final Authentication customer = new UsernamePasswordAuthenticationToken(
            "nami@example.com", "x", List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
    private final BuildDraft draft = new BuildDraft(USER);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ClientService clients = mock(ClientService.class);
        Client client = new Client();
        client.setClientId(12L);
        client.setFullName("nami san");
        when(clients.clientForBooking(any(), any(), anyBoolean(), any())).thenReturn(client);
        when(orders.createOrder(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            Order order = new Order();
            order.setOrderId(40L);
            order.setOrderNumber("ORD-00040");
            order.setClient(call.getArgument(0));
            order.setTypedContact(call.getArgument(1));
            return order;
        });

        UserService users = mock(UserService.class);
        User user = new User();
        user.setId(USER);
        user.setUsername("nami@example.com");
        when(users.findByUsername("nami@example.com")).thenReturn(Optional.of(user));

        draft.setPicks(Map.of("CPU", 1, "STORAGE_SSD", 3));
        draft.setVersion(4L);
        when(repo.findById(USER)).thenReturn(Optional.of(draft));
        when(repo.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(orders, clients, users,
                        mock(NotificationService.class), new BuildDraftService(repo)))
                .setValidator(validator)
                .setViewResolvers(new InternalResourceViewResolver("/views/", ".html")).build();
    }

    private static MockHttpServletRequestBuilder order(String... picks) {
        MockHttpServletRequestBuilder request = post("/order/place")
                .param("fullName", "Nami")
                .param("contactNumber", "09171112222")
                .param("email", "nami@example.com")
                .param("paymentMethod", "GCASH")
                .param("fulfilmentMethod", "PICKUP")
                .param("referenceNumber", "REF-1");
        for (int i = 0; i < picks.length; i += 2) {
            request.param(picks[i], picks[i + 1]);
        }
        return request;
    }

    @Test
    void anOrderOfExactlyTheDraftEmptiesIt() throws Exception {
        mvc.perform(order("cpuId", "1", "storageSsdId", "3").principal(customer))
                .andExpect(redirectedUrl("/order/40"));

        assertEquals(Map.of(), draft.getPicks());
        verify(repo).saveAndFlush(draft);
    }

    @Test
    void anOrderThatDiffersLeavesIt() throws Exception {
        mvc.perform(order("cpuId", "1").principal(customer));
        mvc.perform(order("cpuId", "1", "storageSsdId", "4").principal(customer));
        mvc.perform(order("cpuId", "1", "storageSsdId", "3", "gpuId", "2").principal(customer));

        assertEquals(Map.of("CPU", 1, "STORAGE_SSD", 3), draft.getPicks());
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void aGuestsOrderTouchesNoDraft() throws Exception {
        mvc.perform(order("cpuId", "1", "storageSsdId", "3")).andExpect(redirectedUrl("/order/40"));

        verifyNoInteractions(repo);
    }

    @Test
    void aRefusedOrderTouchesNoDraft() throws Exception {
        mvc.perform(post("/order/review").param("cpuId", "1").principal(customer));
        mvc.perform(post("/order/place").param("cpuId", "1").param("storageSsdId", "3").principal(customer));

        verify(orders, never()).createOrder(any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(repo);
    }

    /** The order is already saved: an error page here would invite a second payment. */
    @Test
    void aDraftThatCannotBeClearedDoesNotFailTheOrder() throws Exception {
        when(repo.findById(USER)).thenThrow(new DataAccessResourceFailureException("database away"));

        mvc.perform(order("cpuId", "1", "storageSsdId", "3").principal(customer))
                .andExpect(redirectedUrl("/order/40"));
    }
}
