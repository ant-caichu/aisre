package com.example.a2aclient.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.a2aclient.config.A2aClientProperties.DiscoveryMode;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class A2aClientPropertiesTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void bindsNacosDefaults() {
        runner.run(
                context -> {
                    A2aClientProperties props = context.getBean(A2aClientProperties.class);

                    assertThat(props.discoveryMode()).isEqualTo(DiscoveryMode.NACOS);
                    assertThat(props.useNacos()).isTrue();
                    assertThat(props.nacos().serverAddr()).isEqualTo("127.0.0.1:8848");
                    assertThat(props.nacos().namespace()).isEqualTo("public");
                    assertThat(props.nacos().username()).isEqualTo("nacos");

                    Properties nacos = props.nacos().toNacosProperties();
                    assertThat(nacos.getProperty("serverAddr")).isEqualTo("127.0.0.1:8848");
                    assertThat(nacos.getProperty("nacosAiRequestTimeout")).isEqualTo("5000");
                    assertThat(nacos).doesNotContainKey("nacosAiTransportMode");
                });
    }

    @Test
    void bindsWellKnownMode() {
        runner.withPropertyValues("a2a-client.discovery-mode=well-known")
                .run(
                        context ->
                                assertThat(
                                                context.getBean(A2aClientProperties.class)
                                                        .useNacos())
                                        .isFalse());
    }

    @Configuration
    @EnableConfigurationProperties(A2aClientProperties.class)
    static class Config {}
}
