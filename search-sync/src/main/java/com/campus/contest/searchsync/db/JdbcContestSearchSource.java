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

public final class JdbcContestSearchSource
        implements ContestSearchSource, IncrementalContestSource {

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

    private final String jdbcUrl;
    private final String username;
    private final String password;

    public JdbcContestSearchSource(SyncSettings settings) {
        this.jdbcUrl = settings.getMysqlUrl();
        this.username = settings.getMysqlUsername();
        this.password = settings.getMysqlPassword();
    }

    @Override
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

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    private Long nullableLong(ResultSet resultSet, String column) throws SQLException {
        long value = resultSet.getLong(column);
        return resultSet.wasNull() ? null : value;
    }

    static LocalDateTime readLocalDateTime(ResultSet resultSet, String column)
            throws SQLException {
        return resultSet.getObject(column, LocalDateTime.class);
    }
}
