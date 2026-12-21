package com.campus.contest.module.contest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "RUN_CONTEST_TRACK_MIGRATION_TESTS", matches = "true")
/** 使用真实 MySQL 验证旧赛题模式迁移、历史数据映射、预检阻断和清理顺序。 */
class ContestTrackMigrationMysqlTest {

    private static final String DATABASE_NAME = "contest_track_migration_content_test";
    private static final Path REPOSITORY_ROOT = Path.of("..").toAbsolutePath().normalize();
    private static final Path SQL_ROOT = REPOSITORY_ROOT.resolve("docs/sql");

    @Test
    /** 旧模式应迁移成新枚举，旧固定赛题需按启用/删除状态正确映射到新赛道模型。 */
    void migratesLegacyModesAndMapsActiveAndDeletedTopics() throws Exception {
        try (MigrationDatabase database = MigrationDatabase.create()) {
            database.executeBaseSchema();

            long presetUnlimitedId = database.insertEdition("preset-unlimited", "PRESET_UNLIMITED");
            long presetLimitedId = database.insertEdition("preset-limited", "PRESET_LIMITED");
            long selfProposedId = database.insertEdition("self-proposed", "SELF_PROPOSED");
            database.insertEdition("no-topic", "NO_TOPIC");

            long presetUnlimitedTopicId = database.insertLegacyTopic(
                    presetUnlimitedId, "旧固定赛题", 0
            );
            long presetLimitedTopicId = database.insertLegacyTopic(
                    presetLimitedId, "旧限额固定赛题", 0
            );
            long deletedTopicId = database.insertLegacyTopic(
                    selfProposedId, "已删除非预设旧赛题", 1
            );

            database.executeSqlFile("2026-11-29-contest-track-content-preflight.sql");
            database.executeSqlFile("2026-11-29-contest-track-content-foundation.sql");
            database.executeSqlFile("2026-11-29-contest-track-content-backfill.sql");

            Map<String, String> modes = database.defaultTrackModes();
            assertThat(modes)
                    .containsEntry("preset-unlimited", "PRESET_TOPICS")
                    .containsEntry("preset-limited", "PRESET_TOPICS")
                    .containsEntry("self-proposed", "SELF_PROPOSED")
                    .containsEntry("no-topic", "NO_TOPIC");

            Map<String, String> topics = database.legacyTopicMappings();
            assertThat(topics)
                    .containsEntry(
                            String.valueOf(presetUnlimitedTopicId),
                            "LEGACY-" + presetUnlimitedTopicId
                    )
                    .containsEntry(
                            String.valueOf(presetLimitedTopicId),
                            "LEGACY-" + presetLimitedTopicId
                    )
                    .containsEntry(String.valueOf(deletedTopicId), "LEGACY-" + deletedTopicId);
            assertThat(database.topicTrackIdNullable()).isEqualTo("NO");
            assertThat(database.mappedTopicCount()).isEqualTo(3);
            assertThat(database.enabledTopicsOutsidePresetCount()).isZero();
            assertThat(database.deletedTopicStillDeleted(deletedTopicId)).isTrue();
            assertThat(database.topicStatus(deletedTopicId)).isZero();
            database.executeSqlFile("2026-11-29-contest-track-content-cleanup.sql");
            assertThat(database.legacyTopicColumnCount()).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELF_PROPOSED", "NO_TOPIC"})
    /** 非 PRESET_TOPICS 模式仍有启用旧赛题时，迁移预检必须拒绝执行。 */
    void preflightRejectsActiveLegacyTopicUnderNonPresetMode(String topicMode)
            throws Exception {
        try (MigrationDatabase database = MigrationDatabase.create()) {
            database.executeBaseSchema();
            long editionId = database.insertEdition("non-preset-" + topicMode, topicMode);
            database.insertLegacyTopic(editionId, "非法启用固定赛题", 0);

            assertThatThrownBy(() -> database.executeSqlFile(
                    "2026-11-29-contest-track-content-preflight.sql"
            )).isInstanceOf(SQLException.class)
                    .hasMessageContaining("non-preset edition mode");
        }
    }

    @Test
    /** 已删除旧题无法找到有效届次映射时，预检必须阻断而不是丢数据。 */
    void preflightRejectsDeletedTopicWithNoActiveEditionMapping() throws Exception {
        try (MigrationDatabase database = MigrationDatabase.create()) {
            database.executeBaseSchema();
            database.execute("""
                    INSERT INTO contest_topic (
                      edition_id, topic_name, deleted, created_by
                    ) VALUES (999999, '无法映射的已删除赛题', 1, 1)
                    """);

            assertThatThrownBy(() -> database.executeSqlFile(
                    "2026-11-29-contest-track-content-preflight.sql"
            )).isInstanceOf(SQLException.class)
                    .hasMessageContaining("active edition default track");
        }
    }

    @Test
    /** 存在独立选题评审旧数据时，迁移预检必须拒绝继续。 */
    void preflightRejectsLegacyIndependentTopicReviewRows() throws Exception {
        try (MigrationDatabase database = MigrationDatabase.create()) {
            database.executeBaseSchema();
            database.execute("""
                    CREATE TABLE team_topic_application (
                      id BIGINT NOT NULL AUTO_INCREMENT,
                      team_id BIGINT NOT NULL,
                      PRIMARY KEY (id)
                    )
                    """);
            database.execute("""
                    INSERT INTO team_topic_application (team_id) VALUES (1)
                    """);

            assertThatThrownBy(() -> database.executeSqlFile(
                    "2026-11-29-contest-track-content-preflight.sql"
            )).isInstanceOf(SQLException.class)
                    .hasMessageContaining("team_topic_application");
        }
    }

    @Test
    /** 清理脚本在发现独立评审行时必须先中止，不能提前删除权限菜单。 */
    void cleanupAbortsBeforeDeletingPermissionsWhenIndependentReviewRowsExist()
            throws Exception {
        try (MigrationDatabase database = MigrationDatabase.create()) {
            database.executeBaseSchema();
            database.executeSqlFile("2026-11-29-contest-track-content-preflight.sql");
            database.executeSqlFile("2026-11-29-contest-track-content-foundation.sql");
            database.execute("""
                    CREATE TABLE team_topic_application (
                      id BIGINT NOT NULL AUTO_INCREMENT,
                      team_id BIGINT NOT NULL,
                      PRIMARY KEY (id)
                    )
                    """);
            database.execute("""
                    INSERT INTO team_topic_application (team_id) VALUES (1)
                    """);
            database.execute("""
                    INSERT INTO sys_menu (
                      menu_name, menu_type, perms, created_by, deleted, version
                    ) VALUES ('旧选题权限', 3, 'team:topic:select', 1, 0, 0)
                    """);

            assertThatThrownBy(() -> database.executeSqlFile(
                    "2026-11-29-contest-track-content-cleanup.sql"
            )).isInstanceOf(SQLException.class)
                    .hasMessageContaining("team_topic_application");
            assertThat(database.countPermission("team:topic:select")).isEqualTo(1);
        }
    }

    private static final class MigrationDatabase implements AutoCloseable {

        private final Connection connection;

        private MigrationDatabase(Connection connection) {
            this.connection = connection;
        }

        static MigrationDatabase create() throws Exception {
            String configuredUrl = environment(
                    "CONTEST_TRACK_TEST_DB_URL",
                    "jdbc:mysql://localhost:3306/contest_track_migration"
                            + "?useUnicode=true&characterEncoding=utf8"
                            + "&serverTimezone=Asia/Shanghai"
                            + "&allowPublicKeyRetrieval=true&useSSL=false"
            );
            String username = environment("CONTEST_TRACK_TEST_DB_USERNAME", "root");
            String password = environment("CONTEST_TRACK_TEST_DB_PASSWORD", "root123");

            try (Connection admin = DriverManager.getConnection(
                    configuredUrl, username, password
            )) {
                try (Statement statement = admin.createStatement()) {
                    statement.execute("DROP DATABASE IF EXISTS " + DATABASE_NAME);
                    statement.execute(
                            "CREATE DATABASE " + DATABASE_NAME
                                    + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
                    );
                }
            }

            return new MigrationDatabase(DriverManager.getConnection(
                    replaceDatabase(configuredUrl, DATABASE_NAME), username, password
            ));
        }

        void executeBaseSchema() throws Exception {
            executeSqlFile("2026-11-08-contest-db-base.sql");
            executeSqlFile("2026-11-24-team-registration-foundation.sql");
            executeSqlFile("2026-11-28-contest-category-foundation.sql");
        }

        long insertEdition(String name, String topicMode) throws Exception {
            String sql = """
                    INSERT INTO contest_edition (
                      contest_id, owner_org_id, edition_name, year, level, school_id,
                      status, topic_mode, visibility, created_by
                    ) VALUES (1, 1, ?, 2026, 'SCHOOL', 1, 0, ?, 'DRAFT', 1)
                    """;
            try (PreparedStatement statement = connection.prepareStatement(
                    sql, Statement.RETURN_GENERATED_KEYS
            )) {
                statement.setString(1, name);
                statement.setString(2, topicMode);
                statement.executeUpdate();
                return generatedId(statement);
            }
        }

        long insertLegacyTopic(long editionId, String name, int deleted) throws Exception {
            String sql = """
                    INSERT INTO contest_topic (
                      edition_id, topic_name, direction, tech_requirement,
                      max_teams, chosen_count, deleted, created_by
                    ) VALUES (?, ?, '方向', '技术说明', NULL, 0, ?, 1)
                    """;
            try (PreparedStatement statement = connection.prepareStatement(
                    sql, Statement.RETURN_GENERATED_KEYS
            )) {
                statement.setLong(1, editionId);
                statement.setString(2, name);
                statement.setInt(3, deleted);
                statement.executeUpdate();
                return generatedId(statement);
            }
        }

        Map<String, String> defaultTrackModes() throws Exception {
            Map<String, String> result = new LinkedHashMap<>();
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("""
                         SELECT edition.edition_name, track.topic_mode
                           FROM contest_edition edition
                           JOIN contest_track track
                             ON track.edition_id = edition.id
                            AND track.is_default = 1
                          ORDER BY edition.id
                         """)) {
                while (rows.next()) {
                    result.put(rows.getString(1), rows.getString(2));
                }
            }
            return result;
        }

        Map<String, String> legacyTopicMappings() throws Exception {
            Map<String, String> result = new LinkedHashMap<>();
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("""
                         SELECT id, topic_code
                           FROM contest_topic
                          WHERE track_id IS NOT NULL
                          ORDER BY id
                         """)) {
                while (rows.next()) {
                    result.put(rows.getString(1), rows.getString(2));
                }
            }
            return result;
        }

        String topicTrackIdNullable() throws Exception {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("""
                         SELECT IS_NULLABLE
                           FROM information_schema.columns
                          WHERE table_schema = DATABASE()
                            AND table_name = 'contest_topic'
                            AND column_name = 'track_id'
                         """)) {
                rows.next();
                return rows.getString(1);
            }
        }

        int mappedTopicCount() throws Exception {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("""
                         SELECT COUNT(*)
                           FROM contest_topic
                          WHERE track_id IS NOT NULL
                            AND topic_code LIKE 'LEGACY-%'
                         """)) {
                rows.next();
                return rows.getInt(1);
            }
        }

        int enabledTopicsOutsidePresetCount() throws Exception {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("""
                         SELECT COUNT(*)
                           FROM contest_topic topic
                           JOIN contest_track track ON track.id = topic.track_id
                          WHERE topic.deleted = 0
                            AND topic.status = 1
                            AND track.topic_mode <> 'PRESET_TOPICS'
                         """)) {
                rows.next();
                return rows.getInt(1);
            }
        }

        int topicStatus(long topicId) throws Exception {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT status FROM contest_topic WHERE id = ?"
            )) {
                statement.setLong(1, topicId);
                try (ResultSet rows = statement.executeQuery()) {
                    rows.next();
                    return rows.getInt(1);
                }
            }
        }

        int countPermission(String permission) throws Exception {
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT COUNT(*)
                      FROM sys_menu
                     WHERE perms = ?
                       AND deleted = 0
                    """)) {
                statement.setString(1, permission);
                try (ResultSet rows = statement.executeQuery()) {
                    rows.next();
                    return rows.getInt(1);
                }
            }
        }

        int legacyTopicColumnCount() throws Exception {
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("""
                         SELECT COUNT(*)
                           FROM information_schema.columns
                          WHERE table_schema = DATABASE()
                            AND (
                              (table_name = 'team' AND column_name = 'topic_id')
                              OR (table_name = 'contest_topic' AND column_name IN (
                                'edition_id', 'direction', 'difficulty',
                                'tech_requirement', 'max_teams', 'chosen_count'
                              ))
                              OR (table_name = 'contest_edition' AND column_name IN (
                                'topic_mode', 'topic_review_required',
                                'topic_allocation_mode', 'topic_change_limit'
                              ))
                            )
                         """)) {
                rows.next();
                return rows.getInt(1);
            }
        }

        boolean deletedTopicStillDeleted(long topicId) throws Exception {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT deleted FROM contest_topic WHERE id = ?"
            )) {
                statement.setLong(1, topicId);
                try (ResultSet rows = statement.executeQuery()) {
                    rows.next();
                    return rows.getInt(1) == 1;
                }
            }
        }

        void execute(String sql) throws Exception {
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }

        void executeSqlFile(String fileName) throws Exception {
            executeSqlScript(connection, SQL_ROOT.resolve(fileName));
        }

        @Override
        public void close() throws Exception {
            connection.close();
        }
    }

    private static void executeSqlScript(Connection connection, Path script) throws Exception {
        String delimiter = ";";
        StringBuilder pending = new StringBuilder();
        for (String line : Files.readAllLines(script, StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (trimmed.regionMatches(true, 0, "DELIMITER ", 0, "DELIMITER ".length())) {
                if (!hasExecutableSql(pending)) {
                    pending.setLength(0);
                } else {
                    throw new IllegalStateException("Incomplete SQL before DELIMITER in " + script);
                }
                delimiter = trimmed.substring("DELIMITER ".length()).trim();
                continue;
            }
            pending.append(line).append('\n');
            String sql = pending.toString().stripTrailing();
            if (!sql.endsWith(delimiter)) {
                continue;
            }
            sql = sql.substring(0, sql.length() - delimiter.length()).strip();
            if (!sql.isBlank()) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(sql);
                }
            }
            pending.setLength(0);
        }
        if (hasExecutableSql(pending)) {
            throw new IllegalStateException("Incomplete SQL at end of " + script);
        }
    }

    private static boolean hasExecutableSql(StringBuilder pending) {
        return pending.toString().lines()
                .map(String::trim)
                .filter(line -> !line.isBlank())
                .anyMatch(line -> !line.startsWith("--"));
    }

    private static String replaceDatabase(String url, String databaseName) {
        int queryStart = url.indexOf('?');
        int pathStart = url.lastIndexOf('/', queryStart < 0 ? url.length() : queryStart);
        String query = queryStart < 0 ? "" : url.substring(queryStart);
        return url.substring(0, pathStart + 1) + databaseName + query;
    }

    private static long generatedId(PreparedStatement statement) throws Exception {
        try (ResultSet keys = statement.getGeneratedKeys()) {
            if (!keys.next()) {
                throw new IllegalStateException("Generated ID is missing");
            }
            return keys.getLong(1);
        }
    }

    private static String environment(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
