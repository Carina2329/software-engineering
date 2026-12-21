package com.campus.contest.module.recommendation;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.common.trace.TraceIdFilter;
import com.campus.contest.config.CorsConfig;
import com.campus.contest.module.recommendation.controller.BehaviorController;
import com.campus.contest.module.recommendation.controller.RecommendationController;
import com.campus.contest.module.recommendation.service.BehaviorEventService;
import com.campus.contest.module.recommendation.service.RecommendationService;
import com.campus.contest.module.recommendation.vo.PreferredCategoryVO;
import com.campus.contest.module.recommendation.vo.RecommendationItemVO;
import com.campus.contest.module.recommendation.vo.RecommendationVO;
import com.campus.contest.module.system.controller.DictionaryController;
import com.campus.contest.module.system.service.DictionaryQueryService;
import com.campus.contest.module.system.service.DictionaryQueryService.DictionaryItem;
import com.campus.contest.security.AuthSessionService;
import com.campus.contest.security.AuthenticatedUser;
import com.campus.contest.security.JwtService;
import com.campus.contest.security.SecurityConfig;
import com.campus.contest.security.SecurityCurrentUserProvider;
import com.campus.contest.security.SecurityErrorWriter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(classes = RecommendationHttpAccessTest.TestApplication.class)
@AutoConfigureMockMvc
class RecommendationHttpAccessTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private BehaviorEventService behaviorEventService;
    @Autowired
    private RecommendationService recommendationService;
    @Autowired
    private DictionaryQueryService dictionaryQueryService;

    @BeforeEach
    void resetMocks() {
        reset(behaviorEventService, recommendationService, dictionaryQueryService);
    }

    @Test
    @DisplayName("EP-100 行为上报成功返回 202 与标准 Result")
    void behaviorReportReturnsAccepted() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/behavior/contest-detail-viewed")
                        .with(authentication(studentAuth()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "event_id": "0f8c7b1e-1f4a-4c31-9d5e-1c1b8b7a0001",
                                  "contest_id": "88",
                                  "client_ts": "2026-11-28T20:00:00+08:00"
                                }
                                """))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(202);
        JsonNode body = json(result);
        assertThat(body.path("code").asInt()).isZero();
        assertThat(body.path("trace_id").asText()).isNotBlank();
    }

    @Test
    @DisplayName("EP-100 Kafka 失败返回 503 + 50004")
    void behaviorReportMapsStreamFailure() throws Exception {
        doThrow(new BizException(
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode(),
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getMessage()
        )).when(behaviorEventService).recordContestDetailViewed(any());

        MvcResult result = mockMvc.perform(post("/api/v1/behavior/contest-detail-viewed")
                        .with(authentication(studentAuth()))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "event_id": "0f8c7b1e-1f4a-4c31-9d5e-1c1b8b7a0002",
                                  "contest_id": "88"
                                }
                                """))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(json(result).path("code").asInt())
                .isEqualTo(ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode());
    }

    @Test
    @DisplayName("EP-100 未登录返回 401")
    void behaviorReportRequiresLogin() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/behavior/contest-detail-viewed")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"event_id": "event-1", "contest_id": "88"}
                                """))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("EP-101 无有效偏好时返回 preferred_category=null 与空数组")
    void recommendationsWithoutPreference() throws Exception {
        when(recommendationService.currentRecommendations()).thenReturn(new RecommendationVO(
                null,
                List.of(),
                OffsetDateTime.now(ZoneOffset.ofHours(8))
        ));

        MvcResult result = mockMvc.perform(get("/api/v1/recommendations")
                        .with(authentication(studentAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode data = json(result).path("data");
        assertThat(data.path("preferred_category").isNull()).isTrue();
        assertThat(data.path("recommendations").isArray()).isTrue();
        assertThat(data.path("recommendations")).isEmpty();
        assertThat(data.path("generated_at").asText()).isNotBlank();
    }

    @Test
    @DisplayName("EP-101 推荐项包含届次名称且不返回 can_register")
    void recommendationItemShape() throws Exception {
        OffsetDateTime deadline = OffsetDateTime.of(
                2026, 12, 5, 23, 59, 59, 0, ZoneOffset.ofHours(8));
        when(recommendationService.currentRecommendations()).thenReturn(new RecommendationVO(
                new PreferredCategoryVO("PROGRAMMING", "程序设计类", 5, "最近 7 天浏览程序设计类竞赛 5 次"),
                List.of(new RecommendationItemVO(
                        "501",
                        "2026 年程序设计校赛",
                        "44",
                        "程序设计竞赛",
                        "PROGRAMMING_CONTEST",
                        "SCHOOL",
                        "PROGRAMMING",
                        "程序设计类",
                        deadline,
                        true,
                        true,
                        "与你最近关注的程序设计类同类，且当前开放报名"
                )),
                deadline
        ));

        MvcResult result = mockMvc.perform(get("/api/v1/recommendations")
                        .with(authentication(studentAuth())))
                .andReturn();

        JsonNode item = json(result).path("data").path("recommendations").get(0);
        assertThat(item.path("edition_name").asText()).isEqualTo("2026 年程序设计校赛");
        assertThat(item.path("registration_open").asBoolean()).isTrue();
        assertThat(item.path("preliminarily_eligible").asBoolean()).isTrue();
        assertThat(item.has("can_register")).isFalse();
    }

    @Test
    @DisplayName("EP-101 Redis 不可用返回 503 + 50004")
    void recommendationsMapDependencyFailure() throws Exception {
        doThrow(new BizException(
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode(),
                ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getMessage()
        )).when(recommendationService).currentRecommendations();

        MvcResult result = mockMvc.perform(get("/api/v1/recommendations")
                        .with(authentication(studentAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(json(result).path("code").asInt())
                .isEqualTo(ErrorCode.RECOMMENDATION_STREAM_UNAVAILABLE.getCode());
    }

    @Test
    @DisplayName("EP-009 字典查询返回 label、value 和 sort_no")
    void dictionaryItemsShape() throws Exception {
        when(dictionaryQueryService.listEnabledItems("CONTEST_CATEGORY")).thenReturn(List.of(
                new DictionaryItem("1", "MATH_MODELING", "数学建模类", 10),
                new DictionaryItem("2", "PROGRAMMING", "程序设计类", 20)
        ));

        MvcResult result = mockMvc.perform(get("/api/v1/dicts/CONTEST_CATEGORY")
                        .with(authentication(studentAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode data = json(result).path("data");
        assertThat(data).hasSize(2);
        assertThat(data.get(0).path("label").asText()).isEqualTo("数学建模类");
        assertThat(data.get(0).path("value").asText()).isEqualTo("MATH_MODELING");
        assertThat(data.get(0).path("sort_no").asInt()).isEqualTo(10);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private Authentication studentAuth() {
        AuthenticatedUser principal = new AuthenticatedUser(
                2L,
                "session-student",
                Set.of("STUDENT"),
                Set.of("contest:read"),
                Set.of("SELF")
        );
        return new UsernamePasswordAuthenticationToken(
                principal, null, principal.authorities()
        );
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
            "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration",
            "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration",
            "org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration"
    })
    @Import({
            BehaviorController.class,
            RecommendationController.class,
            DictionaryController.class,
            SecurityConfig.class,
            SecurityCurrentUserProvider.class,
            SecurityErrorWriter.class,
            GlobalExceptionHandler.class,
            TraceIdFilter.class,
            CorsConfig.class
    })
    static class TestApplication {

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        BehaviorEventService behaviorEventService() {
            return mock(BehaviorEventService.class);
        }

        @Bean
        RecommendationService recommendationService() {
            return mock(RecommendationService.class);
        }

        @Bean
        DictionaryQueryService dictionaryQueryService() {
            return mock(DictionaryQueryService.class);
        }

        @Bean
        JwtService jwtService() {
            return mock(JwtService.class);
        }

        @Bean
        AuthSessionService authSessionService() {
            return mock(AuthSessionService.class);
        }
    }
}
