package com.example.a2aserver.config;

import com.alibaba.nacos.api.PropertyKeyConst;
import java.util.Properties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code a2a-registry.nacos.*}：把 A2A AgentCard 注册到本地 Nacos 3 的连接参数。
 *
 * <p>A2A 注册/发现走 Nacos gRPC（默认 9848），因此这里不设置只在 skill 通道生效的
 * {@code nacosAiTransportMode}；{@code nacosAiRequestTimeout} 用于限制注册阻塞。
 */
@ConfigurationProperties(prefix = "a2a-registry.nacos")
public record A2aNacosRegistryProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("true") boolean registerEndpoint,
        @DefaultValue("false") boolean setAsLatest,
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
        properties.put("nacosAiRequestTimeout", "5000");
        return properties;
    }
}
