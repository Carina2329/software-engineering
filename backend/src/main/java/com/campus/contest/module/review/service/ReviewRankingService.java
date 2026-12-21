package com.campus.contest.module.review.service;

import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.vo.ReviewVos;

/**
 * 评审成绩排名与导出服务接口（EP-120 / EP-121）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：作品评审 → review 模块服务接口，实现类为 {@code ReviewRankingServiceImpl}。</li>
 *   <li>方法结构：{@link #ranking} 排名预览（只读事务），{@link #export} 导出 Excel（编程式事务）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>两个方法共用同一套“届次可管理 + 排名已开放”校验与排名计算逻辑；</li>
 *   <li>top_n 统一按字符串传入，省略/空串/纯空白表示全部，非空必须是十进制正整数且不超过 10000；</li>
 *   <li>导出在同一个事务内完成排名查询、Excel 生成与导出审计。</li>
 * </ul>
 */
public interface ReviewRankingService {

    /**
     * EP-120 查询评审成绩排名预览。
     *
     * @param editionId 届次 ID
     * @param topN      前 N 名参数（可为 null/空串表示全部）
     * @return 排名视图（items + 已完成作品总数 + 本次导出条数）
     */
    ReviewVos.ReviewRankingVO ranking(Long editionId, String topN);

    /**
     * EP-121 导出评审成绩排名 Excel。
     *
     * @param editionId 届次 ID
     * @param topN      前 N 名参数（口径同 ranking）
     * @return 导出文件（中文文件名 + xlsx 字节内容）
     */
    ReviewRankingExportFile export(Long editionId, String topN);
}