package com.campus.contest.module.search;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.common.trace.TraceIdFilter;
import com.campus.contest.config.CorsConfig;
import com.campus.contest.module.search.controller.ContestSearchController;
import com.campus.contest.module.search.service.ContestSearchService;
import com.campus.contest.module.search.vo.SearchItemVO;
import com.campus.contest.module.search.vo.SearchHighlightsVO;
import com.campus.contest.module.search.vo.SearchResultVO;
import com.campus.contest.module.search.vo.SearchSuggestItemVO;
import com.campus.contest.module.search.vo.SearchSuggestVO;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@SpringBootTest(classes = ContestSearchHttpTest.TestApplication.class)
@AutoConfigureMockMvc
class ContestSearchHttpTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private ContestSearchService contestSearchService;

    @BeforeEach
    void resetMocks() {
        reset(contestSearchService);
    }

    @Test
    @DisplayName("EP-109 未登录返回 401")
    void suggestRequiresLogin() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/search/contests/suggest")
                        .param("q", "数学建模"))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("EP-110 未登录返回 401")
    void searchRequiresLogin() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/search/contests")
                        .param("q", "数学建模"))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("EP-109 limit 非法返回 400 + 10001")
    void suggestRejectsIllegalLimit() throws Exception {
        when(contestSearchService.suggest(anyString(), any()))
                .thenThrow(new BizException(
                        ErrorCode.INVALID_PARAM.getCode(),
                        "limit 必须在 1 到 8 之间"
                ));

        MvcResult result = mockMvc.perform(get("/api/v1/search/contests/suggest")
                        .param("q", "数学建模")
                        .param("limit", "9")
                        .with(authentication(studentAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        assertThat(json(result).path("code").asInt()).isEqualTo(10001);
    }

    @Test
    @DisplayName("EP-109 返回 items 与 EDITION 的 contest_name")
    void suggestReturnsItems() throws Exception {
        when(contestSearchService.suggest(anyString(), any())).thenReturn(new SearchSuggestVO(List.of(
                new SearchSuggestItemVO("CONTEST", "1001", "全国大学生数学建模竞赛", null),
                new SearchSuggestItemVO("EDITION", "2001", "2026 年数学建模竞赛", "全国大学生数学建模竞赛")
        )));

        MvcResult result = mockMvc.perform(get("/api/v1/search/contests/suggest")
                        .param("q", "数学建模")
                        .with(authentication(studentAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = json(result);
        assertThat(body.path("code").asInt()).isZero();
        assertThat(body.path("trace_id").asText()).isNotBlank();
        JsonNode items = body.path("data").path("items");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).path("type").asText()).isEqualTo("CONTEST");
        assertThat(items.get(0).has("contest_name")).isFalse();
        assertThat(items.get(1).path("contest_name").asText())
                .isEqualTo("全国大学生数学建模竞赛");
    }

    @Test
    @DisplayName("EP-110 返回 items 与 next_search_after")
    void searchReturnsItemsAndCursor() throws Exception {
        when(contestSearchService.search(anyString(), any(), any(), any(), any()))
                .thenReturn(new SearchResultVO(
                        List.of(new SearchItemVO(
                                "1001", "全国大学生数学建模竞赛", "2026 年数学建模竞赛",
                                "MATH_MODELING", "数学建模类", "中国工业与应用数学学会",
                                "NATIONAL", "REGISTERING",
                                List.of(),
                                new SearchHighlightsVO(List.of(), List.of(), List.of())
                        )),
                        List.of(12.34d, "2001")
                ));

        MvcResult result = mockMvc.perform(get("/api/v1/search/contests")
                        .param("q", "数学建模")
                        .param("level", "NATIONAL")
                        .param("search_after", "12.34")
                        .param("search_after", "2001")
                        .with(authentication(studentAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode data = json(result).path("data");
        assertThat(data.path("items")).hasSize(1);
        assertThat(data.path("items").get(0).path("contest_id").asText()).isEqualTo("1001");
        assertThat(data.path("next_search_after").get(0).asDouble()).isEqualTo(12.34d);
        assertThat(data.path("next_search_after").get(1).asText()).isEqualTo("2001");
    }

    @Test
    @DisplayName("EP-110 参数非法返回 400 + 10001")
    void searchRejectsInvalidParameters() throws Exception {
        when(contestSearchService.search(anyString(), any(), any(), any(), any()))
                .thenThrow(new BizException(
                        ErrorCode.INVALID_PARAM.getCode(),
                        "search_after 必须包含两个值"
                ));

        MvcResult result = mockMvc.perform(get("/api/v1/search/contests")
                        .param("q", "数学建模")
                        .param("search_after", "12.34")
                        .with(authentication(studentAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        assertThat(json(result).path("code").asInt()).isEqualTo(10001);
    }

    @Test
    @DisplayName("EP-110 Elasticsearch 故障返回 500 + 50000")
    void searchMapsDependencyFailure() throws Exception {
        doThrow(new BizException(
                ErrorCode.INTERNAL_ERROR.getCode(),
                ErrorCode.INTERNAL_ERROR.getMessage()
        )).when(contestSearchService).search(anyString(), any(), any(), any(), any());

        MvcResult result = mockMvc.perform(get("/api/v1/search/contests")
                        .param("q", "数学建模")
                        .with(authentication(studentAuth())))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(500);
        assertThat(json(result).path("code").asInt()).isEqualTo(50000);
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
            ContestSearchController.class,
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
        ContestSearchService contestSearchService() {
            return mock(ContestSearchService.class);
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

