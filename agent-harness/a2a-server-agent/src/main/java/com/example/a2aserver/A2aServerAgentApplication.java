package com.example.a2aserver;

import com.example.a2aserver.config.A2aOtelProperties;
import com.example.a2aserver.config.OrderAgentProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * A2A 服务端演示入口。
 *
 * <p>启动后由 {@code agentscope-a2a-spring-boot-starter} 自动暴露:
 * <ul>
 *   <li>{@code GET /.well-known/agent-card.json} —— AgentCard 发现</li>
 *   <li>{@code POST /} —— JSON-RPC（含 message/stream 的 SSE 响应）</li>
 * </ul>
 *
 * <pre>
 * DASHSCOPE_API_KEY=sk-xxx java -jar a2a-server-agent/target/a2a-server-agent-0.1.0-SNAPSHOT.jar
 * curl -s http://127.0.0.1:8886/.well-known/agent-card.json | jq .
 * </pre>
 */
@SpringBootApplication
@EnableConfigurationProperties({OrderAgentProperties.class, A2aOtelProperties.class})
public class A2aServerAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(A2aServerAgentApplication.class, args);
    }
}
