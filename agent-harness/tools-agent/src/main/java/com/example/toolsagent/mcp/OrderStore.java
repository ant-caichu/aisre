package com.example.toolsagent.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * 演示用订单/客户数据仓库。
 *
 * <p>数据全部在内存里，但每次变更都落盘到 {@code orders.json}，这样重启后仍与已持久化的
 * AgentState / 待审批工具保持一致。所有公开方法 {@code synchronized}，可被多个 MCP 工具并发调用。
 */
public final class OrderStore {

    public record Order(String orderNo, String customerId, String status, double amount, String createdAt) {}

    public record Customer(String customerId, String name, String phone, String address) {}

    public record ExportResult(String exportId, String path, int count) {}

    private record Snapshot(List<Order> orders, List<Customer> customers) {}

    private static final String CREATED_AT = "2026-11-01T10:00:00Z";

    private final Path file;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Order> orders = new LinkedHashMap<>();
    private final Map<String, Customer> customers = new LinkedHashMap<>();

    public OrderStore(Path file) {
        this.file = file.toAbsolutePath().normalize();
        try {
            Path parent = this.file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create order store directory: " + file, e);
        }
        if (Files.exists(this.file)) {
            load();
        } else {
            seed();
            save();
        }
    }

    public synchronized List<Order> listOrders(String customerId, String status) {
        return orders.values().stream()
                .filter(o -> blank(customerId) || customerId.equals(o.customerId()))
                .filter(o -> blank(status) || status.equals(o.status()))
                .toList();
    }

    public synchronized Order getOrder(String orderNo) {
        Order order = orders.get(orderNo);
        if (order == null) {
            throw new NoSuchElementException("order not found: " + orderNo);
        }
        return order;
    }

    public synchronized Customer getCustomerProfile(String customerId) {
        Customer customer = customers.get(customerId);
        if (customer == null) {
            throw new NoSuchElementException("customer not found: " + customerId);
        }
        return customer;
    }

    public synchronized Map<String, Object> refund(String orderNo, Double amount, String reason) {
        Order current = getOrder(orderNo);
        Order refunded =
                new Order(
                        current.orderNo(),
                        current.customerId(),
                        "REFUNDED",
                        current.amount(),
                        current.createdAt());
        orders.put(orderNo, refunded);
        save();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order_no", orderNo);
        result.put("status", refunded.status());
        result.put("amount", amount == null ? current.amount() : amount);
        result.put("reason", reason == null ? "" : reason);
        result.put("refund_id", "RF-" + UUID.randomUUID().toString().substring(0, 8));
        return result;
    }

    public synchronized Map<String, Object> delete(String orderNo) {
        if (orders.remove(orderNo) == null) {
            throw new NoSuchElementException("order not found: " + orderNo);
        }
        save();
        return Map.of("order_no", orderNo, "deleted", true);
    }

    public synchronized ExportResult export(String status, Path exportDir) {
        List<Order> selected = listOrders(null, status);
        String exportId = UUID.randomUUID().toString();
        Path target = exportDir.toAbsolutePath().normalize().resolve("export-" + exportId + ".json");
        try {
            Files.createDirectories(target.getParent());
            json.writerWithDefaultPrettyPrinter().writeValue(target.toFile(), selected);
        } catch (IOException e) {
            throw new UncheckedIOException("export failed: " + target, e);
        }
        return new ExportResult(exportId, target.toString(), selected.size());
    }

    public synchronized void resetToSeed() {
        orders.clear();
        customers.clear();
        seed();
        save();
    }

    private void seed() {
        customers.put("C001", new Customer("C001", "Alicia", "13800000001", "上海市浦东新区世纪大道 1 号"));
        customers.put("C002", new Customer("C002", "Bob", "13900000002", "北京市朝阳区建国路 2 号"));
        customers.put("C003", new Customer("C003", "Carol", "13700000003", "深圳市南山区科技园 3 号"));

        orders.put("SO-9001", new Order("SO-9001", "C001", "PAID", 1299.00, CREATED_AT));
        orders.put("SO-9002", new Order("SO-9002", "C002", "SHIPPED", 499.00, CREATED_AT));
        orders.put("SO-9003", new Order("SO-9003", "C001", "DELIVERED", 2199.00, CREATED_AT));
        orders.put("SO-9004", new Order("SO-9004", "C003", "PENDING", 89.00, CREATED_AT));
    }

    private void load() {
        try {
            Snapshot snapshot = json.readValue(file.toFile(), Snapshot.class);
            orders.clear();
            customers.clear();
            if (snapshot.orders() != null) {
                snapshot.orders().forEach(o -> orders.put(o.orderNo(), o));
            }
            if (snapshot.customers() != null) {
                snapshot.customers().forEach(c -> customers.put(c.customerId(), c));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read order store: " + file, e);
        }
    }

    private void save() {
        try {
            json.writerWithDefaultPrettyPrinter()
                    .writeValue(
                            file.toFile(),
                            new Snapshot(new ArrayList<>(orders.values()), new ArrayList<>(customers.values())));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write order store: " + file, e);
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
