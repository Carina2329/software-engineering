package com.campus.contest.module.system;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.log.LogSanitizer;
import com.campus.contest.module.organization.model.EffectiveScope;
import com.campus.contest.module.organization.service.OrganizationScopeService;
import com.campus.contest.module.system.dto.OperationLogPageQuery;
import com.campus.contest.module.system.entity.SysOperLogDO;
import com.campus.contest.module.system.mapper.SysOperLogMapper;
import com.campus.contest.module.system.service.impl.OperationLogQueryServiceImpl;
import com.campus.contest.module.system.vo.OperationLogDetailVO;
import com.campus.contest.module.system.vo.OperationLogPageVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OperationLogQueryServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneId.of("Asia/Shanghai"));

    private SysOperLogMapper operLogMapper;
    private OrganizationScopeService organizationScopeService;
    private OperationLogQueryServiceImpl service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                SysOperLogDO.class
        );
        operLogMapper = mock(SysOperLogMapper.class);
        organizationScopeService = mock(OrganizationScopeService.class);
        when(organizationScopeService.loadCurrentRequired())
                .thenReturn(new EffectiveScope(true, Set.of(), Set.of(), Set.of()));
        service = new OperationLogQueryServiceImpl(
                operLogMapper,
                organizationScopeService,
                new LogSanitizer(new ObjectMapper().findAndRegisterModules()),
                CLOCK
        );
    }

    @Test
    void mapsPageItemsAndPaginationFields() {
        SysOperLogDO row = log(
                9L,
                5L,
                "FILE",
                "UPLOAD_INIT",
                0,
                "/api/v1/uploads",
                "trace-1",
                12,
                LocalDateTime.of(2026, 12, 16, 14, 30),
                "{\"password\":\"secret\"}"
        );
        stubPage(41, List.of(row));
        OperationLogPageQuery query = new OperationLogPageQuery();
        query.setPage(2);
        query.setSize(20);

        OperationLogPageVO result = service.page(query);

        assertThat(result.total()).isEqualTo(41);
        assertThat(result.page()).isEqualTo(2);
        assertThat(result.size()).isEqualTo(20);
        assertThat(result.hasMore()).isTrue();
        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).id()).isEqualTo("9");
        assertThat(result.items().get(0).userId()).isEqualTo("5");
        assertThat(result.items().get(0).result()).isEqualTo("SUCCESS");
        assertThat(result.items().get(0).createdAt())
                .isEqualTo(OffsetDateTime.parse("2026-12-16T14:30:00+08:00"));
    }

    @Test
    void convertsUtcQueryToShanghaiHalfOpenRangeAndAppendsStableIdSort() {
        stubPage(0, List.of());
        OperationLogPageQuery query = new OperationLogPageQuery();
        query.setCreatedFrom(OffsetDateTime.parse("2026-12-16T06:30:00Z"));
        query.setCreatedTo(OffsetDateTime.parse("2026-12-16T07:30:00Z"));
        query.setSort("-created_at");

        service.page(query);

        LambdaQueryWrapper<SysOperLogDO> wrapper = capturedWrapper();
        String sql = wrapper.getSqlSegment().toLowerCase(Locale.ROOT);
        assertThat(wrapper.getParamNameValuePairs().values())
                .contains(
                        LocalDateTime.of(2026, 12, 16, 14, 30),
                        LocalDateTime.of(2026, 12, 16, 15, 30)
                );
        assertThat(sql)
                .contains("created_at >=", "created_at <", "created_at desc", "id desc");
    }

    @Test
    void usesDefaultThirtyDayShanghaiRangeWhenTimeIsOmitted() {
        stubPage(0, List.of());

        service.page(new OperationLogPageQuery());

        LambdaQueryWrapper<SysOperLogDO> wrapper = capturedWrapper();
        wrapper.getSqlSegment();
        assertThat(wrapper.getParamNameValuePairs().values())
                .contains(
                        LocalDateTime.of(2026, 11, 16, 20, 0),
                        LocalDateTime.of(2026, 12, 16, 20, 0)
                );
    }

    @ParameterizedTest
    @CsvSource({
            "SUCCESS, 0",
            "0, 0",
            "50000, 50000"
    })
    void acceptsDocumentedResultFilters(String input, int expected) {
        stubPage(0, List.of());
        OperationLogPageQuery query = new OperationLogPageQuery();
        query.setResult(input);

        service.page(query);

        LambdaQueryWrapper<SysOperLogDO> wrapper = capturedWrapper();
        wrapper.getSqlSegment();
        assertThat(wrapper.getParamNameValuePairs().values()).contains(expected);
    }

    @Test
    void rejectsInvalidQueryParameters() {
        when(organizationScopeService.loadCurrentRequired())
                .thenReturn(new EffectiveScope(true, Set.of(), Set.of(), Set.of()));

        assertInvalid(query -> query.setPage(0));
        assertInvalid(query -> query.setSize(0));
        assertInvalid(query -> query.setSize(101));
        assertInvalid(query -> query.setUserId(0L));
        assertInvalid(query -> query.setUserId(-1L));
        assertInvalid(query -> query.setModule("x".repeat(65)));
        assertInvalid(query -> query.setOperation("x".repeat(129)));
        assertInvalid(query -> query.setTraceId("x".repeat(65)));
        assertInvalid(query -> query.setSort("password"));
        assertInvalid(query -> query.setSort("created_at,duration_ms,id"));
        assertInvalid(query -> query.setSort("created_at,created_at"));
        assertInvalid(query -> query.setSort("created_at,"));
        assertInvalid(query -> query.setCreatedFrom(OffsetDateTime.parse("2026-12-16T06:30:00Z")));
        assertInvalid(query -> {
            query.setCreatedFrom(OffsetDateTime.parse("2026-12-16T07:30:00Z"));
            query.setCreatedTo(OffsetDateTime.parse("2026-12-16T06:30:00Z"));
        });
        assertInvalid(query -> {
            query.setCreatedFrom(OffsetDateTime.parse("2026-01-01T00:00:00Z"));
            query.setCreatedTo(OffsetDateTime.parse("2026-04-02T00:00:00Z"));
        });
        for (String invalidResult : List.of("-1", "abc", "0001", "1000000", "success")) {
            assertInvalid(query -> query.setResult(invalidResult));
        }
        verifyNoInteractions(operLogMapper);
    }

    @Test
    void requiresPlatformGlobalAdmin() {
        when(organizationScopeService.loadCurrentRequired())
                .thenReturn(new EffectiveScope(false, Set.of(), Set.of(), Set.of()));

        assertThatExceptionOfType(BizException.class)
                .isThrownBy(() -> service.page(new OperationLogPageQuery()))
                .satisfies(exception ->
                        assertThat(exception.getCode()).isEqualTo(ErrorCode.DATA_FORBIDDEN.getCode()));
        verifyNoInteractions(operLogMapper);
    }

    @Test
    void returnsFixedDetailFieldsAndResanitizesStoredParams() {
        SysOperLogDO row = log(
                9L,
                5L,
                "FILE",
                "UPLOAD_INIT",
                50000,
                "/api/v1/uploads",
                "trace-1",
                12,
                LocalDateTime.of(2026, 12, 16, 14, 30),
                "{\"password\":\"secret\",\"name\":\"visible\"}"
        );
        when(operLogMapper.selectById(9L)).thenReturn(row);

        OperationLogDetailVO detail = service.detail(9L);

        assertThat(OperationLogDetailVO.class.getRecordComponents()).hasSize(12);
        assertThat(detail.id()).isEqualTo("9");
        assertThat(detail.userId()).isEqualTo("5");
        assertThat(detail.result()).isEqualTo("50000");
        assertThat(detail.requestMethod()).isEqualTo("POST");
        assertThat(detail.traceId()).isEqualTo("trace-1");
        assertThat(detail.params())
                .contains("\"password\":\"[REDACTED]\"", "\"name\":\"visible\"")
                .doesNotContain("secret");
        assertThat(detail.createdAt())
                .isEqualTo(OffsetDateTime.parse("2026-12-16T14:30:00+08:00"));
    }

    @Test
    void returnsNotFoundForMissingDetail() {
        when(operLogMapper.selectById(404L)).thenReturn(null);

        assertThatExceptionOfType(BizException.class)
                .isThrownBy(() -> service.detail(404L))
                .satisfies(exception ->
                        assertThat(exception.getCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND.getCode()));
    }

    @Test
    void allowsEqualTimeBoundaryAsEmptyHalfOpenRange() {
        stubPage(0, List.of());
        OperationLogPageQuery query = new OperationLogPageQuery();
        query.setCreatedFrom(OffsetDateTime.parse("2026-12-16T06:30:00Z"));
        query.setCreatedTo(OffsetDateTime.parse("2026-12-16T06:30:00Z"));

        assertThat(service.page(query).total()).isZero();
        verify(operLogMapper).selectPage(any(Page.class), any());
    }

    private void assertInvalid(java.util.function.Consumer<OperationLogPageQuery> customizer) {
        OperationLogPageQuery query = new OperationLogPageQuery();
        customizer.accept(query);
        assertThatExceptionOfType(BizException.class)
                .isThrownBy(() -> service.page(query))
                .satisfies(exception ->
                        assertThat(exception.getCode()).isEqualTo(ErrorCode.INVALID_PARAM.getCode()));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private LambdaQueryWrapper<SysOperLogDO> capturedWrapper() {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(operLogMapper).selectPage(any(Page.class), captor.capture());
        return (LambdaQueryWrapper<SysOperLogDO>) captor.getValue();
    }

    private void stubPage(long total, List<SysOperLogDO> records) {
        when(operLogMapper.selectPage(any(Page.class), any())).thenAnswer(invocation -> {
            Page<SysOperLogDO> page = invocation.getArgument(0);
            page.setTotal(total);
            page.setRecords(records);
            return page;
        });
    }

    private SysOperLogDO log(
            Long id,
            Long userId,
            String module,
            String operation,
            Integer result,
            String requestUri,
            String traceId,
            Integer durationMs,
            LocalDateTime createdAt,
            String params
    ) {
        SysOperLogDO log = new SysOperLogDO();
        log.setId(id);
        log.setUserId(userId);
        log.setModule(module);
        log.setOperation(operation);
        log.setResult(result);
        log.setRequestUri(requestUri);
        log.setRequestMethod("POST");
        log.setIp("127.0.0.1");
        log.setTraceId(traceId);
        log.setDurationMs(durationMs);
        log.setCreatedAt(createdAt);
        log.setParams(params);
        log.setDeleted(0);
        return log;
    }
}
