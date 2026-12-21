package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.contest.module.contest.entity.ContestDO;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.SelectProvider;

import java.util.List;

/**
 * 带数据权限过滤的竞赛和届次查询 Mapper。
 *
 * <p>普通 MyBatis-Plus CRUD 不能表达“按角色和范围决定可见性”，所以这里用
 * {@link ContestAccessSqlProvider} 动态生成带 EXISTS / IN 条件的 SQL。所有参数仍通过
 * MyBatis 占位符绑定，排序字段来自白名单，避免 SQL 注入。</p>
 */
@Mapper
public interface ContestAccessMapper {

    /** 分页查询当前用户可见的竞赛系列。 */
    @SelectProvider(type = ContestAccessSqlProvider.class, method = "selectContestPage")
    IPage<ContestDO> selectContestPage(
            Page<ContestDO> page,
            @Param("criteria") ContestAccessCriteria criteria
    );

    /** 按竞赛 ID 查询单条可见记录，供详情页和更新前授权检查。 */
    @SelectProvider(type = ContestAccessSqlProvider.class, method = "selectContestById")
    ContestDO selectContestById(@Param("criteria") ContestAccessCriteria criteria);

    /** 查询某竞赛下全部可见届次，用于详情页聚合届次 ID。 */
    @SelectProvider(type = ContestAccessSqlProvider.class, method = "selectEditionList")
    List<ContestEditionDO> selectEditionList(@Param("criteria") ContestAccessCriteria criteria);

    /** 分页查询当前用户可见的届次，并应用年份、状态等筛选。 */
    @SelectProvider(type = ContestAccessSqlProvider.class, method = "selectEditionPage")
    IPage<ContestEditionDO> selectEditionPage(
            Page<ContestEditionDO> page,
            @Param("criteria") ContestAccessCriteria criteria
    );

    /** 按届次 ID 查询可见记录；找不到时调用方同时表达“不存在或无权限”。 */
    @SelectProvider(type = ContestAccessSqlProvider.class, method = "selectEditionById")
    ContestEditionDO selectEditionById(@Param("criteria") ContestAccessCriteria criteria);
}
