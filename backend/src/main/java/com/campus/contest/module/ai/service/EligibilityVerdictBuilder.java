package com.campus.contest.module.ai.service;

import com.campus.contest.module.team.support.model.RegistrationEligibilityResult;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 资格结论唯一生成器。
 *
 * <p>3.7.1 与 4.3 只描述契约，代码里只保留这一个实现：根据 checkCanRegister
 * 结果生成固定模板 headline 和 fact 键，模型不得参与。</p>
 */
@Component
public class EligibilityVerdictBuilder {

    public static final String FACT_CAN_REGISTER = "can_register";
    public static final String FACT_REGISTER_STATE = "register_state";
    public static final String FACT_REGISTER_REASON = "register_reason";
    public static final String FACT_BLOCKING_REASONS = "blocking_reasons";

    public EligibilityVerdict build(RegistrationEligibilityResult result, String asOf) {
        if (result == null) {
            return new EligibilityVerdict(
                    false,
                    "UNKNOWN",
                    "当前无法确认报名资格：未获取到资格结果",
                    List.of("UNKNOWN"),
                    asOf
            );
        }
        String state = result.registerState() == null ? "UNKNOWN" : result.registerState();
        String reason = result.reason();
        if (result.canRegister()) {
            return new EligibilityVerdict(
                    true,
                    state,
                    "当前可以报名",
                    List.of(),
                    asOf
            );
        }
        List<String> blockingReasons = List.of(state);
        String reasonText = reason == null || reason.isBlank() ? state : reason;
        return new EligibilityVerdict(
                false,
                state,
                "当前不能报名：" + reasonText,
                blockingReasons,
                asOf
        );
    }

    public Map<String, Object> facts(EligibilityVerdict verdict) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put(FACT_CAN_REGISTER, verdict.canRegister());
        facts.put(FACT_REGISTER_STATE, verdict.registerState());
        facts.put(FACT_BLOCKING_REASONS, verdict.blockingReasons());
        return facts;
    }
}
