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

    /** 工具类禁止实例化。 */
    private DomainNounRule() {
    }

    /**
     * @param text        待校验的 DB 段正文
     * @param allowedText 该段引用的事实键对应值拼成的文本
     * @return 文本中出现、但事实值里没有的名词；空列表表示通过
     */
    public static List<String> unsupported(String text, String allowedText) {
        // 用于收集正文中出现但事实值里没有的名词
        List<String> missing = new ArrayList<>();
        // 正文为空时无需校验，直接返回空列表
        if (text == null || text.isBlank()) {
            // 正文为空，没有可校验的名词，返回空列表
            return missing;
        }
        // 允许文本为 null 时按空串处理，避免后续空指针
        String allowed = allowedText == null ? "" : allowedText;
        // 逐个检查交付物名词清单
        for (String noun : DELIVERABLE_NOUNS) {
            // 正文里没出现该名词，或事实值里已经包含该名词，都不算无据
            if (!text.contains(noun) || allowed.contains(noun)) {
                // 正文没提该名词或事实值已包含，跳过检查下一个
                continue;
            }
            // 「获奖证书」命中的同时「证书」也会命中，只保留更长的那一个。
            // 检查已收集的名词里是否有一个更长的词包含了当前名词
            boolean coveredByLonger = missing.stream().anyMatch(found -> found.contains(noun));
            // 没有被更长的已收集名词覆盖时才加入结果
            if (!coveredByLonger) {
                missing.add(noun);
            }
        }
        // 返回所有缺少事实支撑的名词列表
        return missing;
    }
}
