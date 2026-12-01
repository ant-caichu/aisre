package com.example.skillagent.web;

import com.example.skillagent.skill.RefreshableSkillRepository;
import com.example.skillagent.skill.SkillSeeder;
import java.util.Map;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * 技能面板端点: 看(Nacos 上到底下载到了什么)/热刷/取 seed zip/手工触发 seed 发布。
 */
@RestController
@RequestMapping("/api/skills")
public class SkillAdminController {

    private final RefreshableSkillRepository repository;
    private final SkillSeeder seeder;

    public SkillAdminController(RefreshableSkillRepository repository, SkillSeeder seeder) {
        this.repository = repository;
        this.seeder = seeder;
    }

    @GetMapping
    public Mono<Map<String, Object>> list() {
        return Mono.fromCallable(() -> repository.view());
    }

    /** 强制重建仓库 delegate → 下一轮对话即用新技能内容(控制台改完技能点这个)。 */
    @PostMapping("/refresh")
    public Mono<Map<String, Object>> refresh() {
        return Mono.fromCallable(
                () -> {
                    repository.refresh();
                    return repository.view();
                });
    }

    /** 标准 skill zip, 可在 Nacos 控制台 AI Registry → Skill → Upload ZIP 手工发布。 */
    @GetMapping("/seed.zip")
    public ResponseEntity<byte[]> seedZip() {
        byte[] zip = seeder.seedZip();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"invoice_formatter.zip\"")
                .body(zip);
    }

    @PostMapping("/seed")
    public Mono<Map<String, Object>> seed() {
        return seeder.publishAsync()
                .map(
                        status -> {
                            repository.refresh();
                            return Map.<String, Object>of(
                                    "seed", status, "view", repository.view());
                        });
    }
}
