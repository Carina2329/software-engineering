package com.campus.contest.searchsync.db;

import com.campus.contest.searchsync.config.SyncSettings;
import com.campus.contest.searchsync.model.ContestSearchRow;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 基于 JDBC 的 MySQL 搜索数据源。
 *
 * <p>全量同步按 edition_id 做 keyset 分页；增量同步按业务主键回查单届、某竞赛全部届次
 * 或全部有效届次。所有查询都遵循同一个有效条件：届次 deleted=0 且竞赛 deleted=0，
 * 分类展示名通过字典左连接取得。</p>
 *
 * <p>search-sync 是独立进程，不共用后端 Spring 的 Hikari 连接池；每次查询用短连接
 * 执行完即关闭，避免长时间持有事务。</p>
 */
public final class JdbcContestSearchSource
        implements ContestSearchSource, IncrementalContestSource {

    // 文档粒度是“有效届次 + 有效竞赛”，分类展示名通过字典左连接取得。
    private static final String COUNT_SQL = """
            SELECT COUNT(*)
            FROM contest_edition e
            JOIN contest c ON c.id = e.contest_id
            WHERE e.deleted = 0
              AND c.deleted = 0
            """;

    private static final String DOCUMENT_SELECT = """
            SELECT
                e.id AS edition_id,
                e.contest_id,
                c.contest_name,
                c.series_code,
                c.category,
                di.item_label AS category_name,
                e.level,
                c.organizer,
                c.intro,
                e.edition_name,
                e.year,
                e.status,
                e.visibility,
                e.owner_org_id,
                e.school_id,
                e.province_code,
                e.register_deadline,
                e.work_deadline,
                GREATEST(
                    COALESCE(c.updated_at, e.updated_at),
                    COALESCE(e.updated_at, c.updated_at)
                ) AS updated_at
            FROM contest_edition e
            JOIN contest c ON c.id = e.contest_id
            LEFT JOIN sys_dict_type dt
              ON dt.dict_code = 'CONTEST_CATEGORY'
             AND dt.deleted = 0
            LEFT JOIN sys_dict_item di
              ON di.dict_type_id = dt.id
             AND di.item_value = c.category
             AND di.deleted = 0
            """;

    private static final String PAGE_SQL = DOCUMENT_SELECT + """
            WHERE e.deleted = 0
              AND c.deleted = 0
              AND e.id > ?
            ORDER BY e.id
            LIMIT ?
            """;

    private static final String EDITION_SQL = DOCUMENT_SELECT + """
            WHERE e.deleted = 0
              AND c.deleted = 0
              AND e.id = ?
            """;

    private static final String CONTEST_EDITIONS_SQL = DOCUMENT_SELECT + """
            WHERE e.deleted = 0
              AND c.deleted = 0
              AND e.contest_id = ?
            ORDER BY e.id
            """;

    private static final String ALL_ACTIVE_EDITIONS_SQL = DOCUMENT_SELECT + """
            WHERE e.deleted = 0
              AND c.deleted = 0
            ORDER BY e.id
            """;

    private static final String CONTEST_EDITION_IDS_SQL = """
            SELECT id
            FROM contest_edition
            WHERE contest_id = ?
            ORDER BY id
            """;

    /** MySQL JDBC URL，由 SyncSettings 从环境变量读取。 */
    private final String jdbcUrl;
    /** MySQL 用户名。 */
    private final String username;
    /** MySQL 密码；仅用于 DriverManager.getConnection，不写日志。 */
    private final String password;

    public JdbcContestSearchSource(SyncSettings settings) {
        this.jdbcUrl = settings.getMysqlUrl();
        this.username = settings.getMysqlUsername();
        this.password = settings.getMysqlPassword();
    }

    @Override
    /** 全量与 ES 数量校验使用同一统计口径：连接有效竞赛和有效届次。 */
    public long count() {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(COUNT_SQL);
             ResultSet resultSet = statement.executeQuery()) {
            resultSet.next();
            return resultSet.getLong(1);
        } catch (SQLException exception) {
            throw new IllegalStateException("Failed to count MySQL contest editions", exception);
        }
    }

    @Override
    /**
     * keyset 分页读取。条件是 e.id > lastId，而不是 OFFSET，
     * 因此每次查询都能利用主键索引并保持稳定顺序。
     */
    public List<ContestSearchRow> fetchAfter(long editionIdExclusive, int limit) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(PAGE_SQL)) {
            statement.setLong(1, editionIdExclusive);
            statement.setInt(2, limit);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<ContestSearchRow> rows = new ArrayList<>(limit);
                while (resultSet.next()) {
                    rows.add(mapRow(resultSet));
                }
                return rows;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Failed to read MySQL contest editions", exception);
        }
    }

    @Override
    /** 届次新增/修改事件使用它回查一篇完整文档。 */
    public Optional<ContestSearchRow> findEdition(long editionId) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(EDITION_SQL)) {
            statement.setLong(1, editionId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next()
                        ? Optional.of(mapRow(resultSet))
                        : Optional.empty();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(
                    "Failed to read contest edition " + editionId,
                    exception
            );
        }
    }

    @Override
    /** 竞赛主档变化会重建该竞赛下全部仍有效届次。 */
    public List<ContestSearchRow> findEditionsByContest(long contestId) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(CONTEST_EDITIONS_SQL)) {
            statement.setLong(1, contestId);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<ContestSearchRow> rows = new ArrayList<>();
                while (resultSet.next()) {
                    rows.add(mapRow(resultSet));
                }
                return List.copyOf(rows);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(
                    "Failed to read editions for contest " + contestId,
                    exception
            );
        }
    }

    @Override
    /**
     * 返回该竞赛下仍然存在于表中的 edition_id；计划器用它和 activeIds 比较，
     * 对已经失效或删除的文档生成 delete 动作。
     */
    public List<Long> findEditionIdsByContestIncludingDeleted(long contestId) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(CONTEST_EDITION_IDS_SQL)) {
            statement.setLong(1, contestId);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<Long> editionIds = new ArrayList<>();
                while (resultSet.next()) {
                    editionIds.add(resultSet.getLong(1));
                }
                return List.copyOf(editionIds);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(
                    "Failed to read edition ids for contest " + contestId,
                    exception
            );
        }
    }

    @Override
    /** 分类字典变化会影响所有文档的 category_name，因此需要全量重建。 */
    public List<ContestSearchRow> findAllActiveEditions() {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(ALL_ACTIVE_EDITIONS_SQL);
             ResultSet resultSet = statement.executeQuery()) {
            List<ContestSearchRow> rows = new ArrayList<>();
            while (resultSet.next()) {
                rows.add(mapRow(resultSet));
            }
            return List.copyOf(rows);
        } catch (SQLException exception) {
            throw new IllegalStateException("Failed to read active contest editions", exception);
        }
    }

    /** 把 JDBC 列转换成同步模块的内部行模型，状态暂时保持数字。 */
    /**
     * 把 JDBC 结果集的当前行转换为内部行模型。
     *
     * <p>这里故意保留数据库状态整数值和 LocalDateTime，不在数据访问层做业务语义转换；
     * 状态码→枚举名、时间→+08:00 OffsetDateTime 统一由 ContestDocumentMapper 处理。</p>
     */
    private ContestSearchRow mapRow(ResultSet resultSet) throws SQLException {
        return new ContestSearchRow(
                resultSet.getLong("edition_id"),
                resultSet.getLong("contest_id"),
                resultSet.getString("contest_name"),
                resultSet.getString("series_code"),
                resultSet.getString("category"),
                resultSet.getString("category_name"),
                resultSet.getString("level"),
                resultSet.getString("organizer"),
                resultSet.getString("intro"),
                resultSet.getString("edition_name"),
                resultSet.getInt("year"),
                resultSet.getInt("status"),
                resultSet.getString("visibility"),
                nullableLong(resultSet, "owner_org_id"),
                nullableLong(resultSet, "school_id"),
                resultSet.getString("province_code"),
                readLocalDateTime(resultSet, "register_deadline"),
                readLocalDateTime(resultSet, "work_deadline"),
                readLocalDateTime(resultSet, "updated_at")
        );
    }

    /** 每次操作创建独立连接，避免长时间持有连接造成事务和状态污染。 */
    private Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    /** 区分 SQL NULL 和数字 0；组织 ID、学校 ID 不能用 0 代替 null。 */
    private Long nullableLong(ResultSet resultSet, String column) throws SQLException {
        long value = resultSet.getLong(column);
        return resultSet.wasNull() ? null : value;
    }

    /**
     * 强制按 LocalDateTime 读取，防止驱动把 MySQL DATETIME 先转成 Timestamp，
     * 再根据 JVM 默认时区产生偏移。
     */
    static LocalDateTime readLocalDateTime(ResultSet resultSet, String column)
            throws SQLException {
        return resultSet.getObject(column, LocalDateTime.class);
    }
}
