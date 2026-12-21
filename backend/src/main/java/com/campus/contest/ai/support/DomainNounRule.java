package com.campus.contest.ai.support;

import java.util.ArrayList;
import java.util.List;

/**
 * 事实段（kind=DB）的交付物名词校验。
 *
 * <p>「数字可溯源」挡不住模型把事实里不存在的名词写进 DB 段：G2 C02 中，本届材料只有
 * 项目报告、演示视频链接、源代码归档，模型仍输出「允许单队提交论文」，并且引用了
 * {@code materials} 这个真实存在的事实键，于是通过了原有的 fact_keys + 数字校验。</p>
 *
 * <p>这里维护一份交付物/材料类名词清单：DB 段出现清单内名词，但被引用的事实值里找不到
 * 该名词，就判定该段无据。清单只收具体交付物，不收「材料」「要求」这类泛称，避免误杀。</p>
 */
public final class DomainNounRule {

    /** 交付物/材料类名词，出现即需要事实支撑。 */
    private static final List<String> DELIVERABLE_NOUNS = List.of(
            "论文", "专利", "软件著作权", "软著", "获奖证书", "证书",
            "成绩单", "推荐信", "作品集", "源代码", "演示视频", "视频",
            "项目报告", "报告", "设计文档", "需求文档", "演示文稿", "PPT",
            "海报", "报名表", "承诺书", "授权书", "简历", "作品说明"
    );

    private DomainNounRule() {
    }

    /**
     * @param text        待校验的 DB 段正文
     * @param allowedText 该段引用的事实键对应值拼成的文本
     * @return 文本中出现、但事实值里没有的名词；空列表表示通过
     */
    public static List<String> unsupported(String text, String allowedText) {
        List<String> missing = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return missing;
        }
        String allowed = allowedText == null ? "" : allowedText;
        for (String noun : DELIVERABLE_NOUNS) {
            if (!text.contains(noun) || allowed.contains(noun)) {
                continue;
            }
            // 「获奖证书」命中的同时「证书」也会命中，只保留更长的那一个。
            boolean coveredByLonger = missing.stream().anyMatch(found -> found.contains(noun));
            if (!coveredByLonger) {
                missing.add(noun);
            }
        }
        return missing;
    }
}
