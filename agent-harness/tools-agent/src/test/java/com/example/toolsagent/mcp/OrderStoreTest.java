package com.example.toolsagent.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OrderStoreTest {

    @TempDir Path tmp;

    private OrderStore newStore() {
        return new OrderStore(tmp.resolve("orders.json"));
    }

    @Test
    void seedsFourOrdersAndThreeCustomers() {
        OrderStore store = newStore();
        assertEquals(4, store.listOrders(null, null).size());
        assertEquals("PAID", store.getOrder("SO-9001").status());
        assertEquals("Alicia", store.getCustomerProfile("C001").name());
        assertThrows(NoSuchElementException.class, () -> store.getOrder("SO-9999"));
    }

    @Test
    void refundPersistsAcrossReload() {
        OrderStore store = newStore();
        var result = store.refund("SO-9001", 1299.0, "duplicate order");
        assertEquals("REFUNDED", result.get("status"));
        assertEquals(
                "REFUNDED", new OrderStore(tmp.resolve("orders.json")).getOrder("SO-9001").status());
    }

    @Test
    void deleteAndResetRestoreSeed() {
        OrderStore store = newStore();
        store.delete("SO-9002");
        assertThrows(NoSuchElementException.class, () -> store.getOrder("SO-9002"));
        store.resetToSeed();
        assertEquals(4, store.listOrders(null, null).size());
        assertEquals("PAID", store.getOrder("SO-9001").status());
    }

    @Test
    void exportWritesJsonFile() throws Exception {
        OrderStore store = newStore();
        OrderStore.ExportResult result = store.export(null, tmp.resolve("exports"));
        assertEquals(4, result.count());
        assertTrue(Files.exists(Path.of(result.path())));
        assertTrue(Files.readString(Path.of(result.path())).contains("SO-9001"));
    }
}
