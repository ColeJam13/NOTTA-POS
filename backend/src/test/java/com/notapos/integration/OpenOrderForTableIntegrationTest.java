package com.notapos.integration;

import com.notapos.entity.Order;
import com.notapos.entity.RestaurantTable;
import com.notapos.repository.OrderItemModifierRepository;
import com.notapos.repository.OrderItemRepository;
import com.notapos.repository.OrderRepository;
import com.notapos.repository.PaymentRepository;
import com.notapos.repository.TableRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.LocalDateTime;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests for what the order screen asks when a table is tapped:
 *
 *     GET /api/orders/table/{tableId}?status=open
 *
 * WHAT: The answer holds the table's open order and nothing else, however many
 *       paid checks the table has had.
 * WHY:  The screen used to ask for every order the table had ever had and pick the
 *       open one out itself. A paid check is never removed, so the answer grew for
 *       as long as the restaurant was open. The screen now relies on the backend to
 *       do the picking, so if the "?status=open" part ever stopped working, the
 *       screen would ring items onto a check that was paid long ago (and be refused).
 *       These tests are what would notice.
 *
 * @author CJ
 */
class OpenOrderForTableIntegrationTest extends BaseIntegrationTest {

    @Autowired private TableRepository tableRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemRepository orderItemRepository;
    @Autowired private OrderItemModifierRepository orderItemModifierRepository;
    @Autowired private PaymentRepository paymentRepository;

    private RestaurantTable w1;
    private RestaurantTable w2;

    @BeforeEach
    void setUp() {
        // Clean every table these tests touch (nothing rolls back by itself here)
        orderItemModifierRepository.deleteAll();
        orderItemRepository.deleteAll();
        paymentRepository.deleteAll();
        orderRepository.deleteAll();
        tableRepository.deleteAll();

        w1 = table("W1");
        w2 = table("W2");
    }

    private RestaurantTable table(String number) {
        RestaurantTable table = new RestaurantTable();
        table.setTableNumber(number);
        table.setSeatCount(2);
        table.setStatus("available");
        table.setIsQuickOrder(false);
        return tableRepository.save(table);
    }

    private Order order(RestaurantTable table, String status) {
        Order order = new Order();
        order.setTableId(table.getTableId());
        order.setOrderType("dine_in");
        order.setStatus(status);
        if (status.equals("closed")) {
            order.setClosedAt(LocalDateTime.now());
        }
        return orderRepository.save(order);
    }

    @Test
    void testOpenOrderForTable_ShouldBeTheOnlyOrderInTheAnswer() throws Exception {
        // Given - W1 has had five checks paid, two of them after the open one was started
        // (so neither "the first row" nor "the last row" is the right one), and W2 is open too
        order(w1, "closed");
        order(w1, "closed");
        order(w1, "closed");
        Order open = order(w1, "open");
        order(w1, "closed");
        order(w1, "closed");
        order(w2, "open");

        // When & Then - a server taps W1
        mockMvc.perform(get("/api/orders/table/" + w1.getTableId()).param("status", "open").with(signIn.asServer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].orderId").value(open.getOrderId()))
                .andExpect(jsonPath("$[0].status").value("open"));
    }

    @Test
    void testOpenOrderForTable_WhenEveryCheckIsPaid_ShouldBeAnEmptyList() throws Exception {
        // WHY: An empty list, not a 404: "no open order" is an ordinary answer, and the
        //      screen reads it as "start a new check here"

        // Given
        order(w1, "closed");
        order(w1, "closed");
        order(w2, "open");

        // When & Then
        mockMvc.perform(get("/api/orders/table/" + w1.getTableId()).param("status", "open").with(signIn.asServer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }
}
