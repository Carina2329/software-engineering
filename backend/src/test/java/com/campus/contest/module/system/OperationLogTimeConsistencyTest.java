package com.campus.contest.module.system;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.contest.common.log.LogSanitizer;
import com.campus.contest.module.organization.model.EffectiveScope;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.system.dto.AuditLogCommand;
import com.campus.contest.module.system.dto.OperationLogPageQuery;
import com.campus.contest.module.system.entity.SysOperLogDO;
import com.campus.contest.module.system.mapper.SysOperLogMapper;
import com.campus.contest.module.system.service.impl.AuditLogServiceImpl;
import com.campus.contest.module.system.service.impl.OperationLogQueryServiceImpl;
import com.campus.contest.module.system.vo.OperationLogPageVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OperationLogTimeConsistencyTest {

    @Test
    void utcClockWritesShanghaiTimeAndHalfOpenUtcQueryFindsTheRecord() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                SysOperLogDO.class
        );
        Clock utcClock = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneId.of("UTC"));
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        LogSanitizer sanitizer = new LogSanitizer(objectMapper);
        SysOperLogMapper mapper = mock(SysOperLogMapper.class);
        AuditLogServiceImpl auditService = new AuditLogServiceImpl(mapper, sanitizer, utcClock);

        auditService.record(new AuditLogCommand(
                5L,
                "FILE",
                "UPLOAD_INIT",
                "/api/v1/uploads",
                "POST",
                null,
                "127.0.0.1",
                10,
                0,
                "trace-time-1"
        ));
        ArgumentCaptor<SysOperLogDO> insertedCaptor = ArgumentCaptor.forClass(SysOperLogDO.class);
        verify(mapper).insert(insertedCaptor.capture());
        SysOperLogDO inserted = insertedCaptor.getValue();
        assertThat(inserted.getCreatedAt()).isEqualTo(LocalDateTime.of(2026, 12, 16, 20, 0));

        OrganizationScopeService scopeService = mock(OrganizationScopeService.class);
        when(scopeService.loadCurrentRequired())
                .thenReturn(new EffectiveScope(true, Set.of(), Set.of(), Set.of()));
        when(mapper.selectPage(any(Page.class), any())).thenAnswer(invocation -> {
            Page<SysOperLogDO> page = invocation.getArgument(0);
            page.setTotal(1);
            page.setRecords(List.of(inserted));
            return page;
        });
        OperationLogQueryServiceImpl queryService =
                new OperationLogQueryServiceImpl(mapper, scopeService, sanitizer, utcClock);
        OperationLogPageQuery query = new OperationLogPageQuery();
        query.setCreatedFrom(OffsetDateTime.parse("2026-12-16T11:59:00Z"));
        query.setCreatedTo(OffsetDateTime.parse("2026-12-16T12:01:00Z"));

        OperationLogPageVO result = queryService.page(query);

        LocalDateTime queryFrom = LocalDateTime.of(2026, 12, 16, 19, 59);
        LocalDateTime queryTo = LocalDateTime.of(2026, 12, 16, 20, 1);
        assertThat(inserted.getCreatedAt()).isAfterOrEqualTo(queryFrom).isBefore(queryTo);
        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).createdAt())
                .isEqualTo(OffsetDateTime.parse("2026-12-16T20:00:00+08:00"));
        assertThat(result.items().get(0).traceId()).isEqualTo("trace-time-1");

        LambdaQueryWrapper<SysOperLogDO> wrapper = capturedWrapper(mapper);
        wrapper.getSqlSegment();
        assertThat(wrapper.getParamNameValuePairs().values()).contains(queryFrom, queryTo);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private LambdaQueryWrapper<SysOperLogDO> capturedWrapper(SysOperLogMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectPage(any(Page.class), captor.capture());
        return (LambdaQueryWrapper<SysOperLogDO>) captor.getValue();
    }
}
