package com.example.sandboxagent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * sandbox-agent: AgentScope 2.0 HarnessAgent 的 Code Agent，执行层接 OpenSandbox。
 *
 * <p>默认端口 8889。启动前需要可用的 OpenSandbox server（默认 127.0.0.1:8091），
 * 或者用 --sandbox-agent.backend=local 切换为无隔离的宿主机对照模式。
 */
@SpringBootApplication
public class SandboxAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(SandboxAgentApplication.class, args);
    }
}
