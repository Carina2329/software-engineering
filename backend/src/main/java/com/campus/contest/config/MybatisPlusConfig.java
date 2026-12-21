package com.campus.contest.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 配置：分页插件 + 乐观锁插件（持久化事务并发控制的基础设施）。
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>{@link PaginationInnerInterceptor}（DbType.MYSQL）：让 selectPage / IPage 查询自动改写为
 *       COUNT + LIMIT/OFFSET（用于 EP-005 用户列表、EP-010 操作日志等分页查询）。</li>
 *   <li>{@link OptimisticLockerInnerInterceptor}：对实体中带 {@code @Version} 的字段（SysUserDO / SysRoleDO /
 *       SysUserRoleDO / SysMenuDO 的 version）在 updateById 时自动追加 {@code WHERE version = ?} 并生成
 *       {@code SET version = ? + 1}；影响行数为 0 说明版本已变化，由 Service 抛 HTTP 409 + 业务码 20001。
 *       EP-004 个人档案、EP-007 用户状态与角色、EP-075 修改角色、EP-078 替换权限的并发保护都依赖此插件。</li>
 *   <li>注意：手写的原生 SQL（如 SysUserRoleMapper#upsertBaseRole）不会被该插件改写，需在 SQL 内自行维护 version。</li>
 * </ul>
 */
@Configuration
public class MybatisPlusConfig {

    /** 注册 MyBatis-Plus 拦截器链：分页在内、乐观锁在后。 */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        // 分页插件：MySQL 方言，自动生成 count 语句与 LIMIT
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        // 乐观锁插件：@Version 字段条件更新（版本冲突 → Service 返回 409 + 20001）
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        return interceptor;
    }
}
