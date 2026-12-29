package com.eduroom.backend.config;

import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Đồng bộ lại bộ đếm identity của H2 ở profile dev khi file DB có sẵn dữ liệu vượt quá sequence.
 */
@Component
@Profile("dev")
public class H2SequenceSyncRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(H2SequenceSyncRunner.class);
    private final JdbcTemplate jdbcTemplate;

    public H2SequenceSyncRunner(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<Map<String, Object>> identityCols = jdbcTemplate.queryForList(
                "SELECT TABLE_NAME, COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS "
                        + "WHERE TABLE_SCHEMA = 'PUBLIC' AND IS_IDENTITY = 'YES'");
        for (Map<String, Object> row : identityCols) {
            String table = String.valueOf(row.get("TABLE_NAME"));
            String column = String.valueOf(row.get("COLUMN_NAME"));
            try {
                Long maxId = jdbcTemplate.queryForObject(
                        "SELECT COALESCE(MAX(\"" + column + "\"), 0) FROM \"" + table + "\"",
                        Long.class);
                long nextId = (maxId == null ? 0L : maxId) + 1L;
                jdbcTemplate.execute(
                        "ALTER TABLE \"" + table + "\" ALTER COLUMN \"" + column + "\" RESTART WITH " + nextId);
            } catch (Exception ex) {
                log.debug("Bỏ qua đồng bộ sequence cho {}.{}: {}", table, column, ex.getMessage());
            }
        }
    }
}
