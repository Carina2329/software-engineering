package com.campus.contest.module.team.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.team.dto.AvailableTeacherQuery;
import com.campus.contest.module.team.dto.TeamApprovalRequest;
import com.campus.contest.module.team.dto.TeamCreateRequest;
import com.campus.contest.module.team.dto.TeamPageQuery;
import com.campus.contest.module.team.dto.TeamRegistrationSubmitRequest;
import com.campus.contest.module.team.dto.TeamUpdateRequest;
import com.campus.contest.module.team.service.TeamService;
import com.campus.contest.module.team.vo.TeamApprovalVO;
import com.campus.contest.module.team.vo.AvailableTeacherPageVO;
import com.campus.contest.module.team.vo.TeamCreateVO;
import com.campus.contest.module.team.vo.TeamDetailVO;
import com.campus.contest.module.team.vo.TeamMemberVO;
import com.campus.contest.module.team.vo.TeamPageVO;
import com.campus.contest.module.team.vo.TeamRegistrationSubmitVO;
import com.campus.contest.module.team.vo.TeamRegistrationWithdrawVO;
import com.campus.contest.module.team.vo.TeamVersionVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 队伍与报名审批 HTTP 接口层（EP-026 ~ EP-029、EP-098、EP-099 及报名/审批端点）。
 *
 * <p>实现方式：Spring MVC 路由 + {@code @PreAuthorize} 功能授权 + Jakarta Bean Validation；
 * 写接口透传 Idempotency-Key，控制器只负责参数绑定和统一 Result 包装。列表数据范围、队伍/成员
 * 维护、报名提交与撤回、教师确认、管理员终审、乐观锁、名额占用和审计均委托
 * {@link com.campus.contest.module.team.service.TeamService} 执行。</p>
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TeamController {

    private final TeamService teamService;

    /** EP-026 */
    @GetMapping("/editions/{edition_id}/teams")
    @PreAuthorize("hasAuthority('team:list')")
    public Result<TeamPageVO> list(
            @PathVariable("edition_id") Long editionId,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size,
            @RequestParam(value = "sort", required = false) String sort,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "teacher_id", required = false) String teacherId,
            @RequestParam(value = "keyword", required = false) String keyword
    ) {
        TeamPageQuery query = new TeamPageQuery();
        query.setPage(page);
        query.setSize(size);
        query.setSort(sort);
        query.setStatus(status);
        query.setTeacherId(teacherId);
        query.setKeyword(keyword);
        return Result.ok(teamService.list(editionId, query));
    }

    /** EP-098 */
    @GetMapping("/editions/{edition_id}/available-teachers")
    @PreAuthorize("hasAuthority('team:registration:submit')")
    public Result<AvailableTeacherPageVO> availableTeachers(
            @PathVariable("edition_id") Long editionId,
            @Valid @ModelAttribute AvailableTeacherQuery query
    ) {
        return Result.ok(teamService.availableTeachers(editionId, query));
    }

    /** EP-099 */
    @GetMapping("/editions/{edition_id}/approval-teachers")
    @PreAuthorize("hasAuthority('team:approve')")
    public Result<AvailableTeacherPageVO> approvalTeachers(
            @PathVariable("edition_id") Long editionId,
            @Valid @ModelAttribute AvailableTeacherQuery query
    ) {
        return Result.ok(teamService.approvalTeachers(editionId, query));
    }

    /** EP-027 */
    @PostMapping("/editions/{edition_id}/teams")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('team:create')")
    public Result<TeamCreateVO> create(
            @PathVariable("edition_id") Long editionId,
            @Valid @RequestBody TeamCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(teamService.create(editionId, request, idempotencyKey));
    }

    /** EP-028 */
    @GetMapping("/teams/{team_id}")
    @PreAuthorize("hasAuthority('team:view')")
    public Result<TeamDetailVO> detail(@PathVariable("team_id") Long teamId) {
        return Result.ok(teamService.detail(teamId));
    }

    /** EP-029 */
    @PatchMapping("/teams/{team_id}")
    @PreAuthorize("hasAuthority('team:update')")
    public Result<TeamVersionVO> update(
            @PathVariable("team_id") Long teamId,
            @Valid @RequestBody TeamUpdateRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(teamService.update(teamId, request, idempotencyKey));
    }

    /** EP-031 */
    @GetMapping("/teams/{team_id}/members")
    @PreAuthorize("hasAuthority('team:member:list')")
    public Result<List<TeamMemberVO>> members(@PathVariable("team_id") Long teamId) {
        return Result.ok(teamService.members(teamId));
    }

    /** EP-032 */
    @DeleteMapping("/teams/{team_id}/members/{member_id}")
    @PreAuthorize("hasAuthority('team:member:remove')")
    public Result<Void> removeMember(
            @PathVariable("team_id") Long teamId,
            @PathVariable("member_id") Long memberId,
            @RequestParam("version") Integer version,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        teamService.removeMember(teamId, memberId, version, idempotencyKey);
        return Result.ok(null);
    }

    /** EP-033 */
    @PostMapping("/teams/{team_id}/registration")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('team:registration:submit')")
    public Result<TeamRegistrationSubmitVO> submitRegistration(
            @PathVariable("team_id") Long teamId,
            @Valid @RequestBody TeamRegistrationSubmitRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(teamService.submitRegistration(teamId, request, idempotencyKey));
    }

    /** EP-034 */
    @PostMapping("/teams/{team_id}/approval")
    @PreAuthorize("hasAuthority('team:approve')")
    public Result<TeamApprovalVO> approveRegistration(
            @PathVariable("team_id") Long teamId,
            @Valid @RequestBody TeamApprovalRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(teamService.approveRegistration(teamId, request, idempotencyKey));
    }

    /** EP-080 */
    @DeleteMapping("/teams/{team_id}/registration")
    @PreAuthorize("hasAuthority('team:registration:submit')")
    public Result<TeamRegistrationWithdrawVO> withdrawRegistration(
            @PathVariable("team_id") Long teamId,
            @RequestParam("version") Integer version,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(teamService.withdrawRegistration(teamId, version, idempotencyKey));
    }
}
