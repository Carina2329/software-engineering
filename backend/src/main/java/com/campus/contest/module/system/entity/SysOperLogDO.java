package com.campus.contest.module.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * sys_oper_log 表实体。
 *
 * <p>一条记录对应一次可审计的请求或业务动作。params 是经过脱敏和长度限制的 JSON，
 * 不是原始请求体；result 为 0 表示成功，否则是业务错误码。该实体由系统审计服务和
 * AOP 非事务兜底共同写入，查询端通过逻辑删除字段自动排除 deleted=1 的历史记录。</p>
 */
@Data
@TableName("sys_oper_log")
public class SysOperLogDO {

    /** 数据库自增主键，不对外暴露为数值类型。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 操作者 ID；匿名登录失败等场景为 null。 */
    private Long userId;
    /** 业务模块编码，如 AUTH、FILE、TEAM。 */
    private String module;
    /** 稳定操作编码，如 LOGIN、UPLOAD_INIT、TEAM_APPROVE。 */
    private String operation;
    /** 不含查询参数的请求 URI，避免回调参数和敏感查询串进入审计表。 */
    private String requestUri;
    /** HTTP 方法，后台任务可为 null。 */
    private String requestMethod;
    /** 脱敏后的 JSON 参数摘要；不是原始请求体，长度受 LogSanitizer 约束。 */
    private String params;
    /** 客户端 IP；在可信代理后由 ClientIpResolver 解析并覆盖。 */
    private String ip;
    /** 请求耗时毫秒，便于识别慢操作和高频异常。 */
    private Integer durationMs;
    /** 0 成功，非 0 为统一业务错误码。 */
    private Integer result;
    /** 与请求日志、响应头一致的追踪号，可为空以兼容历史数据。 */
    private String traceId;
    /** 业务时区 Asia/Shanghai 下的创建时间。 */
    private LocalDateTime createdAt;
    /** 操作者 ID 的历史兼容字段；匿名操作为 0。 */
    private Long createdBy;
    /** 最后修改时间和修改人；审计记录通常只插入不修改。 */
    private LocalDateTime updatedAt;
    private Long updatedBy;
    /** MyBatis-Plus 逻辑删除标记；查询默认过滤 deleted=1。 */
    @TableLogic
    private Integer deleted;
    /** 逻辑删除时间。 */
    private LocalDateTime deletedAt;
    /** 乐观锁版本号，用于兼容统一实体规范。 */
    @Version
    private Integer version;
}
