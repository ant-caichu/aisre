package com.example.a2aclient.config;

import com.alibaba.nacos.api.PropertyKeyConst;
import java.util.Properties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code a2a-client.*}：远端 A2A 服务端地址、发现方式与调用超时。
 *
 * <p>{@code discovery-mode=nacos} 时通过 {@code NacosAgentCardResolver} 按
 * {@code remote-agent-name} 从 Nacos 拉取 AgentCard；{@code server-base-url} 仅在
 * well-known 模式（或 Nacos 回退）下使用。
 */
@ConfigurationProperties(prefix = "a2a-client")
public record A2aClientProperties(
        @DefaultValue("http://127.0.0.1:8886") String serverBaseUrl,
        @DefaultValue("/.well-known/agent-card.json") String cardPath,
        @DefaultValue("order-specialist") String remoteAgentName,
        @DefaultValue("120") int timeoutSeconds,
        @DefaultValue("nacos") DiscoveryMode discoveryMode,
        @DefaultValue Nacos nacos) {

    public enum DiscoveryMode {
        WELL_KNOWN,
        NACOS
    }

    public record Nacos(
            @DefaultValue("127.0.0.1:8848") String serverAddr,
            @DefaultValue("public") String namespace,
            @DefaultValue("nacos") String username,
            @DefaultValue("") String password) {

        public Properties toNacosProperties() {
            Properties properties = new Properties();
            properties.put(PropertyKeyConst.SERVER_ADDR, serverAddr);
            if (namespace != null && !namespace.isBlank()) {
                properties.put(PropertyKeyConst.NAMESPACE, namespace);
            }
            properties.put(PropertyKeyConst.USERNAME, username);
            properties.put(PropertyKeyConst.PASSWORD, password);
            // A2A 固定走 gRPC；不设置仅在 skill 通道生效的 nacosAiTransportMode
            properties.put("nacosAiRequestTimeout", "5000");
            return properties;
        }
    }

    public A2aClientProperties {
        if (discoveryMode == null) {
            discoveryMode = DiscoveryMode.NACOS;
        }
        if (nacos == null) {
            nacos = new Nacos("127.0.0.1:8848", "public", "nacos", "");
        }
    }

    public boolean useNacos() {
        return discoveryMode == DiscoveryMode.NACOS;
    }
}
