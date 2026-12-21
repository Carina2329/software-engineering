package com.campus.contest.searchsync.canal;

import com.alibaba.otter.canal.client.CanalConnector;
import com.alibaba.otter.canal.client.CanalConnectors;
import com.alibaba.otter.canal.protocol.CanalEntry;
import com.alibaba.otter.canal.protocol.Message;
import com.campus.contest.searchsync.config.CanalSettings;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class CanalConnectorEventReader implements CanalEventReader {

    /** Canal 连接参数、过滤正则、批量大小和超时配置。 */
    private final CanalSettings settings;
    /** Connector 创建函数；生产环境用 CanalConnectors.newSingleConnector，测试可注入假对象。 */
    private final Supplier<CanalConnector> connectorSupplier;
    /** 当前 Canal Client 连接；connect 时创建，close 时置空。 */
    private CanalConnector connector;
    /** 是否已经成功 connect + subscribe，避免重复订阅。 */
    private boolean connected;

    public CanalConnectorEventReader(CanalSettings settings) {
        this(settings, () -> CanalConnectors.newSingleConnector(
                new InetSocketAddress(settings.host(), settings.port()),
                settings.destination(),
                settings.username() == null ? "" : settings.username(),
                settings.password()
        ));
    }

    CanalConnectorEventReader(
            CanalSettings settings,
            Supplier<CanalConnector> connectorSupplier
    ) {
        this.settings = settings;
        this.connectorSupplier = connectorSupplier;
    }

    @Override
    /** 同一实例只连接一次；重复调用不会创建第二个 Canal 会话。 */
    public void connect() {
        if (connected) {
            return;
        }
        connector = connectorSupplier.get();
        connector.connect();
        connector.subscribe(settings.filterRegex());
        connected = true;
    }

    @Override
    /** checkValid 由 Canal 客户端检查底层 socket 和连接状态。 */
    public boolean isConnected() {
        return connected && connector != null && connector.checkValid();
    }

    @Override
    /**
     * 取一批未 ACK 消息。
     *
     * <p>Canal 的 batchId 是整条 Message 的确认单位。一条 Message 中即使有
     * 多张表、多个 RowData，也要整批处理成功后再 ACK。</p>
     */
    public Optional<CanalBatch> getWithoutAck(Duration timeout) {
        requireConnected();
        Message message = connector.getWithoutAck(
                settings.batchSize(),
                timeout.toMillis(),
                TimeUnit.MILLISECONDS
        );
        if (message.getId() < 0 || message.getEntries().isEmpty()) {
            return Optional.empty();
        }
        List<CanalMutation> mutations = mapMutations(message);
        return Optional.of(new CanalBatch(
                message.getId(),
                mutations,
                message.getEntries().size()
        ));
    }

    @Override
    public void acknowledge(long batchId) {
        requireConnected();
        connector.ack(batchId);
    }

    @Override
    public void rollback(long batchId) {
        requireConnected();
        connector.rollback(batchId);
    }

    @Override
    public void close() {
        if (connector == null) {
            connected = false;
            return;
        }
        try {
            connector.disconnect();
        } finally {
            connected = false;
            connector = null;
        }
    }

    /**
     * 将 Canal protobuf 消息展开成便于测试的业务事件。
     *
     * <p>这里只处理 ROWDATA，跳过事务开始、结束和 DDL。后续同步只使用主键
     * 回查 MySQL，因此 before/after 不能直接当作完整 ES 文档。</p>
     */
    /**
     * 将一批 Canal protobuf Entry 展开成内部行事件列表。
     *
     * <p>只保留 ROWDATA 且非 DDL 的 RowData；before/after 的每一列都转换为
     * Map<String,String>，isNull 列保留为 null。任何一条解析失败都立即抛异常，
     * 由上层回滚整批，不能跳过坏事件继续消费。</p>
     */
    private List<CanalMutation> mapMutations(Message message) {
        List<CanalMutation> mutations = new ArrayList<>();
        for (CanalEntry.Entry entry : message.getEntries()) {
            if (entry.getEntryType() != CanalEntry.EntryType.ROWDATA) {
                continue;
            }
            CanalEntry.Header header = entry.getHeader();
            try {
                CanalEntry.RowChange rowChange = CanalEntry.RowChange.parseFrom(
                        entry.getStoreValue()
                );
                if (rowChange.getIsDdl()) {
                    continue;
                }
                for (CanalEntry.RowData rowData : rowChange.getRowDatasList()) {
                    Map<String, String> before = columns(rowData.getBeforeColumnsList());
                    Map<String, String> after = columns(rowData.getAfterColumnsList());
                    CanalEntry.EventType eventType = rowChange.getEventType();
                    mutations.add(new CanalMutation(
                            header.getSchemaName(),
                            header.getTableName(),
                            eventType,
                            before,
                            after,
                            header.getLogfileName(),
                            header.getLogfileOffset(),
                            Instant.ofEpochMilli(header.getExecuteTime()),
                            eventId(
                                    header.getLogfileName(),
                                    header.getLogfileOffset(),
                                    header.getTableName(),
                                    eventType,
                                    before,
                                    after
                            )
                    ));
                }
            } catch (Exception exception) {
                throw new IllegalStateException(
                        "Failed to parse Canal row event at "
                                + header.getLogfileName() + ":" + header.getLogfileOffset(),
                        exception
                );
            }
        }
        return List.copyOf(mutations);
    }

    /** 保留列名和值的映射，并把 isNull 列还原成 Java null；LinkedHashMap 保持列顺序。 */
    private Map<String, String> columns(List<CanalEntry.Column> columns) {
        Map<String, String> values = new LinkedHashMap<>();
        for (CanalEntry.Column column : columns) {
            values.put(column.getName(), column.getIsNull() ? null : column.getValue());
        }
        return values;
    }

    /**
     * 生成稳定事件标识：binlog 文件、偏移、表、类型和业务主键。
     * 它用于日志和 checkpoint 审计，文档幂等仍由 edition_id 保证。
     */
    private String eventId(
            String file,
            long offset,
            String table,
            CanalEntry.EventType eventType,
            Map<String, String> before,
            Map<String, String> after
    ) {
        String businessKey = businessKey(table, before, after);
        return file + ":" + offset + ":" + table + ":" + eventType + ":" + businessKey;
    }

    /**
     * 返回事件的业务主键。
     *
     * <p>当前监听的四张表都使用自增 id 作为主键；UPDATE/INSERT 通常有 after，
     * DELETE 没有 after 时回退到 before。</p>
     */
    private String businessKey(
            String table,
            Map<String, String> before,
            Map<String, String> after
    ) {
        return switch (table) {
            case "contest" -> first(after, before, "id");
            case "contest_edition" -> first(after, before, "id");
            case "sys_dict_type" -> first(after, before, "id");
            case "sys_dict_item" -> first(after, before, "id");
            default -> first(after, before, "id");
        };
    }

    /** 从 after 优先取值，其次 before；都取不到时返回 unknown 仅用于日志标识。 */
    private String first(
            Map<String, String> after,
            Map<String, String> before,
            String key
    ) {
        String value = after.get(key);
        if (value == null) {
            value = before.get(key);
        }
        return value == null ? "unknown" : value;
    }

    /** 所有拉取/确认操作前都必须确保连接已建立，否则直接失败而不是返回空批次。 */
    private void requireConnected() {
        if (!connected || connector == null) {
            throw new IllegalStateException("Canal connector is not connected");
        }
    }
}
