package com.campus.contest.module.ai.service;

import java.util.List;

/**
 * 资格确定性结论。由后端根据 checkCanRegister 结果生成，不允许模型改写。
 */
public record EligibilityVerdict(
        boolean canRegister,
        String registerState,
        String headline,
        List<String> blockingReasons,
        String asOf
) {
}
