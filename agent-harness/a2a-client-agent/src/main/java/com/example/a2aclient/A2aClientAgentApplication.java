package com.example.a2aclient;

import com.example.a2aclient.config.A2aClientProperties;
import com.example.a2aclient.config.A2aOtelProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * A2A 客户端演示入口：一个纯转发代理。
 *
 * <p>接收 {@code POST /api/chat}，通过 AgentCard 发现远端 agent，再用 JSON-RPC
 * 把消息转发过去；不自带 LLM，也不暴露 A2A 服务端。
 *
 * <pre>
 * java -jar a2a-client-agent/target/a2a-client-agent-0.1.0-SNAPSHOT.jar
 * curl -s http://127.0.0.1:8887/api/remote/card | jq .
 * curl -s -X POST http://127.0.0.1:8887/api/chat -H 'Content-Type: application/json' \
 *   -d '{"message":"客户 C001 的订单到哪了?"}'
 * </pre>
 */
@SpringBootApplication
@EnableConfigurationProperties({A2aClientProperties.class, A2aOtelProperties.class})
public class A2aClientAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(A2aClientAgentApplication.class, args);
    }
}
