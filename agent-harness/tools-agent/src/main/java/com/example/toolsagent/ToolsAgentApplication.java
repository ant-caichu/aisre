package com.example.toolsagent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ToolsAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(ToolsAgentApplication.class, args);
    }
}
