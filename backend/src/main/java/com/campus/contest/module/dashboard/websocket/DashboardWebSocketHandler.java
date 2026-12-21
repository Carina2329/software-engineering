package com.campus.contest.module.dashboard.websocket;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.dashboard.dto.DashboardTicket;
import com.campus.contest.module.dashboard.service.DashboardAccessService;
import com.campus.contest.module.dashboard.service.DashboardOverviewService;
import com.campus.contest.module.dashboard.service.DashboardTicketService;
import com.campus.contest.module.dashboard.vo.DashboardOverviewVO;
import com.campus.contest.module.dashboard.vo.DashboardWebSocketMessage;
import com.campus.contest.security.AuthSession;
import com.campus.contest.security.AuthSessionService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数字大屏 WebSocket 连接处理器。
 *
 * <p>负责数字大屏实时推送的完整连接生命周期：握手建立后消费一次性票据、
 * 校验登录会话与数字大屏访问权限、注册在线连接；随后由定时任务聚合最新总览
 * 快照并广播给所有在线连接；每次广播前逐连接复核会话与权限；连接关闭或传输
 * 异常时从在线表移除。</p>
 *
 * <p>设计边界：HTTP 握手阶段无法携带 Authorization 请求头，因此 WebSocket
 * 安全链对握手放行，真正的身份校验延迟到 {@link #afterConnectionEstablished}
 * 中通过一次性票据完成。票据本身只证明“谁在何时申请了连接”，不会替代会话
 * 有效期和权限判断；广播期间会持续复核，权限或会话失效时主动关闭连接。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DashboardWebSocketHandler extends TextWebSocketHandler {

    /** 票据缺失、已被消费或对应登录会话已失效时使用的自定义关闭码 4401。 */
    private static final CloseStatus INVALID_TICKET = new CloseStatus(4401, "票据或会话无效");
    /** 登录会话有效但缺少数字大屏功能权限或数据范围不再是 GLOBAL 时使用的关闭码 4403。 */
    private static final CloseStatus FORBIDDEN = new CloseStatus(4403, "数字大屏权限或数据范围失效");
    /** 票据服务、权限快照或快照聚合依赖不可用时使用的关闭码 1013（服务稍后重试）。 */
    private static final CloseStatus SERVICE_UNAVAILABLE = new CloseStatus(1013, "数字大屏服务暂不可用");
    /** 连接建立时写入 WebSocket 会话属性的用户 ID 键，供广播前复核使用。 */
    private static final String USER_ID_ATTRIBUTE = "dashboardUserId";
    /** 连接建立时写入 WebSocket 会话属性的登录会话 ID 键，供广播前复核使用。 */
    private static final String SESSION_ID_ATTRIBUTE = "dashboardSessionId";

    private final DashboardTicketService ticketService;
    private final DashboardAccessService accessService;
    private final DashboardOverviewService overviewService;
    private final AuthSessionService authSessionService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    /** 当前已通过校验并保持在线的 WebSocket 连接，键为容器分配的 WebSocket 会话 ID。 */
    private final Map<String, WebSocketSession> connections = new ConcurrentHashMap<>();

    /**
     * 连接建立后的鉴权与注册入口。
     *
     * <p>按以下顺序执行：从握手 URI 中提取一次性票据并原子消费 → 校验票据对应
     * 的登录会话仍然存在且未过期 → 校验当前用户仍具备数字大屏功能权限和 GLOBAL
     * 数据范围 → 写入会话属性并登记到在线表 → 发送 CONNECTED 确认消息。任一步
     * 失败都会按失败类型选择关闭码并终止连接，不会进入广播列表。</p>
     *
     * <p>票据在第一步就被消费，因此即使后续会话或权限校验失败，同一票据也不能
     * 被重放；客户端需要重新调用签发接口获取新票据。</p>
     */
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        // 声明票据变量，保存从握手 URI 中消费到的一次性连接票据。
        Optional<DashboardTicket> ticket;
        // 第一步：从握手 URI 提取票据并原子消费，消费失败按异常类型关闭连接。
        try {
            // 消费票据时可能因 Redis 不可用抛出 BizException，需要映射为服务暂不可用关闭码。
            ticket = ticketService.consume(extractTicket(session.getUri()));
        } catch (BizException exception) {
            // 票据消费依赖异常（如 Redis 不可用）需要映射为对应关闭码并结束握手。
            closeConnection(session, closeStatusFor(exception));
            // 鉴权失败，直接结束连接建立流程。
            return;
        }
        // 票据不存在、已过期或已被消费时，视为无效票据。
        if (ticket.isEmpty()) {
            // 以 4401 关闭码拒绝连接，提示客户端重新申请票据。
            closeConnection(session, INVALID_TICKET);
            // 结束处理，不进入后续会话和权限校验。
            return;
        }

        // 第二步：票据有效后，继续校验底层登录会话与数字大屏权限。
        try {
            // 票据只是连接凭证，仍需确认底层登录会话未被注销或过期。
            if (!hasValidSession(ticket.get())) {
                // 会话已注销、过期或不属于票据用户，按无效票据关闭。
                closeConnection(session, INVALID_TICKET);
                // 结束处理，不注册在线连接。
                return;
            }
            // 再次确认功能权限与 GLOBAL 数据范围，避免用旧票据绕过权限变更。
            accessService.requireAccess(ticket.get().userId());
        } catch (BizException exception) {
            // 权限校验抛出的业务异常按功能权限/数据范围错误映射关闭码。
            closeConnection(session, closeStatusFor(exception));
            // 权限校验未通过，结束处理。
            return;
        } catch (RuntimeException exception) {
            // 非业务运行时异常（如权限快照加载故障）视为服务暂不可用。
            log.warn("数字大屏连接校验失败: {}", exception.getClass().getSimpleName());
            // 以 1013 关闭连接，让客户端稍后重连。
            closeConnection(session, SERVICE_UNAVAILABLE);
            // 结束处理，不注册在线连接。
            return;
        }

        // 保存身份信息到 WebSocket 会话属性，广播前复核时无需再次解析票据。
        session.getAttributes().put(USER_ID_ATTRIBUTE, ticket.get().userId());
        // 同样记录登录会话 ID，供广播前复核会话是否仍然有效。
        session.getAttributes().put(SESSION_ID_ATTRIBUTE, ticket.get().sessionId());
        // 把已通过校验的连接加入在线表，后续定时广播会遍历此表。
        connections.put(session.getId(), session);
        // 第三步：向客户端发送 CONNECTED 确认消息，告知连接已就绪。
        try {
            // 构造带当前业务时区的 CONNECTED 消息并序列化为 JSON。
            String connected = objectMapper.writeValueAsString(
                    DashboardWebSocketMessage.connected(now())
            );
            // 通过同步发送方法把确认消息写回当前 WebSocket 连接。
            sendText(session, connected);
            // 记录连接建立成功日志，仅包含 WebSocket 会话 ID。
            log.info("数字大屏连接建立: webSocketSessionId={}", session.getId());
        } catch (IOException exception) {
            // 确认消息发送失败说明连接已不可用，直接关闭当前连接。
            log.warn("数字大屏连接确认消息发送失败: {}", exception.getClass().getSimpleName());
            // 以服务器错误关闭码结束连接，并触发后续清理。
            closeConnection(session, CloseStatus.SERVER_ERROR);
        }
    }

    /**
     * 定时聚合最新总览快照并广播给所有在线连接。
     *
     * <p>固定频率每 30 秒执行一次，首次延迟 30 秒，避免应用启动时立即触发。
     * 没有在线连接时直接跳过，不做任何数据库聚合。</p>
     *
     * <p>失败语义：快照聚合或序列化失败属于全局性依赖故障，会关闭所有在线连接并
     * 让客户端按 1013 重连；单个连接发送失败只关闭该连接，不影响其他连接继续
     * 接收后续广播。每次发送前都会逐连接复核会话与权限，权限被撤销的连接会在
     * 本轮被关闭而不是收到数据。</p>
     */
    @Scheduled(fixedRate = 30_000, initialDelay = 30_000)
    public void broadcastNow() {
        // 当前没有任何在线连接时，本轮广播直接跳过，避免无意义的数据库统计。
        if (connections.isEmpty()) {
            // 没有订阅者，不执行后续快照聚合。
            return;
        }
        // 声明总览快照变量，供所有在线连接共享。
        DashboardOverviewVO overview;
        // 声明序列化后的 JSON 消息体，避免在循环中重复序列化。
        String payload;
        // 聚合最新快照并序列化为 WebSocket 广播消息，失败会影响所有连接。
        try {
            // 所有连接共享同一份快照，避免每个连接重复查询数据库。
            overview = overviewService.buildSnapshot();
            // 把总览快照包装成带类型标识的广播消息并序列化为 JSON 字符串。
            payload = objectMapper.writeValueAsString(DashboardWebSocketMessage.overview(overview));
        } catch (RuntimeException | JsonProcessingException exception) {
            // 快照聚合或序列化失败属于全局依赖故障，需要通知所有在线连接。
            log.warn("数字大屏快照聚合或序列化失败: {}", exception.getClass().getSimpleName());
            // 关闭全部在线连接，让客户端按 1013 服务暂不可用码稍后重连。
            connections.values().forEach(session -> closeConnection(session, SERVICE_UNAVAILABLE));
            // 本轮广播失败，直接结束。
            return;
        }

        // 逐个在线连接推送同一份快照消息。
        for (WebSocketSession session : connections.values()) {
            // 发送前复核会话有效性与数字大屏权限，失效连接会被直接关闭并跳过发送。
            if (!revalidate(session)) {
                // 复核未通过（会话失效或权限被撤销）时跳过发送，连接已在复核中关闭。
                continue;
            }
            // 向当前连接发送已序列化的快照消息。
            try {
                // 发送时若连接已关闭或写入失败会抛出 IOException，由下方捕获处理。
                sendText(session, payload);
            } catch (IOException exception) {
                // 单个连接发送失败只影响该连接，继续处理其他在线连接。
                log.warn(
                        "数字大屏广播失败: webSocketSessionId={}, error={}",
                        session.getId(),
                        exception.getClass().getSimpleName()
                );
                // 关闭发送失败的连接，并从在线表移除。
                closeConnection(session, CloseStatus.SERVER_ERROR);
            }
        }
    }

    /**
     * 连接关闭回调：从在线表移除连接并记录关闭码。
     *
     * <p>无论连接是正常关闭还是被服务端主动关闭，都会经过此回调完成清理，
     * 保证在线表不残留已关闭会话。</p>
     */
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        // 从在线表移除该连接，确保后续广播不再向已关闭会话发送数据。
        connections.remove(session.getId());
        // 记录连接关闭日志，包含 WebSocket 会话 ID 和关闭码。
        log.info(
                "数字大屏连接关闭: webSocketSessionId={}, closeCode={}",
                session.getId(),
                status.getCode()
        );
    }

    /**
     * 传输层异常回调：移除在线登记并以服务器错误关闭连接。
     *
     * <p>传输异常通常意味着底层连接已不可用，这里只记录异常类型而不输出消息
     * 内容，避免潜在敏感信息进入日志。</p>
     */
    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        // 传输层已异常，先从在线表移除，避免广播继续尝试写入。
        connections.remove(session.getId());
        // 只记录异常类型，避免异常消息内容泄露敏感信息。
        log.warn(
                "数字大屏传输异常: webSocketSessionId={}, error={}",
                session.getId(),
                exception.getClass().getSimpleName()
        );
        // 以服务器错误关闭码清理底层连接。
        closeConnection(session, CloseStatus.SERVER_ERROR);
    }

    /**
     * 广播前对单个连接执行会话与权限复核。
     *
     * <p>先校验登录会话仍有效，再校验数字大屏功能权限和 GLOBAL 数据范围。
     * 复核通过返回 {@code true} 允许发送；任一校验失败会关闭连接并返回
     * {@code false}。依赖异常按服务暂不可用关闭，避免在依赖故障时误判为权限失效。</p>
     */
    private boolean revalidate(WebSocketSession session) {
        // 从连接建立时写入的会话属性中取出用户 ID。
        Long userId = (Long) session.getAttributes().get(USER_ID_ATTRIBUTE);
        // 取出登录会话 ID，用于复核会话是否仍然有效。
        String sessionId = (String) session.getAttributes().get(SESSION_ID_ATTRIBUTE);
        // 用取出的身份信息构造临时票据对象，复用会话校验逻辑。
        DashboardTicket identity = new DashboardTicket(userId, sessionId);
        // 依次复核登录会话和数字大屏权限，任一失败即关闭连接。
        try {
            // 登录会话已注销、过期或用户不匹配时，连接不再可信。
            if (!hasValidSession(identity)) {
                // 以 4401 关闭失效连接。
                closeConnection(session, INVALID_TICKET);
                // 告知广播循环跳过该连接。
                return false;
            }
            // 重新加载权限快照和组织范围，确认仍有 dashboard:view 且范围为 GLOBAL。
            accessService.requireAccess(userId);
            // 会话与权限均有效，允许本轮广播发送。
            return true;
        } catch (BizException exception) {
            // 权限校验业务异常按错误码映射关闭码（如权限撤销为 4403）。
            closeConnection(session, closeStatusFor(exception));
            // 复核未通过，跳过本轮发送。
            return false;
        } catch (RuntimeException exception) {
            // 非业务运行时异常视为依赖故障，不误判为权限失效。
            log.warn("数字大屏连接复核失败: {}", exception.getClass().getSimpleName());
            // 以 1013 服务暂不可用关闭连接。
            closeConnection(session, SERVICE_UNAVAILABLE);
            // 复核失败，跳过本轮发送。
            return false;
        }
    }

    /**
     * 校验票据对应的登录会话仍然有效且属于同一用户。
     *
     * <p>校验条件：会话在会话存储中存在、会话归属用户与票据用户一致、并且
     * 刷新令牌未过期（{@code refreshExpiresAt} 为空时视为不限制过期）。
     * 会话被注销、过期或用户不匹配都会返回 {@code false}。</p>
     */
    private boolean hasValidSession(DashboardTicket ticket) {
        // 用户 ID 或会话 ID 缺失时无法校验会话归属，直接视为无效。
        if (ticket.userId() == null || ticket.sessionId() == null) {
            // 身份信息不完整，判定会话无效。
            return false;
        }
        // 从会话存储查询票据对应的登录会话，已注销或过期时可能为空。
        Optional<AuthSession> authSession = authSessionService.find(ticket.sessionId());
        // 只有会话存在、归属用户一致且刷新令牌未过期时才认为会话有效。
        return authSession.isPresent()
                // 会话归属用户必须与票据用户一致，防止会话 ID 被冒用。
                && Objects.equals(ticket.userId(), authSession.get().userId())
                // refreshExpiresAt 为空表示不限制过期，否则必须晚于当前时间。
                && (authSession.get().refreshExpiresAt() == null
                || authSession.get().refreshExpiresAt().isAfter(clock.instant()));
    }

    /**
     * 从握手 URI 查询参数中提取 {@code ticket}。
     *
     * <p>要求查询参数中恰好出现一个 {@code ticket} 值；缺失、重复或 URI 解析
     * 失败都返回 {@code null}，交由调用方按无效票据处理。</p>
     */
    private String extractTicket(URI uri) {
        // 握手 URI 为空时无法提取查询参数，返回 null。
        if (uri == null) {
            // URI 缺失，按无票据处理。
            return null;
        }
        // 解析 URI 查询参数，异常时按无票据处理。
        try {
            // 读取所有名为 ticket 的查询参数值。
            List<String> values = UriComponentsBuilder.fromUri(uri)
                    // 依次解析 URI、构建组件并获取查询参数映射。
                    .build()
                    .getQueryParams()
                    .get("ticket");
            // 仅当 ticket 参数恰好出现一次时返回其值，缺失或重复都视为无效。
            return values != null && values.size() == 1 ? values.get(0) : null;
        } catch (IllegalArgumentException exception) {
            // URI 格式非法导致解析失败时同样按无票据处理。
            return null;
        }
    }

    /** 生成按上海业务时区表示、精确到秒的当前时间，用于消息中的 {@code generated_at}。 */
    private OffsetDateTime now() {
        // 取当前时刻，转换为上海业务时区并截断到秒，保证消息时间格式稳定。
        return clock.instant()
                // 转换为上海业务时区。
                .atZone(DashboardOverviewService.BUSINESS_ZONE)
                // 转为带时区偏移量的时间对象。
                .toOffsetDateTime()
                // 截断到秒，去掉毫秒/纳秒精度。
                .truncatedTo(ChronoUnit.SECONDS);
    }

    /**
     * 把业务异常映射为 WebSocket 关闭码。
     *
     * <p>依赖不可用（50003）映射为 1013 允许客户端稍后重连；功能权限不足或
     * 数据范围失效映射为 4403；其余（含票据无效）统一按 4401 处理。</p>
     */
    private CloseStatus closeStatusFor(BizException exception) {
        // 依赖不可用（50003）映射为 1013，允许客户端稍后重连。
        if (ErrorCode.AUTH_IDEMPOTENCY_UNAVAILABLE.getCode() == exception.getCode()) {
            // 返回“服务暂不可用”关闭码。
            return SERVICE_UNAVAILABLE;
        }
        // 功能权限不足或数据范围失效（403 类错误码）映射为 4403。
        if (ErrorCode.FUNCTION_FORBIDDEN.getCode() == exception.getCode()
                || ErrorCode.DATA_FORBIDDEN.getCode() == exception.getCode()) {
            // 返回“权限或数据范围失效”关闭码。
            return FORBIDDEN;
        }
        // 其余业务异常（含票据无效）统一按 4401 处理。
        return INVALID_TICKET;
    }

    /**
     * 向单个 WebSocket 会话发送文本消息。
     *
     * <p>发送前检查会话是否仍打开；已关闭的连接会从在线表移除且不抛异常。
     * 对同一会话加同步锁，避免定时广播与确认消息并发写入同一 WebSocket 会话
     * 导致线程安全问题。</p>
     */
    private void sendText(WebSocketSession session, String payload) throws IOException {
        // 发送前先检查连接是否仍打开，避免向已关闭连接写入。
        if (!session.isOpen()) {
            // 连接已关闭，从在线表移除残留登记。
            connections.remove(session.getId());
            // 已关闭连接无需发送，直接返回。
            return;
        }
        // 对同一 WebSocket 会话加锁，避免定时广播与确认消息并发写入。
        synchronized (session) {
            // 加锁后再次确认连接仍打开，防止等待锁期间连接被关闭。
            if (session.isOpen()) {
                // 以文本帧发送 JSON 消息内容。
                session.sendMessage(new TextMessage(payload));
            }
        }
    }

    /**
     * 关闭连接并从在线表移除。
     *
     * <p>先移除登记，再在同步块内关闭仍处于打开状态的会话；关闭失败只记录
     * 异常类型，避免清理逻辑影响调用方主流程。</p>
     */
    private void closeConnection(WebSocketSession session, CloseStatus status) {
        // 先从在线表移除，避免关闭过程中仍有广播遍历到该连接。
        connections.remove(session.getId());
        // 关闭底层会话时可能抛出 IO 异常，清理逻辑不能影响主流程。
        try {
            // 与发送逻辑使用同一会话锁，避免关闭与发送并发冲突。
            synchronized (session) {
                // 仅在连接仍打开时执行关闭，避免重复关闭。
                if (session.isOpen()) {
                    // 使用指定关闭码通知客户端关闭原因。
                    session.close(status);
                }
            }
        } catch (IOException exception) {
            // 关闭失败只记录日志，不向上抛出异常。
            log.warn(
                    "数字大屏连接关闭失败: webSocketSessionId={}, error={}",
                    session.getId(),
                    exception.getClass().getSimpleName()
            );
        }
    }
}
