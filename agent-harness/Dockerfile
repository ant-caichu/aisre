# A2A 双 agent 镜像：一次构建两个可执行 jar，再分别产出 server / client 镜像。
#
#   docker build --target server -t a2a-server-agent:0.1.0-SNAPSHOT .
#   docker build --target client -t a2a-client-agent:0.1.0-SNAPSHOT .
#
# 或者直接用根目录的 docker-compose.yml。

# ---------- 构建阶段：Maven 多模块，只打包 a2a 两个模块 ----------
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY . .
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    mvn -B -ntp -Dmaven.test.skip=true \
        -pl a2a-server-agent,a2a-client-agent -am package

# ---------- 运行基础镜像 ----------
FROM eclipse-temurin:17-jre AS runtime
ENV LANG=C.UTF-8 \
    TZ=Asia/Shanghai
# curl 供 HEALTHCHECK 使用；app 用户的 home 必须是可写的 /app，
# 否则 Nacos 客户端写 ${user.home}/logs/nacos 会失败。
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system app \
 && useradd --system --gid app --home-dir /app --shell /usr/sbin/nologin app \
 && mkdir -p /app \
 && chown app:app /app
WORKDIR /app
USER app
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]

# ---------- A2A 服务端（8886） ----------
FROM runtime AS server
COPY --from=build --chown=app:app \
    /workspace/a2a-server-agent/target/a2a-server-agent-*.jar /app/app.jar
EXPOSE 8886
HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=10 \
    CMD curl -fsS http://127.0.0.1:8886/.well-known/agent-card.json >/dev/null || exit 1

# ---------- A2A 客户端（8887） ----------
FROM runtime AS client
COPY --from=build --chown=app:app \
    /workspace/a2a-client-agent/target/a2a-client-agent-*.jar /app/app.jar
EXPOSE 8887
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=10 \
    CMD curl -fsS http://127.0.0.1:8887/ >/dev/null || exit 1
