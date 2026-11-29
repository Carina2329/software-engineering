package com.campus.contest.module.system.controller;

import com.campus.contest.common.Result;
import com.campus.contest.module.system.service.DictionaryQueryService;
import com.campus.contest.module.system.vo.DictionaryItemVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/dicts")
@RequiredArgsConstructor
public class DictionaryController {

    private final DictionaryQueryService dictionaryQueryService;

    /** EP-009 */
    @GetMapping("/{dict_code}")
    @PreAuthorize("isAuthenticated()")
    public Result<List<DictionaryItemVO>> list(@PathVariable("dict_code") String dictCode) {
        return Result.ok(dictionaryQueryService.listEnabledItems(dictCode).stream()
                .map(DictionaryItemVO::from)
                .toList());
    }
}
