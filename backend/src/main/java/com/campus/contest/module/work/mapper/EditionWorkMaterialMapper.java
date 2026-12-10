package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.EditionWorkMaterialDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface EditionWorkMaterialMapper extends BaseMapper<EditionWorkMaterialDO> {

    @Select("""
            SELECT *
              FROM edition_work_material
             WHERE config_id = #{configId}
               AND deleted = 0
             ORDER BY sort_no, id
            """)
    List<EditionWorkMaterialDO> selectActiveByConfigId(@Param("configId") Long configId);

    @Select("""
            SELECT *
              FROM edition_work_material
             WHERE config_id = #{configId}
               AND deleted = 0
             ORDER BY sort_no, id
             FOR UPDATE
            """)
    List<EditionWorkMaterialDO> selectActiveByConfigIdForUpdate(
            @Param("configId") Long configId
    );
}
