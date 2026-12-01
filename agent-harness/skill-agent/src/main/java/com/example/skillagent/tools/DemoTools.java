package com.example.skillagent.tools;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/** 给 agent 的基础业务工具(与技能无关的"普通能力"), 用于对比"有技能/无技能"行为差。 */
public class DemoTools {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss (zzz)");

    @Tool(
            name = "current_time",
            description = "查询指定 IANA 时区的当前日期时间, 例如 Asia/Shanghai",
            readOnly = true)
    public String currentTime(
            @ToolParam(name = "timezone", description = "IANA 时区 ID, 留空默认 Asia/Shanghai")
                    String timezone) {
        String zone = (timezone == null || timezone.isBlank()) ? "Asia/Shanghai" : timezone.trim();
        try {
            return ZonedDateTime.now(ZoneId.of(zone)).format(TIME_FMT);
        } catch (Exception e) {
            return "无效时区: " + zone;
        }
    }

    @Tool(
            name = "find_orders",
            description = "根据客户ID查询订单(演示数据): 含 order_no、amount、status、buyer、seller_tax_no。已知客户ID: C001、C002",
            readOnly = true)
    public String findOrders(
            @ToolParam(name = "customer_id", description = "客户ID, 例如 C001") String customerId) {
        String id = customerId == null ? "" : customerId.trim().toUpperCase();
        return switch (id) {
            case "C001" ->
                    """
                    [
                      {"order_no":"SO-9001","amount":1280.00,"status":"已发货","buyer":"北京星辰科技有限公司","seller_tax_no":"91110108MA01XYZ07K"},
                      {"order_no":"SO-9002","amount":349.50,"status":"待发货","buyer":"北京星辰科技有限公司","seller_tax_no":"91110108MA01XYZ07K"}
                    ]""";
            case "C002" ->
                    """
                    [
                      {"order_no":"SO-9101","amount":89.00,"status":"已签收","buyer":"杭州云雾工作室","seller_tax_no":"91330108MA27ABC12D"}
                    ]""";
            default -> "未找到客户 " + id + " 的订单";
        };
    }
}
