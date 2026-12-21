package com.campus.contest.searchsync.document;

import com.campus.contest.searchsync.elasticsearch.JsonSupport;
import com.campus.contest.searchsync.model.ContestSearchDocument;
import com.campus.contest.searchsync.model.ContestSearchRow;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 MySQL 搜索行到 ES 文档的映射契约。
 *
 * <p>核心检查：业务 ID 字符串化、状态数字转枚举名、时间补 +08:00、suggest 只包含
 * 竞赛名和届次名、未知数据库状态直接失败，避免把脏数据写入 strict mapping。</p>
 */
class ContestDocumentMapperTest {

    /** 用一份完整中文数据验证最终 JSON 字段名、类型、时间偏移和 suggest 内容。 */
    private final ContestDocumentMapper mapper = new ContestDocumentMapper();

    /** 完整中文竞赛/届次行应映射成 ES strict mapping 能接受的文档形状。 */
    @Test
    void mapsChineseCompetitionEditionToStrictDocumentShape() throws Exception {
        ContestSearchDocument document = mapper.map(new ContestSearchRow(
                2001L,
                1001L,
                "全国大学生数学建模竞赛",
                "CUMCM",
                "MATH_MODELING",
                "数学建模类",
                "NATIONAL",
                "中国工业与应用数学学会",
                "面向高校学生的数学建模实践竞赛。",
                "2026 年全国大学生数学建模竞赛",
                2026,
                1,
                "PUBLIC",
                5001L,
                null,
                null,
                LocalDateTime.of(2026, 9, 10, 23, 59, 59),
                LocalDateTime.of(2026, 9, 20, 23, 59, 59),
                LocalDateTime.of(2026, 12, 3, 10, 0)
        ));

        JsonNode json = JsonSupport.mapper().valueToTree(document);

        assertThat(json.path("edition_id").asText()).isEqualTo("2001");
        assertThat(json.path("contest_id").asText()).isEqualTo("1001");
        assertThat(json.path("status").asText()).isEqualTo("REGISTERING");
        assertThat(json.path("school_id").isNull()).isTrue();
        assertThat(json.path("register_deadline").asText())
                .isEqualTo("2026-09-10T23:59:59+08:00");
        assertThat(json.path("suggest").path("input").get(0).asText())
                .isEqualTo("全国大学生数学建模竞赛");
        assertThat(json.path("suggest").path("weight").asInt()).isEqualTo(10);
    }

    /** 数据库出现未登记状态码时必须失败，不能静默写入不可预期的 ES 状态。 */
    @Test
    void rejectsUnknownDatabaseStatus() {
        ContestSearchRow row = new ContestSearchRow(
                1L,
                1L,
                "竞赛",
                "CODE",
                null,
                null,
                "SCHOOL",
                null,
                null,
                "届次",
                2026,
                99,
                "DRAFT",
                null,
                null,
                null,
                null,
                null,
                null
        );

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> mapper.map(row))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported contest edition status");
    }
}
