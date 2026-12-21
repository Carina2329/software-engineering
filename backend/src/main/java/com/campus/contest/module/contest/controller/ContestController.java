package com.campus.contest.module.contest.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.contest.dto.ContestCreateRequest;
import com.campus.contest.module.contest.dto.ContestPageQuery;
import com.campus.contest.module.contest.dto.ContestUpdateRequest;
import com.campus.contest.module.contest.dto.EditionCreateRequest;
import com.campus.contest.module.contest.dto.EditionPageQuery;
import com.campus.contest.module.contest.service.ContestService;
import com.campus.contest.module.contest.service.EditionService;
import com.campus.contest.module.contest.vo.ContestCreateVO;
import com.campus.contest.module.contest.vo.ContestDetailVO;
import com.campus.contest.module.contest.vo.ContestPageVO;
import com.campus.contest.module.contest.vo.ContestVersionVO;
import com.campus.contest.module.contest.vo.EditionCreateVO;
import com.campus.contest.module.contest.vo.EditionPageVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 竞赛系列与届次入口控制器。
 *
 * <p>这一层只负责 HTTP 路由、请求校验和 Spring Security 权限入口，真正的数据范围裁剪、
 * 幂等、事务和业务规则都交给 ContestService 与 EditionService。</p>
 */
@RestController
@RequestMapping("/api/v1/contests")
@RequiredArgsConstructor
public class ContestController {

    /** 竞赛系列业务服务。 */
    private final ContestService contestService;
    /** 届次业务服务，供竞赛详情下的届次列表和新建入口复用。 */
    private final EditionService editionService;

    /**
     * EP-011：分页查询当前用户有权看到的竞赛系列。
     *
     * <p>只要求登录，不直接依赖某个菜单权限；具体可见范围由 Service 按角色、组织、学校、
     * 省份和 PUBLIC 等规则组合成 SQL 条件。</p>
     */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public Result<ContestPageVO> list(ContestPageQuery query) {
        return Result.ok(contestService.page(query));
    }

    /**
     * EP-012：新建竞赛系列。
     *
     * <p>Idempotency-Key 用于防止网络重试时重复创建；重复提交同一键会返回首次受理结果，
     * 不同用户或不同接口不会共享幂等结果。</p>
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('contest:create')")
    public Result<ContestCreateVO> create(
            @Valid @RequestBody ContestCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(contestService.create(request, idempotencyKey));
    }

    /** EP-013：查询竞赛系列详情，Service 会再次确认数据范围，不能只凭 URL 中的 ID 读取。 */
    @GetMapping("/{contest_id}")
    @PreAuthorize("isAuthenticated()")
    public Result<ContestDetailVO> get(@PathVariable("contest_id") Long contestId) {
        return Result.ok(contestService.get(contestId));
    }

    /**
     * EP-014：修改竞赛系列。
     *
     * <p>更新请求带 version，数据库利用乐观锁拒绝并发覆盖；幂等键可选，传入时执行幂等保护。</p>
     */
    @PatchMapping("/{contest_id}")
    @PreAuthorize("hasAuthority('contest:update')")
    public Result<ContestVersionVO> update(
            @PathVariable("contest_id") Long contestId,
            @Valid @RequestBody ContestUpdateRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return Result.ok(contestService.update(contestId, request, idempotencyKey));
    }

    /** EP-015：查询某竞赛系列下的届次分页；普通用户只能看到未删除且满足可见范围的届次。 */
    @GetMapping("/{contest_id}/editions")
    @PreAuthorize("isAuthenticated()")
    public Result<EditionPageVO> listEditions(
            @PathVariable("contest_id") Long contestId,
            EditionPageQuery query
    ) {
        return Result.ok(editionService.page(contestId, query));
    }

    /** EP-016：在某竞赛系列下新建届次；创建成功后返回届次 ID 和初始状态。 */
    @PostMapping("/{contest_id}/editions")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('edition:create')")
    public Result<EditionCreateVO> createEdition(
            @PathVariable("contest_id") Long contestId,
            @Valid @RequestBody EditionCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey
    ) {
        return Result.ok(editionService.create(contestId, request, idempotencyKey));
    }
}
