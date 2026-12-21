package com.znty.rrs.mapper;

import com.znty.rrs.entity.schedule.HsPoolExportPoolDto;
import com.znty.rrs.entity.schedule.HsPoolExportRowDto;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

/**
 * 恒生池 Excel 导出数据访问
 */
@Mapper
public interface HsPoolExcelExportMapper {
    /**
     * 查询指定范围内的叶子投资池，未指定范围时查询全部叶子池
     *
     * @param poolIds 指定投资池 ID；为空时查询全部叶子池
     * @return 可导出的叶子投资池
     */
    List<HsPoolExportPoolDto> queryExportPoolList(@Param("poolIds") List<Long> poolIds);

    /**
     * 批量查询指定叶子投资池当前有效的非主体证券及 CRMW
     *
     * @param poolIds 投资池 ID 列表
     * @param includeExpired 是否包含主档状态为 D 的普通证券
     * @return 当前有效在库证券（含所属 poolId）
     */
    List<HsPoolExportRowDto> queryFullExportRowList(@Param("poolIds") List<Long> poolIds,
                                                    @Param("includeExpired") boolean includeExpired);

    /**
     * 批量查询指定叶子投资池在时间窗口内审批通过的调入、调出证券及 CRMW
     *
     * @param poolIds 投资池 ID 列表
     * @param startTime 时间窗口下界
     * @param endTime 时间窗口上界
     * @param startInclusive true=下界闭区间（>=），false=下界开区间（>）
     * @return 增量调库事件（含所属 poolId）
     */
    List<HsPoolExportRowDto> queryIncrementExportRowList(@Param("poolIds") List<Long> poolIds,
                                                         @Param("startTime") Date startTime,
                                                         @Param("endTime") Date endTime,
                                                         @Param("startInclusive") boolean startInclusive);

}
