package com.hbsd.labselect.init;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 老库补列（结构升级）。
 *
 * <p>{@code schema.sql} 全部是 {@code CREATE TABLE IF NOT EXISTS}，已存在的表不会因为
 * 建表语句里多了一个字段就自动加上。线上库升级时若少了这一步，新代码一查该字段就会报
 * {@code Unknown column}，因此这里按 information_schema 比对后增量补列。</p>
 *
 * <p>只做「新增可空列 / 带默认值的列」，不修改、不删除既有列，可安全地每次启动执行。</p>
 */
@Slf4j
@Component
@Order(0)
@RequiredArgsConstructor
public class SchemaUpgradeInitializer implements ApplicationRunner {

    private final JdbcTemplate jdbc;

    @Override
    public void run(ApplicationArguments args) {
        ensureColumns("interview_results", Map.of(
                "promoted",
                "promoted TINYINT NOT NULL DEFAULT 0 COMMENT '1=由递补顺延录取'"));
    }

    private void ensureColumns(String table, Map<String, String> wanted) {
        List<String> existing;
        try {
            existing = jdbc.queryForList("""
                    SELECT column_name FROM information_schema.columns
                     WHERE table_schema = DATABASE() AND table_name = ?
                    """, String.class, table);
        } catch (Exception e) {
            log.warn("{} 表结构检查失败，跳过补列：{}", table, e.getMessage());
            return;
        }
        if (existing.isEmpty()) {
            // 表还没建出来（首次启动由 schema.sql 负责），无需补列
            return;
        }
        Map<String, String> missing = new LinkedHashMap<>();
        wanted.forEach((col, ddl) -> {
            if (!existing.contains(col)) {
                missing.put(col, ddl);
            }
        });
        missing.forEach((col, ddl) -> {
            try {
                jdbc.execute("ALTER TABLE " + table + " ADD COLUMN " + ddl);
                log.info("{} 表补列：{}", table, col);
            } catch (Exception e) {
                log.warn("{} 表补列 {} 失败：{}", table, col, e.getMessage());
            }
        });
    }
}
