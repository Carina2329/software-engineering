package com.campus.contest.module.organization.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.contest.common.BizException;
import com.campus.contest.common.ErrorCode;
import com.campus.contest.module.organization.dto.SchoolPageQuery;
import com.campus.contest.module.organization.entity.OrganizationDO;
import com.campus.contest.module.organization.mapper.OrganizationMapper;
import com.campus.contest.module.organization.service.SchoolService;
import com.campus.contest.module.organization.vo.SchoolItemVO;
import com.campus.contest.module.organization.vo.SchoolPageVO;
import com.campus.contest.module.system.service.DictionaryQueryService;
import com.campus.contest.module.system.service.DictionaryQueryService.DictionaryItem;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 学校目录查询服务：只把“可被选择的学校”提供给前端，不暴露停用或省份失效的数据。
 *
 * <p>学校本质上是一类组织（organization.org_type = SCHOOL），所以数据来自组织主档；
 * 但是否展示同时受三层条件约束：组织 status=1 启用、org_type 必须 SCHOOL、
 * 且所在省份必须在启用中的 CN_PROVINCE 字典里。省份名称也从字典快照取，不直接查表。
 * 这样如果某省被停用，该省学校不会出现在目录里，学生也就无法选中一个即将审核失败的学校。</p>
 */
@Service
@RequiredArgsConstructor
public class SchoolServiceImpl implements SchoolService {

    /** 分页默认第 1 页、20 条，最大 100 条。 */
    private static final int DEFAULT_PAGE = 1;
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;
    /** 只展示启用组织、学校类型和启用省份字典项。 */
    private static final int ACTIVE = 1;
    private static final String SCHOOL_TYPE = "SCHOOL";
    private static final String PROVINCE_DICTIONARY = "CN_PROVINCE";

    /** 查询学校组织主档。 */
    private final OrganizationMapper organizationMapper;
    /** 通过字典快照获取当前启用省份及名称。 */
    private final DictionaryQueryService dictionaryQueryService;

    /**
     * 分页查询启用中的学校目录，可按省份和关键字筛选。
     * 先取启用省份字典：若一个省份都不可用，直接返回空页；请求指定省份必须在启用集合中。
     * SQL 同时过滤 SCHOOL + 启用状态 + 省份在启用集合；keyword 模糊匹配学校编码或名称，
     * 结果按名称、ID 升序分页并返回 hasMore。
     */
    @Override
    public SchoolPageVO pageSchools(SchoolPageQuery query) {
        SchoolPageQuery condition = query == null ? new SchoolPageQuery() : query;
        int page = condition.getPage() == null ? DEFAULT_PAGE : condition.getPage();
        int size = condition.getSize() == null ? DEFAULT_SIZE : condition.getSize();
        if (page < 1) {
            throw invalidParam("page 必须大于等于 1");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw invalidParam("size 必须为 1-" + MAX_SIZE);
        }

        // 字典服务已封装 Redis/MySQL 降级；这里只以“启用省份”作为白名单，不信任前端传入的任意编码。
        List<DictionaryItem> provinceItems =
                dictionaryQueryService.listEnabledItems(PROVINCE_DICTIONARY);
        Map<String, String> provinceNames = new LinkedHashMap<>();
        for (DictionaryItem item : provinceItems) {
            provinceNames.put(item.code(), item.name());
        }
        if (provinceNames.isEmpty()) {
            return SchoolPageVO.empty(page, size);
        }

        String provinceCode = null;
        if (StringUtils.hasText(condition.getProvinceCode())) {
            provinceCode = condition.getProvinceCode().trim();
            if (!provinceNames.containsKey(provinceCode)) {
                throw invalidParam("province_code 不在启用的 CN_PROVINCE 字典中");
            }
        }

        LambdaQueryWrapper<OrganizationDO> wrapper = Wrappers.lambdaQuery();
        // 三重目录条件：是学校、已启用、所属省份仍有效；停用组织不会从审核页被“新选择”。
        wrapper.eq(OrganizationDO::getOrgType, SCHOOL_TYPE)
                .eq(OrganizationDO::getStatus, ACTIVE)
                .in(OrganizationDO::getProvinceCode, provinceNames.keySet());
        if (provinceCode != null) {
            wrapper.eq(OrganizationDO::getProvinceCode, provinceCode);
        }
        if (StringUtils.hasText(condition.getKeyword())) {
            String keyword = condition.getKeyword().trim();
            wrapper.and(nested -> nested
                    .like(OrganizationDO::getOrgCode, keyword)
                    .or()
                    .like(OrganizationDO::getOrgName, keyword));
        }
        wrapper.orderByAsc(OrganizationDO::getOrgName)
                .orderByAsc(OrganizationDO::getId);

        IPage<OrganizationDO> paged = organizationMapper.selectPage(
                new Page<>(page, size),
                wrapper
        );
        List<SchoolItemVO> items = paged.getRecords().stream()
                .map(school -> SchoolItemVO.from(
                        school,
                        provinceNames.get(school.getProvinceCode())
                ))
                .toList();
        long total = paged.getTotal();
        return new SchoolPageVO(
                items,
                total,
                page,
                size,
                (long) page * size < total
        );
    }

    private BizException invalidParam(String message) {
        return new BizException(ErrorCode.INVALID_PARAM.getCode(), message);
    }
}
