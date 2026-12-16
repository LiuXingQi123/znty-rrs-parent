package com.znty.rrs.mapper;

import com.znty.rrs.entity.excelimport.AssetExcelCheckData.PoolMatch;
import com.znty.rrs.entity.excelimport.AssetClearPoolDto;
import com.znty.rrs.entity.excelimport.AssetExcelCheckData.PoolMember;
import com.znty.rrs.entity.excelimport.ExcelImportItemPage.FilterCounts;
import com.znty.rrs.entity.bo.SysImpTmpBo;
import com.znty.rrs.entity.bo.SysImpTmpDetlBo;
import java.util.Date;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 基金 Excel 导入临时批次、明细及目标池数据访问接口
 */
@Mapper
public interface FundPoolExcelImportMapper {

    /**
     * 新增基金导入批次
     *
     * 写入后将生成的主键回填到入参的 id 字段
     *
     * @param batch 包含锁定业务参数的基金导入批次
     * @return 受影响的行数
     */
    int addBatch(SysImpTmpBo batch);

    /**
     * 查询有效基金导入批次
     *
     * @param impId 基金导入批次号
     * @return 导入批次，未找到时为 null
     */
    SysImpTmpBo queryBatchByImpId(@Param("impId") String impId);

    /**
     * 锁定有效基金导入批次
     *
     * @param impId 需取得行锁的基金导入批次号
     * @return 被锁定的导入批次主键，无匹配记录时为 null
     */
    Long queryBatchIdForUpdate(@Param("impId") String impId);

    /**
     * 保存批次校验快照及计数
     *
     * @param batch 包含行级计数和服务器校验快照的批次
     * @return 受影响的行数
     */
    int editBatchCheckResult(SysImpTmpBo batch);

    /**
     * 保存批次提交结果
     *
     * @param batch 包含提交状态、说明和结果快照的批次
     * @return 受影响的行数
     */
    int editBatchSaveResult(SysImpTmpBo batch);

    /**
     * 取消未提交批次
     *
     * @param impId 尚未提交的基金导入批次号
     * @return 受影响的行数
     */
    int deleteBatchSoft(@Param("impId") String impId);

    /**
     * 批量插入基金原始明细
     *
     * @param items 保留原始七列和 Excel 物理行号的明细
     * @return 受影响的行数
     */
    int addItemList(@Param("list") List<SysImpTmpDetlBo> items);

    /**
     * 分页查询明细，配合 PageHelper
     *
     * @param impId 基金导入批次号
     * @param chkRslt 可选行级校验结果筛选
     * @param keyword 可选基金代码或名称关键字
     * @return 符合条件的导入明细列表
     */
    List<SysImpTmpDetlBo> queryItemPage(@Param("impId") String impId,
                                     @Param("chkRslt") String chkRslt, @Param("keyword") String keyword);

    /**
     * 按关键字一次统计基金导入明细各状态数量
     *
     * @param impId 基金导入批次号
     * @param keyword 基金代码或名称关键字
     * @return 命中关键字的全部、待校验、通过和失败行数
     */
    FilterCounts queryItemFilterCounts(@Param("impId") String impId, @Param("keyword") String keyword);

    /**
     * 查询当前批次全部有效明细
     *
     * @param impId 基金导入批次号
     * @return 符合条件的导入明细列表
     */
    List<SysImpTmpDetlBo> queryBatchItemList(@Param("impId") String impId);

    /**
     * 查询当前勾选基准对应的明细主键
     *
     * @param impId 基金导入批次号
     * @param mode 勾选基准范围
     * @return 对应的明细主键列表
     */
    List<Long> queryItemSelectionIds(@Param("impId") String impId, @Param("mode") String mode);

    /**
     * 按主键读取当前批次的勾选行
     *
     * @param impId 基金导入批次号
     * @param ids 明细主键列表
     * @return 按 Excel 行号排序的明细列表
     */
    List<SysImpTmpDetlBo> queryItemsByIds(@Param("impId") String impId, @Param("ids") List<Long> ids);

    /**
     * 将未再勾选且旧通过状态失效的明细恢复待校验
     *
     * @param impId 基金导入批次号
     * @param ids 需要清除旧状态的明细主键列表
     * @param updtTime 更新时间
     * @return 受影响的行数
     */
    int resetItemStatusByIds(@Param("impId") String impId, @Param("ids") List<Long> ids,
                             @Param("updtTime") Date updtTime);

    /**
     * 回写明细校验、目标池及权威基金名称
     *
     * @param item 包含校验结果、解析池及主档基金名称的来源明细
     * @return 受影响的行数
     */
    int editItemCheckResult(SysImpTmpDetlBo item);

    /**
     * 回写已提交来源行保存结果
     *
     * @param item 已成功生成基金审批申请的来源明细
     * @return 受影响的行数
     */
    int editItemSaveResult(SysImpTmpDetlBo item);

    /**
     * 逻辑删除当前批次明细
     *
     * @param impId 待取消的基金导入批次号
     * @return 受影响的行数
     */
    int deleteItemsByImpIdSoft(@Param("impId") String impId);

    /**
     * 按批匹配 Excel 中填写的父子池名称，保留匹配到多个投资池的结果
     *
     * @param names 待匹配的成对父子池名称
     * @return 支持基金的启用叶子池及其原始查找条件
     */
    List<PoolMatch> queryExcelPoolMatchList(@Param("names") List<PoolMatch> names);

    /**
     * 集中读取待清空投资池中已经生效的成员代码
     *
     * @param poolIds 待清空池的实际 ID
     * @return 按目标池及代码排列的有效成员
     */
    List<PoolMember> queryExcelPoolMemberList(@Param("poolIds") Set<Long> poolIds);

    /**
     * 统计多个目标池当前的有效基金成员数
     *
     * @param ids 本次获准查询的池
     * @return 当前有在池成员的目标池及成员数
     */
    List<AssetClearPoolDto> queryClearPoolCountList(@Param("ids") List<Long> ids);
}
