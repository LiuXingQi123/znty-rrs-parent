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
     * 批量查询指定叶子投资池的增量调入、调出证券及 CRMW 主查询记录
     *
     * @param poolIds 投资池 ID 列表
     * @param startTime 审核时间下界（定时任务传 null，手动导出传页面开始时间）
     * @param endTime 审核时间上界（定时任务传 null，手动导出传页面结束时间）
     * @param onlyUnexported true=仅查 export_flag IS NULL OR export_flag != 1
     * @return 增量调库主查询事件（含所属 poolId 和 adjustLogId）
     */
    List<HsPoolExportRowDto> queryIncrementMainRowList(@Param("poolIds") List<Long> poolIds,
                                                       @Param("startTime") Date startTime,
                                                       @Param("endTime") Date endTime,
                                                       @Param("onlyUnexported") boolean onlyUnexported);

    /**
     * 批量查询指定天数内临时代码转正变动且仍在池的历史已导出调入记录
     *
     * @param poolIds 投资池 ID 列表
     * @param repeatStartTime 临时代码变更时间下界
     * @return 每个投资池每只正式证券最新一条调入记录
     */
    List<HsPoolExportRowDto> queryIncrementTempChangedRowList(@Param("poolIds") List<Long> poolIds,
                                                              @Param("repeatStartTime") Date repeatStartTime);

    /**
     * 批量查询指定天数内新发债上市且仍在池的历史已导出调入记录
     *
     * @param poolIds 投资池 ID 列表
     * @param listDateCutoff 上市日期下界（格式 yyyyMMdd）
     * @return 每个投资池每只新发债最新一条调入记录
     */
    List<HsPoolExportRowDto> queryIncrementNewBondRowList(@Param("poolIds") List<Long> poolIds,
                                                          @Param("listDateCutoff") String listDateCutoff);

    /**
     * 批量查询指定天数内入池的 CRMW 在池记录
     *
     * @param poolIds 投资池 ID 列表
     * @param repeatStartTime 入池时间下界
     * @return 每个投资池每个 CRMW 凭证最新一条在池记录
     */
    List<HsPoolExportRowDto> queryIncrementCrmwLatestRowList(@Param("poolIds") List<Long> poolIds,
                                                             @Param("repeatStartTime") Date repeatStartTime);

    /**
     * 批量将已导出调库日志的 export_flag 回填为 1
     *
     * @param adjustLogIds 本次主查询导出的调库日志 ID 列表
     * @return 更新记录数
     */
    int updateAdjustLogExportFlag(@Param("adjustLogIds") List<Long> adjustLogIds);

}
