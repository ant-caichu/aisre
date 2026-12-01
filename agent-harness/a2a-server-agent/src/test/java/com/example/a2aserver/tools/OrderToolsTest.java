package com.example.a2aserver.tools;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrderToolsTest {

    private final OrderTools tools = new OrderTools();

    @Test
    void findsDemoCustomerOrders() {
        String orders = tools.findOrders("c001");

        assertThat(orders).contains("SO-9001").contains("SO-9002").contains("SF1234567890");
    }

    @Test
    void reportsUnknownCustomer() {
        assertThat(tools.findOrders("C999")).contains("未找到");
    }

    @Test
    void queriesDemoLogisticsTimeline() {
        assertThat(tools.queryLogistics("sf1234567890")).contains("派件中");
    }

    @Test
    void reportsUnknownLogisticsNumber() {
        assertThat(tools.queryLogistics("XX000")).contains("查询不到");
    }
}
