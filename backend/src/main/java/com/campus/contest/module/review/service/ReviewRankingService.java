package com.campus.contest.module.review.service;

import com.campus.contest.module.review.model.ReviewRankingExportFile;
import com.campus.contest.module.review.vo.ReviewVos;

public interface ReviewRankingService {

    ReviewVos.ReviewRankingVO ranking(Long editionId, String topN);

    ReviewRankingExportFile export(Long editionId, String topN);
}
