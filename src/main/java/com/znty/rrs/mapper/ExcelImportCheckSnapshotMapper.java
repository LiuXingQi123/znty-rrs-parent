package com.znty.rrs.mapper;

import com.znty.rrs.entity.bo.SysImpTmpChkDetlBo;
import com.znty.rrs.entity.bo.SysImpTmpDetlBo;
import com.znty.rrs.entity.excelimport.ExcelImportCheckReq;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 批量读写 Excel 导入校验明细和来源行状态
 */
@Mapper
public interface ExcelImportCheckSnapshotMapper {

    /**
     * 批量新增校验项并回填主键
     *
     * @param items 同一校验版本的结果明细
     * @return 新增条数
     */
    int addCheckItemList(@Param("items") List<SysImpTmpChkDetlBo> items);

    /**
     * 查询本次校验的结果明细
     *
     * @param batchId 导入批次主键
     * @param version 校验版本
     * @param firstId 本批最小校验项主键
     * @param lastId 本批最大校验项主键
     * @param req 分页筛选及跨页勾选条件，查询整批快照时传 null
     * @return 按校验顺序排列的结果明细
     */
    List<SysImpTmpChkDetlBo> queryCheckItemList(@Param("batchId") Long batchId, @Param("version") String version,
            @Param("firstId") long firstId, @Param("lastId") long lastId, @Param("req") ExcelImportCheckReq req);

    /**
     * 删除已被替换或失效的校验结果
     *
     * @param batchId 导入批次主键
     * @param version 需删除的校验版本
     * @param firstId 本批最小校验项主键
     * @param lastId 本批最大校验项主键
     * @return 删除条数
     */
    int removeCheckItemList(@Param("batchId") Long batchId, @Param("version") String version,
            @Param("firstId") long firstId, @Param("lastId") long lastId);

    /**
     * 批量保存提交选用的流程
     *
     * @param batchId 导入批次主键
     * @param version 校验版本
     * @param items 实际修改流程的快照
     * @return 更新条数
     */
    int editCheckItemList(@Param("batchId") Long batchId, @Param("version") String version,
            @Param("items") List<SysImpTmpChkDetlBo> items);

    /**
     * 批量回写导入原始行的校验状态和已解析字段
     *
     * @param impId 导入批次号
     * @param items 本批待回写的原始行
     * @param crmw true=同时保存 CRMW 凭证和主体相关字段，false=仅保存通用字段
     * @return 更新条数
     */
    int editSourceItemCheckList(@Param("impId") String impId, @Param("items") List<SysImpTmpDetlBo> items,
            @Param("crmw") boolean crmw);

    /**
     * 一次标记多个已成功提交的来源行
     *
     * @param impId 导入批次号
     * @param ids 已提交来源行 ID
     * @return 更新条数
     */
    int editSourceItemSaveList(@Param("impId") String impId, @Param("ids") List<Long> ids);

    /**
     * 按来源行 ID 批量查询当前页配套项对应的流程主项
     *
     * @param batchId 导入批次主键
     * @param version 校验版本
     * @param firstId 本批最小校验项主键
     * @param lastId 本批最大校验项主键
     * @param sourceIds 当前页涉及的来源行 ID
     * @return 配套项对应的主项
     */
    List<SysImpTmpChkDetlBo> queryCheckFlowPrimaryList(@Param("batchId") Long batchId,
            @Param("version") String version, @Param("firstId") long firstId, @Param("lastId") long lastId,
            @Param("sourceIds") List<Long> sourceIds);
}
