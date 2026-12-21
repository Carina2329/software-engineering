package com.campus.contest.module.dashboard.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.dashboard.service.DashboardOverviewService;
import com.campus.contest.module.dashboard.service.DashboardTicketService;
import com.campus.contest.module.dashboard.vo.DashboardOverviewVO;
import com.campus.contest.module.dashboard.vo.DashboardTicketVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数字大屏 HTTP 接口入口。
 *
 * <p>提供两个接口：查询当前总览快照、签发一次性 WebSocket 连接票据。两个接口
 * 都通过 {@code @PreAuthorize} 校验 {@code dashboard:view} 功能权限；服务层
 * 还会额外校验当前用户数据范围必须为 GLOBAL，仅靠接口注解不能保证数据范围。</p>
 */
@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardOverviewService overviewService;
    private final DashboardTicketService ticketService;

    /**
     * 查询当前数字大屏总览快照。
     *
     * <p>返回平台组织、用户、竞赛届次等统计指标及省份学校、用户角色、即将截止
     * 届次等列表数据。数据范围仅对 GLOBAL 平台管理员开放，非 GLOBAL 范围会在
     * 服务层被拒绝。</p>
     */
    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('dashboard:view')")
    public Result<DashboardOverviewVO> overview() {
        // 委托服务层校验权限并聚合总览快照，包装为统一成功响应。
        return Result.ok(overviewService.getCurrentOverview());
    }

    /**
     * 为当前登录用户签发一次性 WebSocket 连接票据。
     *
     * <p>票据绑定当前用户与当前登录会话，短时有效且只能消费一次；前端拿到票据
     * 后以查询参数形式连接 {@code /ws/dashboard}。签发前同样要求具备数字大屏
     * 功能权限与 GLOBAL 数据范围。</p>
     */
    @PostMapping("/ws-ticket")
    @PreAuthorize("hasAuthority('dashboard:view')")
    public Result<DashboardTicketVO> createWebSocketTicket() {
        // 为当前登录用户签发一次性 WebSocket 票据并包装为统一成功响应。
        return Result.ok(ticketService.createCurrentTicket());
    }
}
