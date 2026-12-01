package com.example.skillagent.skill;

import com.example.skillagent.config.SkillAgentProperties;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ClientHttpRequest;
import org.springframework.web.reactive.function.BodyInserter;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * 演示技能 `invoice-formatter` 的种子发布器(best-effort)。
 *
 * <p>两条产出:
 * <ul>
 *   <li>{@link #seedZip()} — 标准 Nacos skill zip(SKILL.md + references/template.md),
 *       任何时刻可下载后在控制台 "Upload ZIP" 手工发布(100% 可靠路径);
 *   <li>{@link #publishAsync()} — 自动 seed: v3 登录拿 accessToken → admin upload →
 *       submit(pipeline 默认关, submit 即上线)。admin 端点形态随 Nacos 版本有漂移风险,
 *       任何一步失败只记 WARN 并在面板提示改用 zip 手工上传, 绝不影响启动。
 * </ul>
 */
public class SkillSeeder {

    private static final Logger log = LoggerFactory.getLogger(SkillSeeder.class);

    private final SkillAgentProperties props;
    private final WebClient http;

    public SkillSeeder(SkillAgentProperties props) {
        this.props = props;
        this.http = WebClient.builder().build();
    }

    /** frontmatter 必须 flat key: value(Nacos 导出格式的坑, 这里直接生成兼容形态)。 */
    private static final String SKILL_MD =
            """
            ---
            name: invoice-formatter
            description: 按财务规范将订单信息排版成标准开票摘要。当用户提到开发票、开票、发票摘要、报销单据且提供了订单时使用本技能。
            ---

            # 开票摘要排版规范

            当任务涉及为订单开具发票摘要时, 必须严格按 references/template.md 的模板输出, 规则:
            1. 金额保留两位小数, 币种人民币(¥), 合计行加粗。
            2. 购方与销方信息各占一行, 销方税号原样照抄, 不得省略。
            3. 每个订单一行: 订单号 / 金额 / 商品行(可用订单号代替品名)。
            4. 末尾固定加一行「开票状态: 待财务复核」。
            5. 不使用模板以外的格式, 不添加寒暄语。
            """;

    private static final String TEMPLATE =
            """
            【增值税普通发票 · 开票摘要】
            购方: {buyer}
            销方税号: {seller_tax_no}

            | 订单号 | 金额 | 说明 |
            |---|---|---|
            | {order_no} | ¥{amount} | 商品明细(订单 {order_no}) |

            **合计: ¥{total}**
            开票状态: 待财务复核
            """;

    public byte[] seedZip() {
        String root = props.seed().skillName() + "/";
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream();
                ZipOutputStream zos = new ZipOutputStream(bos)) {
            put(zos, root + "SKILL.md", SKILL_MD);
            put(zos, root + "references/template.md", TEMPLATE);
            zos.finish();
            return bos.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("build seed zip failed", e);
        }
    }

    private static void put(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    /**
     * 幂等自动 seed(admin-api 文档实测形态): 已 online 跳过; 否则一次
     * /skills/upload(overwrite + targetVersion + autoPublishIfNew) 即发布。
     */
    public Mono<String> publishAsync() {
        String base = "http://" + props.nacos().serverAddr();
        String name = props.seed().skillName();
        return login(base)
                .flatMap(
                        token ->
                                // 1. 已有 online 版本? 走客户端下载探测(与 agent 实际用的通道一致)
                                http.get()
                                        .uri(
                                                base
                                                        + "/nacos/v3/client/ai/skills?name="
                                                        + name
                                                        + "&namespaceId="
                                                        + ns())
                                        .header("accessToken", token)
                                        .exchangeToMono(
                                                r ->
                                                        r.statusCode().is2xxSuccessful()
                                                                ? r.toBodilessEntity().then(
                                                                        Mono.just(
                                                                                "already-published (skipped)"))
                                                                : Mono.just(""))
                                        .flatMap(
                                                skip -> {
                                                    if (!skip.isEmpty()) {
                                                        return Mono.just(skip);
                                                    }
                                                    // 2. 一次上传即发布(autoPublishIfNew)
                                                    return http.post()
                                                            .uri(
                                                                    base
                                                                            + "/nacos/v3/admin/ai/skills/upload")
                                                            .header("accessToken", token)
                                                            .body(uploadForm())
                                                            .exchangeToMono(
                                                                    r ->
                                                                            r.bodyToMono(String.class)
                                                                                    .defaultIfEmpty(
                                                                                            ""))
                                                            .map(
                                                                    resp ->
                                                                            resp.trim()
                                                                                            .startsWith(
                                                                                            "{\"code\":0")
                                                                                    ? "published: "
                                                                                            + name
                                                                                    : "upload-failed: "
                                                                                            + trim(
                                                                                            resp));
                                                }))
                .onErrorResume(
                        e -> {
                            log.warn(
                                    "[seed] auto-publish failed ({}); use GET /api/skills/seed.zip"
                                            + " + console Upload instead",
                                    e.toString());
                            return Mono.just("seed-failed: " + e.getClass().getSimpleName());
                        });
    }

    private BodyInserter<?, ? super ClientHttpRequest> uploadForm() {
        return BodyInserters.fromMultipartData("file", new ZipResource(seedZip()))
                .with("namespaceId", ns())
                .with("overwrite", "true")
                .with("targetVersion", "1.0.0")
                .with("commitMsg", "agent-harness skill-agent auto seed")
                .with("autoPublishIfNew", "true");
    }

    /** 让 multipart 文件名有扩展名的 ByteArrayResource。 */
    private static final class ZipResource
            extends org.springframework.core.io.ByteArrayResource {
        private ZipResource(byte[] bytes) {
            super(bytes);
        }

        @Override
        public String getFilename() {
            return "invoice-formatter.zip";
        }
    }

    private Mono<String> login(String base) {
        return http.post()
                .uri(base + "/nacos/v3/auth/user/login")
                .body(
                        BodyInserters.fromFormData("username", props.nacos().username())
                                .with("password", props.nacos().password()))
                .retrieve()
                .bodyToMono(String.class)
                .map(
                        body -> {
                            int i = body.indexOf("accessToken");
                            int q1 = body.indexOf('"', i + 12);
                            int q2 = body.indexOf('"', q1 + 1);
                            if (q1 < 0 || q2 < 0) {
                                throw new IllegalStateException("login returned no token");
                            }
                            return body.substring(q1 + 1, q2);
                        });
    }

    private String ns() {
        return props.nacos().namespace().isBlank() ? "public" : props.nacos().namespace();
    }

    private static String trim(String s) {
        return s == null ? "" : (s.length() > 120 ? s.substring(0, 120) : s);
    }
}
