package com.example.a2aserver.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class A2aNacosRegistryPropertiesTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void bindsDefaultsAndMapsNacosProperties() {
        runner.run(
                context -> {
                    A2aNacosRegistryProperties props =
                            context.getBean(A2aNacosRegistryProperties.class);

                    assertThat(props.enabled()).isTrue();
                    assertThat(props.registerEndpoint()).isTrue();
                    assertThat(props.setAsLatest()).isFalse();
                    assertThat(props.serverAddr()).isEqualTo("127.0.0.1:8848");
                    assertThat(props.namespace()).isEqualTo("public");
                    assertThat(props.username()).isEqualTo("nacos");

                    Properties nacos = props.toNacosProperties();
                    assertThat(nacos.getProperty("serverAddr")).isEqualTo("127.0.0.1:8848");
                    assertThat(nacos.getProperty("namespace")).isEqualTo("public");
                    assertThat(nacos.getProperty("username")).isEqualTo("nacos");
                    assertThat(nacos.getProperty("nacosAiRequestTimeout")).isEqualTo("5000");
                    // A2A 固定走 gRPC，不能设置 skill 通道的 transport mode
                    assertThat(nacos).doesNotContainKey("nacosAiTransportMode");
                });
    }

    @Test
    void bindsOverrides() {
        runner.withPropertyValues(
                        "a2a-registry.nacos.enabled=false",
                        "a2a-registry.nacos.register-endpoint=false",
                        "a2a-registry.nacos.set-as-latest=true",
                        "a2a-registry.nacos.server-addr=10.0.0.1:8848",
                        "a2a-registry.nacos.namespace=dev",
                        "a2a-registry.nacos.username=u",
                        "a2a-registry.nacos.password=p")
                .run(
                        context -> {
                            A2aNacosRegistryProperties props =
                                    context.getBean(A2aNacosRegistryProperties.class);
                            assertThat(props.enabled()).isFalse();
                            assertThat(props.registerEndpoint()).isFalse();
                            assertThat(props.setAsLatest()).isTrue();
                            assertThat(props.serverAddr()).isEqualTo("10.0.0.1:8848");
                            assertThat(props.toNacosProperties().getProperty("password"))
                                    .isEqualTo("p");
                        });
    }

    @Configuration
    @EnableConfigurationProperties(A2aNacosRegistryProperties.class)
    static class Config {}
}
