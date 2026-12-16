package com.znty.rrs.mapper;

import com.znty.rrs.entity.bo.SysImpTmpChkDetlBo;
import com.znty.rrs.entity.bo.SysImpTmpDetlBo;
import com.znty.rrs.entity.excelimport.ExcelImportCheckReq;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 批量读写 Excel 导入校验明细和来源行状态
 */
@Mapper
public interface ExcelImportCheckSnapshotMapper {

    /**
     * 按本批来源行主键读取实际提交涉及的原始明细
     *
     * @param impId 导入批次号
     * @param ids 已勾选项对应的来源主键
     * @return 当前批次中仍有效的来源行
     */
    List<SysImpTmpDetlBo> queryAssetSourceItemList(@Param("impId") String impId, @Param("ids") List<Long> ids);

    /**
     * 回写基金或股票实际提交的来源行及其首条调库日志
     *
     * @param impId 导入批次号
     * @param refs 来源行主键到调库日志主键的对应关系
     * @return 已回写行数
     */
    int editAssetSourceItemSaveList(@Param("impId") String impId, @Param("refs") Map<Long, Long> refs);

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
     * @param positionsOnly 仅查询关键词及同组条件命中的展示序号，忽略状态和排序
     * @return 仅含展示序号的搜索结果，或按校验顺序排列的结果明细
     */
    List<SysImpTmpChkDetlBo> queryCheckItemList(@Param("batchId") Long batchId, @Param("version") String version,
            @Param("firstId") long firstId, @Param("lastId") long lastId, @Param("req") ExcelImportCheckReq req,
            @Param("positionsOnly") boolean positionsOnly);

    /**
     * 读取旧证券和主体快照中构建筛选状态所需的字段
     *
     * @param batchId 导入批次主键
     * @param version 校验版本
     * @param firstId 本批最小校验项主键
     * @param lastId 本批最大校验项主键
     * @return 按展示顺序排列的主键、分组和状态
     */
    List<SysImpTmpChkDetlBo> querySecurityFilterList(@Param("batchId") Long batchId, @Param("version") String version,
            @Param("firstId") long firstId, @Param("lastId") long lastId);

    /**
     * 按校验项主键读取分页或提交需要的快照
     *
     * @param batchId 导入批次主键
     * @param version 校验版本
     * @param ids 当前页、提交项或配套项来源主项的主键
     * @return 按原展示顺序排列的匹配快照
     */
    List<SysImpTmpChkDetlBo> queryCheckItemListByIds(@Param("batchId") Long batchId, @Param("version") String version,
            @Param("ids") List<Long> ids);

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

    /**
     * 按基金、股票来源组批量查询还可调整的主项，包括清空主项
     *
     * @param batchId 导入批次主键
     * @param version 当前校验版本
     * @param firstId 当前校验最小结果主键
     * @param lastId 当前校验最大结果主键
     * @param groupKeys 当前提交页配套项的分组标识
     * @return 分组主项及其默认流程快照
     */
    List<SysImpTmpChkDetlBo> queryAssetFlowPrimaryList(@Param("batchId") Long batchId,
            @Param("version") String version, @Param("firstId") long firstId, @Param("lastId") long lastId,
            @Param("groupKeys") List<String> groupKeys);
}
