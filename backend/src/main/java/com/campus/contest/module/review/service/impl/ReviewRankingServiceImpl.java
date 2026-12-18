package com.campus.contest.module.review.service.impl;

import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.mapper.ContestEditionMapper;
import com.campus.contest.module.contest.service.ContestAuditService;
import com.campus.contest.module.contest.service.ContestAuthorizationService;
import com.campus.contest.module.review.mapper.ReviewRankingMapper;
import com.campus.contest.module.review.mapper.ReviewRankingRow;
import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.service.ReviewRankingExcelService;
import com.campus.contest.module.review.service.ReviewRankingService;
import com.campus.contest.module.review.vo.ReviewVos;
import com.campus.contest.module.team.support.model.RegistrationMemberSnapshot;
import com.campus.contest.security.CurrentUserProvider;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ReviewRankingServiceImpl implements ReviewRankingService {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** top_n 上限：与 OpenAPI 说明保持一致，避免一次性拉取并生成过大的排名/导出结果 */
    private static final int MAX_TOP_N = 10000;
    private static final BigDecimal MIN_SCORE = BigDecimal.ZERO;
    private static final BigDecimal MAX_SCORE = new BigDecimal("100.00");
    private static final TypeReference<List<RegistrationMemberSnapshot>> MEMBERS_TYPE =
            new TypeReference<>() {};
    private static final Comparator<RankedEntry> RANKING_ORDER = Comparator
            .comparing(RankedEntry::averageScore, Comparator.reverseOrder())
            .thenComparing(RankedEntry::submitTime)
            .thenComparing(RankedEntry::submissionId);

    private final ReviewRankingMapper rankingMapper;
    private final ContestEditionMapper editionMapper;
    private final ContestAuthorizationService authorizationService;
    private final ContestAuditService auditService;
    private final CurrentUserProvider currentUserProvider;
    private final ReviewRankingExcelService excelService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public ReviewVos.ReviewRankingVO ranking(Long editionId, String topN) {
        Integer normalizedTopN = parseTopN(topN);
        ContestEditionDO edition = managedOpenEdition(editionId);
        return rank(edition.getId(), normalizedTopN);
    }

    @Override
    public ReviewRankingExportFile export(Long editionId, String topN) {
        Integer normalizedTopN = parseTopN(topN);
        Long userId = currentUserProvider.requireUserId();
        // 本流程用 TransactionTemplate 显式开启只写事务：排名查询、Excel 生成与导出审计在同一事务内。
        // 取舍：把 Excel 生成放在事务里会延长连接持有时间，但能保证“审计写入失败则不出文件”，
        // 且导出失败时不会留下成功审计记录；导出属于低频管理动作，暂不拆分异步任务。
        return transactionTemplate.execute(status -> {
            ContestEditionDO edition = managedOpenEdition(editionId);
            ReviewVos.ReviewRankingVO ranking = rank(edition.getId(), normalizedTopN);
            if (ranking.completedCount() == 0) {
                throw conflict("暂无可导出的评审成绩");
            }
            ReviewRankingExportFile file = excelService.generate(
                    edition.getEditionName(), normalizedTopN, ranking.items());
            auditService.record(userId, "REVIEW_RANKING_EXPORT", auditParams(
                    edition.getId(), normalizedTopN, ranking.exportCount()));
            return file;
        });
    }

    private ContestEditionDO managedOpenEdition(Long editionId) {
        ContestEditionDO edition = editionId == null ? null : editionMapper.selectById(editionId);
        if (edition == null) {
            throw notFound("届次不存在");
        }
        authorizationService.requireContestEventManageable(edition);
        if (edition.getPublishStart() == null) {
            throw conflict("评审成绩排名尚未开放");
        }
        LocalDateTime now = LocalDateTime.now(clock.withZone(BUSINESS_ZONE));
        if (now.isBefore(edition.getPublishStart())) {
            throw conflict("评审成绩排名尚未开放");
        }
        return edition;
    }

    private ReviewVos.ReviewRankingVO rank(Long editionId, Integer normalizedTopN) {
        List<ReviewRankingRow> rows = rankingMapper.selectCandidates(editionId);
        Map<Long, List<ReviewRankingRow>> grouped = new LinkedHashMap<>();
        for (ReviewRankingRow row : rows) {
            grouped.computeIfAbsent(row.submissionId(), ignored -> new ArrayList<>()).add(row);
        }

        List<RankedEntry> completed = new ArrayList<>();
        for (List<ReviewRankingRow> assignments : grouped.values()) {
            if (assignments.size() < 2 || assignments.size() > 3) {
                continue;
            }
            if (assignments.stream().anyMatch(
                    row -> !Integer.valueOf(3).equals(row.assignmentStatus()))) {
                continue;
            }
            ReviewRankingRow first = assignments.get(0);
            if (first.submitTime() == null) {
                throw conflict("已完成评审作品缺少提交时间");
            }
            BigDecimal total = BigDecimal.ZERO;
            for (ReviewRankingRow row : assignments) {
                BigDecimal score = row.totalScore();
                if (score == null
                        || score.compareTo(MIN_SCORE) < 0
                        || score.compareTo(MAX_SCORE) > 0) {
                    throw conflict("已完成评审作品存在异常总分");
                }
                total = total.add(score);
            }
            BigDecimal average = total.divide(
                    BigDecimal.valueOf(assignments.size()), 2, RoundingMode.HALF_UP);
            completed.add(new RankedEntry(
                    first.submissionId(),
                    first.teamName(),
                    first.membersSnapshot(),
                    first.submitTime(),
                    average
            ));
        }

        completed.sort(RANKING_ORDER);
        List<RankedEntry> selected = normalizedTopN == null
                ? List.copyOf(completed)
                : List.copyOf(completed.subList(0, Math.min(normalizedTopN, completed.size())));
        List<ReviewVos.ReviewRankingItemVO> items = toItems(selected);
        return new ReviewVos.ReviewRankingVO(items, completed.size(), items.size());
    }

    private List<ReviewVos.ReviewRankingItemVO> toItems(List<RankedEntry> selected) {
        if (selected.isEmpty()) {
            return List.of();
        }
        List<ValidatedMembers> validated = new ArrayList<>(selected.size());
        Set<Long> schoolIds = new LinkedHashSet<>();
        for (RankedEntry entry : selected) {
            ValidatedMembers members = validateMembers(entry.membersSnapshot());
            validated.add(members);
            schoolIds.add(members.schoolId());
        }
        Map<Long, String> schools = loadSchoolNames(schoolIds);
        List<ReviewVos.ReviewRankingItemVO> items = new ArrayList<>(selected.size());
        for (int index = 0; index < selected.size(); index++) {
            RankedEntry entry = selected.get(index);
            ValidatedMembers members = validated.get(index);
            String schoolName = schools.get(members.schoolId());
            if (schoolName == null || schoolName.isBlank()) {
                throw conflict("入选队伍学校不存在或名称不可用");
            }
            items.add(new ReviewVos.ReviewRankingItemVO(
                    index + 1,
                    String.valueOf(entry.submissionId()),
                    schoolName,
                    entry.teamName(),
                    members.memberNames(),
                    entry.averageScore().setScale(2, RoundingMode.HALF_UP).toPlainString()
            ));
        }
        return List.copyOf(items);
    }

    private ValidatedMembers validateMembers(String snapshot) {
        if (snapshot == null || snapshot.isBlank()) {
            throw conflict("入选队伍成员快照为空或无法解析");
        }
        List<RegistrationMemberSnapshot> members;
        try {
            members = objectMapper.readValue(snapshot, MEMBERS_TYPE);
        } catch (Exception exception) {
            throw conflict("入选队伍成员快照无法解析");
        }
        if (members == null || members.isEmpty()) {
            throw conflict("入选队伍成员快照为空");
        }
        RegistrationMemberSnapshot leader = members.get(0);
        if (leader == null || !leader.leader()) {
            throw conflict("入选队伍成员快照第一位不是队长");
        }
        List<String> names = new ArrayList<>(members.size());
        for (RegistrationMemberSnapshot member : members) {
            if (member == null || member.memberName() == null || member.memberName().isBlank()) {
                throw conflict("入选队伍成员姓名不能为空");
            }
            names.add(member.memberName());
        }
        if (leader.schoolId() == null) {
            throw conflict("入选队伍成员快照缺少学校");
        }
        return new ValidatedMembers(List.copyOf(names), leader.schoolId());
    }

    private Map<Long, String> loadSchoolNames(Set<Long> schoolIds) {
        Map<Long, String> result = new HashMap<>();
        for (var school : rankingMapper.selectSchools(schoolIds)) {
            result.put(school.schoolId(), school.orgName());
        }
        return result;
    }

    private Map<String, Object> auditParams(
            Long editionId, Integer normalizedTopN, long exportCount) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("edition_id", editionId);
        params.put("top_n", normalizedTopN == null ? "" : normalizedTopN);
        params.put("export_count", exportCount);
        params.put("result", "SUCCESS");
        return params;
    }

    private Integer parseTopN(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.strip();
        if (value.isEmpty()) {
            return null;
        }
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current < '0' || current > '9') {
                throw invalid("top_n 必须为正整数");
            }
        }
        try {
            int parsed = Integer.parseInt(value);
            if (parsed <= 0) {
                throw invalid("top_n 必须为正整数");
            }
            if (parsed > MAX_TOP_N) {
                throw invalid("top_n 不能超过 " + MAX_TOP_N);
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw invalid("top_n 必须为正整数");
        }
    }

    private BizException invalid(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }

    private BizException conflict(String message) {
        return new BizException(ErrorCode.BUSINESS_CONFLICT.getCode(), message);
    }

    private BizException notFound(String message) {
        return new BizException(ErrorCode.RESOURCE_NOT_FOUND.getCode(), message);
    }

    private record RankedEntry(
            Long submissionId,
            String teamName,
            String membersSnapshot,
            LocalDateTime submitTime,
            BigDecimal averageScore
    ) {
    }

    private record ValidatedMembers(List<String> memberNames, Long schoolId) {
    }
}
