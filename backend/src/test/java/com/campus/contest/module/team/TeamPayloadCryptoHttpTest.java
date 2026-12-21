package com.campus.contest.module.team;

import com.campus.contest.common.ErrorCode;
import com.campus.contest.common.GlobalExceptionHandler;
import com.campus.contest.common.crypto.EncryptedPayload;
import com.campus.contest.common.crypto.PayloadCryptoService;
import com.campus.contest.module.team.controller.TeamController;
import com.campus.contest.module.team.dto.TeamMemberInput;
import com.campus.contest.module.team.dto.TeamUpdateRequest;
import com.campus.contest.module.team.service.TeamService;
import com.campus.contest.module.team.vo.TeamMemberVO;
import com.campus.contest.module.team.vo.TeamVersionVO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 队伍成员学号 HTTP 解密和校验。
 *
 * <p>验证方式：JUnit 5 + Spring MockMvc + Spring Boot Test + Mockito + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
@SpringBootTest(classes = TeamPayloadCryptoHttpTest.TestApplication.class)
@AutoConfigureMockMvc(addFilters = false)
class TeamPayloadCryptoHttpTest {

    private static final long TEAM_ID = 100L;
    private static final int VERSION = 3;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String TEST_KEY = randomKey();
    private static final String OTHER_KEY = randomKey();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TeamService teamService;

    private PayloadCryptoService testCrypto;

    @BeforeEach
    void setUp() {
        reset(teamService);
        testCrypto = PayloadCryptoService.forKey(TEST_KEY);
    }

    @Test
    void acceptsEncryptedStudentNoAtRealTeamUpdateEndpoint() throws Exception {
        EncryptedPayload encrypted = testCrypto.encrypt("20260001");
        when(teamService.update(eq(TEAM_ID), any(TeamUpdateRequest.class), eq("update-key")))
                .thenReturn(new TeamVersionVO(String.valueOf(TEAM_ID), VERSION + 1));

        mockMvc.perform(patch("/api/v1/teams/{teamId}", TEAM_ID)
                        .header("Idempotency-Key", "update-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody(encrypted, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(VERSION + 1));

        ArgumentCaptor<TeamUpdateRequest> captor = ArgumentCaptor.forClass(TeamUpdateRequest.class);
        verify(teamService).update(eq(TEAM_ID), captor.capture(), eq("update-key"));
        assertThat(captor.getValue().getMembers()).hasSize(1);
        TeamMemberInput member = captor.getValue().getMembers().get(0);
        assertThat(member.getMemberName()).isEqualTo("张三");
        assertThat(member.getSchoolId()).isEqualTo("10");
        assertThat(member.getStudentNo()).isEqualTo("20260001");
    }

    @Test
    void rejectsPlaintextStudentNo() throws Exception {
        MvcResult result = badRequest(updateBody("20260001", true));

        assertErrorCode(result, ErrorCode.MALFORMED_REQUEST_BODY);
        assertThat(responseBody(result)).doesNotContain("20260001");
        verify(teamService, never()).update(any(), any(), any());
    }

    @Test
    void rejectsMissingStudentNo() throws Exception {
        MvcResult result = badRequest(updateBody(null, false));

        assertErrorCode(result, ErrorCode.INVALID_PARAM);
        verify(teamService, never()).update(any(), any(), any());
    }

    @Test
    void rejectsMalformedCipherObject() throws Exception {
        EncryptedPayload encrypted = testCrypto.encrypt("20260001");
        Map<String, Object> malformed = new LinkedHashMap<>();
        malformed.put("iv", encrypted.iv());

        MvcResult result = badRequest(updateBody(malformed, true));

        assertErrorCode(result, ErrorCode.MALFORMED_REQUEST_BODY);
        verify(teamService, never()).update(any(), any(), any());
    }

    @Test
    void rejectsTamperedCiphertext() throws Exception {
        EncryptedPayload tampered = tamper(testCrypto.encrypt("20260001"));

        MvcResult result = badRequest(updateBody(tampered, true));

        assertErrorCode(result, ErrorCode.MALFORMED_REQUEST_BODY);
        assertThat(responseBody(result)).doesNotContain("20260001", TEST_KEY);
        verify(teamService, never()).update(any(), any(), any());
    }

    @Test
    void rejectsWrongKeyCiphertext() throws Exception {
        EncryptedPayload encryptedWithOtherKey =
                PayloadCryptoService.forKey(OTHER_KEY).encrypt("20260001");

        MvcResult result = badRequest(updateBody(encryptedWithOtherKey, true));

        assertErrorCode(result, ErrorCode.MALFORMED_REQUEST_BODY);
        assertThat(responseBody(result)).doesNotContain("20260001", TEST_KEY, OTHER_KEY);
        verify(teamService, never()).update(any(), any(), any());
    }

    @Test
    void runsNotBlankValidationAfterDecryption() throws Exception {
        EncryptedPayload encryptedBlank = testCrypto.encrypt("   ");

        MvcResult result = badRequest(updateBody(encryptedBlank, true));

        assertErrorCode(result, ErrorCode.INVALID_PARAM);
        assertThat(responseBody(result)).contains("members[0].studentNo");
        verify(teamService, never()).update(any(), any(), any());
    }

    @Test
    void runsSizeValidationAfterDecryption() throws Exception {
        EncryptedPayload encryptedTooLong = testCrypto.encrypt("S".repeat(21));

        MvcResult result = badRequest(updateBody(encryptedTooLong, true));

        assertErrorCode(result, ErrorCode.INVALID_PARAM);
        assertThat(responseBody(result))
                .contains("members[0].studentNo")
                .contains("20");
        verify(teamService, never()).update(any(), any(), any());
    }

    @Test
    void membersResponseKeepsStudentNoAsPlainString() throws Exception {
        when(teamService.members(TEAM_ID)).thenReturn(List.of(
                TeamMemberVO.from(
                        1L,
                        null,
                        "队长",
                        10L,
                        "20260001",
                        true,
                        LocalDateTime.of(2026, 1, 2, 3, 4)
                )
        ));

        MvcResult result = mockMvc.perform(get("/api/v1/teams/{teamId}/members", TEAM_ID))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode studentNo = json(result).path("data").get(0).path("student_no");
        assertThat(studentNo.isTextual()).isTrue();
        assertThat(studentNo.asText()).isEqualTo("20260001");
        assertThat(studentNo.path("iv").isMissingNode()).isTrue();
    }

    private MvcResult badRequest(String body) throws Exception {
        MvcResult result = mockMvc.perform(patch("/api/v1/teams/{teamId}", TEAM_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        return result;
    }

    private void assertErrorCode(MvcResult result, ErrorCode expected) throws Exception {
        assertThat(json(result).path("code").asInt()).isEqualTo(expected.getCode());
    }

    private String responseBody(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(responseBody(result));
    }

    private String updateBody(Object studentNo, boolean includeStudentNo) throws Exception {
        Map<String, Object> member = new LinkedHashMap<>();
        member.put("member_name", "张三");
        member.put("school_id", "10");
        if (includeStudentNo) {
            member.put("student_no", studentNo);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("team_name", "新队名");
        payload.put("version", VERSION);
        payload.put("members", List.of(member));
        return objectMapper.writeValueAsString(payload);
    }

    private static EncryptedPayload tamper(EncryptedPayload payload) {
        byte[] ciphertext = Base64.getDecoder().decode(payload.ciphertext());
        ciphertext[ciphertext.length - 1] ^= 0x01;
        return new EncryptedPayload(
                payload.iv(),
                Base64.getEncoder().encodeToString(ciphertext)
        );
    }

    private static String randomKey() {
        byte[] key = new byte[32];
        RANDOM.nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
            "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration",
            "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration",
            "org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration",
            "org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration"
    })
    @Import({TeamController.class, GlobalExceptionHandler.class})
    static class TestApplication {

        @Bean
        TeamService teamService() {
            return mock(TeamService.class);
        }

        @Bean
        PayloadCryptoService payloadCryptoService() {
            return PayloadCryptoService.forKey(TEST_KEY);
        }
    }
}
