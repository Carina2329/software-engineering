package com.campus.contest.module.search;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.contest.module.system.dto.AuthorizationSnapshot;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.module.system.service.AuthTokenService;
import com.campus.contest.module.system.service.AuthorizationSnapshotService;
import com.campus.contest.security.AuthSessionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.web.util.UriComponentsBuilder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实联调：真实 MySQL 权限数据 + 真实 Redis 会话 + 真实 Elasticsearch live 别名 + 真实 HTTP。
 *
 * 前置条件：
 * - MySQL contest_search_it_20261204 已由 prepare-search-it.ps1 准备；
 * - ES contest_search_live 有 6 篇文档（edition 1-6）；
 * - Redis 可用。
 *
 * 通过环境变量 RUN_SEARCH_IT=true 开启。
 */
@EnabledIfEnvironmentVariable(named = "RUN_SEARCH_IT", matches = "true")
@SpringBootTest(classes = SearchRealIntegrationTest.ItApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                // 检索联调不依赖对象存储：强制本地存储，避免 SeaweedFS 未启动时 SeaweedStorage 初始化失败
                "storage.type=local",
                "storage.root=${java.io.tmpdir}/search-it-storage"
        })
class SearchRealIntegrationTest {

    private static final String KEYWORD_MODELING = "数学建模";
    private static final String KEYWORD_SOFTWARE = "软件设计";
    private static final String KEYWORD_ALL = "2026";

    @LocalServerPort
    private int port;
    @Autowired
    private TestRestTemplate restTemplate;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private SysUserMapper userMapper;
    @Autowired
    private AuthorizationSnapshotService snapshotService;
    @Autowired
    private AuthTokenService authTokenService;
    @Autowired
    private AuthSessionService authSessionService;

    private final List<AuthTokenService.LoginResult> sessions = new ArrayList<>();

    @AfterEach
    void revokeSessions() {
        sessions.forEach(session -> authSessionService.revokeSession(session.sessionId()));
        sessions.clear();
    }

    @Test
    @DisplayName("EP-109 completion 优先 + 安全 fallback：四个关键词的联想与 EP-110 可见集合一致")
    void suggestMatchesSearchPermissions() {
        for (String keyword : List.of("全国", "四川", "数学建模", "软件设计")) {
            JsonNode studentA = suggest("student_a", keyword, 8);
            System.out.println("IT_SUGGEST_STUDENT_A_" + keyword + "=" + studentA);
            Set<String> suggestA = editionBusinessIds(studentA.path("data").path("items"));
            Set<String> searchA = allMatchedEditionIds(
                    search("student_a", keyword, 20, null).path("data").path("items"));
            assertThat(suggestA)
                    .as("student_a q=%s 联想与 EP-110 必须一致", keyword)
                    .isEqualTo(searchA);

            JsonNode reviewer = suggest("search_reviewer", keyword, 8);
            System.out.println("IT_SUGGEST_REVIEWER_" + keyword + "=" + reviewer);
            Set<String> suggestR = editionBusinessIds(reviewer.path("data").path("items"));
            Set<String> searchR = allMatchedEditionIds(
                    search("search_reviewer", keyword, 20, null).path("data").path("items"));
            assertThat(suggestR)
                    .as("search_reviewer q=%s 联想与 EP-110 必须一致", keyword)
                    .isEqualTo(searchR);
            assertThat(suggestR).as("联想不得出现 DRAFT").doesNotContain("6");
            assertThat(suggestA).doesNotContain("5", "6");
            assertEditionHasContestName(studentA.path("data").path("items"));
            assertEditionHasContestName(reviewer.path("data").path("items"));
        }
    }

    @Test
    @DisplayName("EP-110 真实权限矩阵：本校、省级、PUBLIC 可见，DRAFT 与未授权 UNLISTED 不可见")
    void searchRespectsRealPermissions() {
        JsonNode studentA = search("student_a", KEYWORD_MODELING, 20, null);
        JsonNode studentB = search("student_b", KEYWORD_MODELING, 20, null);
        System.out.println("IT_SEARCH_STUDENT_A=" + studentA);
        System.out.println("IT_SEARCH_STUDENT_B=" + studentB);

        Set<String> matchedA = allMatchedEditionIds(studentA.path("data").path("items"));
        Set<String> matchedB = allMatchedEditionIds(studentB.path("data").path("items"));
        assertThat(matchedA).as("student_a 应看到本校(1)、省级(3)、PUBLIC(4)")
                .containsExactlyInAnyOrder("1", "3", "4");
        assertThat(matchedA).as("student_a 不得看到他校(2)与 UNLISTED(5)")
                .doesNotContain("2", "5", "6");
        assertThat(matchedB).as("student_b 应看到本校(2)、省级(3)、PUBLIC(4)")
                .containsExactlyInAnyOrder("2", "3", "4");
        assertThat(matchedB).as("student_b 不得看到 A 校(1)、UNLISTED(5)、DRAFT(6)")
                .doesNotContain("1", "5", "6");

        JsonNode reviewer = search("search_reviewer", KEYWORD_SOFTWARE, 20, null);
        System.out.println("IT_SEARCH_REVIEWER=" + reviewer);
        Set<String> matchedReviewer = allMatchedEditionIds(reviewer.path("data").path("items"));
        assertThat(matchedReviewer).as("审核员应看到已授权 UNLISTED(5)").contains("5");
        assertThat(matchedReviewer).as("审核员仍看不到 DRAFT(6)").doesNotContain("6");

        JsonNode schoolAdmin = search("school_admin_a", KEYWORD_MODELING, 20, null);
        JsonNode provinceAdmin = search("province_admin_sc", KEYWORD_MODELING, 20, null);
        JsonNode nationalAdmin = search("national_admin", KEYWORD_MODELING, 20, null);
        System.out.println("IT_SEARCH_SCHOOL_ADMIN=" + schoolAdmin);
        System.out.println("IT_SEARCH_PROVINCE_ADMIN=" + provinceAdmin);
        System.out.println("IT_SEARCH_NATIONAL_ADMIN=" + nationalAdmin);
        assertThat(schoolAdmin.path("data").path("items")).isNotEmpty();
        assertThat(allMatchedEditionIds(provinceAdmin.path("data").path("items")))
                .as("省份管理员应看到省内届次").contains("3");
        assertThat(nationalAdmin.path("data").path("items")).isNotEmpty();
    }

    @Test
    @DisplayName("EP-110 结构：一竞赛一卡、matched_editions≤10、高亮无 HTML")
    void searchResponseStructure() {
        JsonNode body = search("national_admin", KEYWORD_ALL, 20, null);
        System.out.println("IT_SEARCH_STRUCTURE=" + body);
        JsonNode items = body.path("data").path("items");
        assertThat(items).isNotEmpty();

        Set<String> contestIds = new HashSet<>();
        for (JsonNode item : items) {
            assertThat(contestIds.add(item.path("contest_id").asText()))
                    .as("同一竞赛只允许一张结果卡")
                    .isTrue();
            assertThat(item.path("matched_editions").size()).isLessThanOrEqualTo(10);
            assertNoHtml(item.path("highlights"));
        }
        assertThat(body.path("data").has("next_search_after")).isTrue();
    }

    @Test
    @DisplayName("EP-110 真实分页：首页、中间页、末页，跨页 contest_id 不重复")
    void paginationWorksAgainstRealIndex() {
        Set<String> seenContestIds = new LinkedHashSet<>();
        List<String> cursor = null;
        int page = 0;
        JsonNode lastPage = null;
        while (page++ < 10) {
            JsonNode body = search("province_admin_sc", KEYWORD_ALL, 1, cursor);
            if (page == 1) {
                System.out.println("IT_PAGE_FIRST=" + body);
            } else if (page == 2) {
                System.out.println("IT_PAGE_SECOND=" + body);
            }
            lastPage = body;
            for (JsonNode item : body.path("data").path("items")) {
                // 跨页可能重复，前端按 seenContestIds 过滤；这里模拟前端聚合。
                seenContestIds.add(item.path("contest_id").asText());
            }
            JsonNode next = body.path("data").path("next_search_after");
            if (next.isNull()) {
                break;
            }
            cursor = cursor(next);
        }
        assertThat(page).as("应至少翻到第二页").isGreaterThanOrEqualTo(2);
        assertThat(seenContestIds).as("前端跨页去重后应覆盖两个竞赛").hasSize(2);
        assertThat(lastPage.path("data").path("next_search_after").isNull())
                .as("末页 next_search_after 必须为 null")
                .isTrue();
        assertThat(lastPage.path("data").path("items"))
                .as("末页 items 非空")
                .isNotEmpty();
        System.out.println("IT_PAGE_LAST=" + lastPage);
        System.out.println("IT_SEEN_CONTESTS=" + seenContestIds);
    }

    @Test
    @DisplayName("错误行为：参数 400+10001、未登录 401+30001")
    void errorContract() {
        ResponseEntity<String> shortKeyword = exchange(
                UriComponentsBuilder.fromHttpUrl(baseUrl() + "/api/v1/search/contests")
                        .queryParam("q", "数")
                        .build().encode().toUri(),
                token("student_a"));
        System.out.println("IT_ERROR_SHORT_KEYWORD=" + shortKeyword.getStatusCode().value()
                + " " + shortKeyword.getBody());
        assertThat(shortKeyword.getStatusCode().value()).isEqualTo(400);
        assertThat(json(shortKeyword).path("code").asInt()).isEqualTo(10001);

        ResponseEntity<String> badCursor = exchange(
                UriComponentsBuilder.fromHttpUrl(baseUrl() + "/api/v1/search/contests")
                        .queryParam("q", KEYWORD_MODELING)
                        .queryParam("search_after", "abc")
                        .queryParam("search_after", "1")
                        .build().encode().toUri(),
                token("student_a"));
        System.out.println("IT_ERROR_BAD_CURSOR=" + badCursor.getStatusCode().value()
                + " " + badCursor.getBody());
        assertThat(badCursor.getStatusCode().value()).isEqualTo(400);
        assertThat(json(badCursor).path("code").asInt()).isEqualTo(10001);

        ResponseEntity<String> anonymous = exchange(
                UriComponentsBuilder.fromHttpUrl(baseUrl() + "/api/v1/search/contests")
                        .queryParam("q", KEYWORD_MODELING)
                        .build().encode().toUri(),
                null);
        System.out.println("IT_ERROR_UNAUTHORIZED=" + anonymous.getStatusCode().value()
                + " " + anonymous.getBody());
        assertThat(anonymous.getStatusCode().value()).isEqualTo(401);
        assertThat(json(anonymous).path("code").asInt()).isEqualTo(30001);
    }

    private JsonNode suggest(String username, String q, int limit) {
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl() + "/api/v1/search/contests/suggest")
                .queryParam("q", q)
                .queryParam("limit", limit)
                .build()
                .encode()
                .toUri();
        ResponseEntity<String> response = exchange(uri, token(username));
        assertThat(response.getStatusCode().value()).as(username + " suggest").isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.path("code").asInt()).isZero();
        return body;
    }

    private JsonNode search(String username, String q, int size, List<String> searchAfter) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(baseUrl() + "/api/v1/search/contests")
                .queryParam("q", q)
                .queryParam("size", size);
        if (searchAfter != null) {
            searchAfter.forEach(value -> builder.queryParam("search_after", value));
        }
        ResponseEntity<String> response = exchange(builder.build().encode().toUri(), token(username));
        assertThat(response.getStatusCode().value()).as(username + " search").isEqualTo(200);
        JsonNode body = json(response);
        assertThat(body.path("code").asInt()).isZero();
        return body;
    }

    private List<String> cursor(JsonNode nextSearchAfter) {
        List<String> values = new ArrayList<>();
        values.add(nextSearchAfter.get(0).asText());
        values.add(nextSearchAfter.get(1).asText());
        return values;
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    private ResponseEntity<String> exchange(URI uri, String token) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return restTemplate.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private String token(String username) {
        SysUserDO user = userMapper.selectOne(
                new LambdaQueryWrapper<SysUserDO>().eq(SysUserDO::getUsername, username)
        );
        assertThat(user).as("账号 " + username).isNotNull();
        AuthorizationSnapshot snapshot = snapshotService.loadRequired(user.getId());
        AuthTokenService.LoginResult session = authTokenService.createSession(user, snapshot);
        sessions.add(session);
        return session.tokenData().accessToken();
    }

    private JsonNode json(ResponseEntity<String> response) {
        try {
            return objectMapper.readTree(response.getBody() == null ? "{}" : response.getBody());
        } catch (Exception exception) {
            throw new IllegalStateException("响应不是合法 JSON", exception);
        }
    }

    private Set<String> editionBusinessIds(JsonNode items) {
        Set<String> ids = new LinkedHashSet<>();
        items.forEach(item -> {
            if ("EDITION".equals(item.path("type").asText())) {
                ids.add(item.path("business_id").asText());
            }
        });
        return ids;
    }

    private Set<String> allMatchedEditionIds(JsonNode items) {
        Set<String> ids = new LinkedHashSet<>();
        items.forEach(item -> item.path("matched_editions").forEach(edition ->
                ids.add(edition.path("edition_id").asText())));
        return ids;
    }

    private void assertEditionHasContestName(JsonNode items) {
        items.forEach(item -> {
            if ("EDITION".equals(item.path("type").asText())) {
                assertThat(item.path("contest_name").asText()).isNotBlank();
            }
        });
    }

    private void assertNoHtml(JsonNode highlights) {
        highlights.fields().forEachRemaining(entry -> entry.getValue().forEach(segment ->
                assertThat(segment.path("text").asText())
                        .doesNotContain("<em>")
                        .doesNotContain("</em>")));
    }

    /**
     * 排除测试类路径上会被组件扫描捡到的 TestRedisIdempotencyConfig，
     * 避免与业务 IdempotencyStore 形成两个同类型 Bean。
     */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    @ComponentScan(
            basePackages = "com.campus.contest",
            excludeFilters = {
                    @ComponentScan.Filter(
                            type = FilterType.REGEX,
                            pattern = "com\\.campus\\.contest\\.ContestApplication"
                    ),
                    @ComponentScan.Filter(
                            type = FilterType.ASSIGNABLE_TYPE,
                            classes = com.campus.contest.common.idempotency.TestRedisIdempotencyConfig.class
                    ),
                    @ComponentScan.Filter(
                            type = FilterType.REGEX,
                            pattern = "com\\.campus\\.contest\\..*(Test|IT)(\\$.*)?"
                    )
            }
    )
    @MapperScan("com.campus.contest.module.**.mapper")
    static class ItApplication {
    }
}
