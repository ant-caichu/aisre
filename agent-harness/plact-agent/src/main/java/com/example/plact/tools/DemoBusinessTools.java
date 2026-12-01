package com.example.plact.tools;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 演示业务工具集 = react-agent 的三个只读查询 + 本模块特意加的两个:
 *
 * <ul>
 *   <li>{@code customer_profile}: 只读画像;
 *   <li>{@code send_notification}: <b>有副作用</b>(readOnly=false)的通知发送——
 *       它存在的意义就是让"计划先行人工批准"有真实价值: 执行器只有在你 approve 计划之后
 *       才会真正走到这一步。
 * </ul>
 *
 * 替换为真实实现(HSF/HTTP/DB/MQ)时保持注解签名即可。
 */
public class DemoBusinessTools {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss (zzz)");

    /** mock: 已"发出"的通知, GET 快照/排查用 */
    private final List<String> sentNotifications = new CopyOnWriteArrayList<>();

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
            description = "根据客户ID查询该客户的全部订单, 返回 JSON 数组(含 order_no 订单号、amount 金额、status 状态、logistics_no 物流运单号)。已知演示客户ID: C001、C002",
            readOnly = true)
    public String findOrders(
            @ToolParam(name = "customer_id", description = "客户ID, 例如 C001") String customerId) {
        String id = customerId.trim().toUpperCase();
        return switch (id) {
            case "C001" ->
                    """
                    [
                      {"order_no":"SO-9001","amount":1280.00,"status":"已发货","logistics_no":"SF1234567890"},
                      {"order_no":"SO-9002","amount":349.50,"status":"待发货","logistics_no":null}
                    ]""";
            case "C002" ->
                    """
                    [
                      {"order_no":"SO-9101","amount":89.00,"status":"已签收","logistics_no":"YT9988776655"}
                    ]""";
            default -> "未找到客户 " + id + " 的任何订单";
        };
    }

    @Tool(
            name = "query_logistics",
            description = "根据物流运单号查询包裹轨迹, 返回 JSON 时间线。运单号需先通过 find_orders 获取",
            readOnly = true)
    public String queryLogistics(
            @ToolParam(name = "order_no", description = "物流运单号, 例如 SF1234567890")
                    String orderNo) {
        String no = orderNo.trim().toUpperCase();
        return switch (no) {
            case "SF1234567890" ->
                    """
                    [
                      {"time":"2026-11-17 09:12","node":"杭州转运中心 已发出"},
                      {"time":"2026-11-18 21:40","node":"到达北京望京集散点"},
                      {"time":"2026-11-19 08:05","node":"派件中, 快递员 张师傅 138****0000"}
                    ]""";
            case "YT9988776655" ->
                    """
                    [
                      {"time":"2026-11-15 10:00","node":"义乌 已揽收"},
                      {"time":"2026-11-17 16:22","node":"已签收, 本人签收"}
                    ]""";
            default -> "查询不到运单号 " + no + " 的物流信息, 请确认单号是否正确";
        };
    }

    @Tool(
            name = "customer_profile",
            description = "查询客户画像(会员等级、积分、联系方式)。已知演示客户ID: C001、C002",
            readOnly = true)
    public String customerProfile(
            @ToolParam(name = "customer_id", description = "客户ID, 例如 C001") String customerId) {
        return switch (customerId.trim().toUpperCase()) {
            case "C001" ->
                    """
                    {"customer_id":"C001","level":"黄金会员","points":1200,"contact_phone":"138****0000"}""";
            case "C002" ->
                    """
                    {"customer_id":"C002","level":"普通会员","points":80,"contact_phone":"139****1234"}""";
            default -> "未找到客户 " + customerId.trim().toUpperCase() + " 的画像";
        };
    }

    /**
     * 有副作用的演示工具: 计划批准前执行器不会走到这里; 批准即代表人认可这次发送动作。
     * 真实实现应在此调用消息网关, 并把幂等键(order_no+template)带上。
     */
    @Tool(
            name = "send_notification",
            description = "给指定订单的收件人发送一条通知(真实外发动作, 有副作用)。仅当计划明确包含该步骤且已获批准时调用",
            readOnly = false,
            concurrencySafe = false)
    public String sendNotification(
            @ToolParam(name = "order_no", description = "订单号, 例如 SO-9001") String orderNo,
            @ToolParam(name = "message", description = "通知正文") String message) {
        String record = "[mock-sent] order=" + orderNo.trim() + " message=" + message.trim();
        sentNotifications.add(record);
        return record + " (发送成功, 渠道: mock)";
    }

    public List<String> sentNotifications() {
        return List.copyOf(sentNotifications);
    }
}
