package com.example.evalagent.tools;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;

/**
 * 演示订单/物流查询(数据拷贝自 react-agent DemoBusinessTools 的 C001/C002 分支,
 * current_time 不需要故未带)。与 SearchKnowledgeTool 一起构成可校验的工具序列。
 */
public class EvalBizTools {

    @Tool(
            name = "find_orders",
            description =
                    "根据客户ID查询该客户的全部订单, 返回 JSON 数组(含 order_no 订单号、amount 金额、status 状态、logistics_no 物流运单号)。已知演示客户ID: C001、C002",
            readOnly = true)
    public String findOrders(
            @ToolParam(name = "customer_id", description = "客户ID, 例如 C001") String customerId) {
        String id = customerId == null ? "" : customerId.trim().toUpperCase();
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
            default -> "未找到客户 " + customerId + " 的任何订单";
        };
    }

    @Tool(
            name = "query_logistics",
            description = "根据物流运单号查询包裹轨迹, 返回 JSON 时间线。运单号需先通过 find_orders 获取",
            readOnly = true)
    public String queryLogistics(
            @ToolParam(name = "order_no", description = "物流运单号, 例如 SF1234567890") String orderNo) {
        String no = orderNo == null ? "" : orderNo.trim().toUpperCase();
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
            default -> "查询不到运单号 " + orderNo + " 的物流信息, 请确认单号是否正确";
        };
    }
}
