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
 * 股票 Excel 导入临时批次、明细及目标池数据访问接口
 */
@Mapper
public interface StockPoolExcelImportMapper {

    /**
     * 新增股票导入批次
     *
     * 写入后将生成的主键回填到入参的 id 字段
     *
     * @param batch 包含锁定业务参数的股票导入批次
     * @return 受影响的行数
     */
    int addBatch(SysImpTmpBo batch);

    /**
     * 查询有效股票导入批次
     *
     * @param impId 股票导入批次号
     * @return 导入批次，未找到时为 null
     */
    SysImpTmpBo queryBatchByImpId(@Param("impId") String impId);

    /**
     * 锁定有效股票导入批次
     *
     * @param impId 需取得行锁的股票导入批次号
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
     * @param impId 尚未提交的股票导入批次号
     * @return 受影响的行数
     */
    int deleteBatchSoft(@Param("impId") String impId);

    /**
     * 批量插入股票原始明细
     *
     * @param items 保留原始四列和 Excel 物理行号的明细
     * @return 受影响的行数
     */
    int addItemList(@Param("list") List<SysImpTmpDetlBo> items);

    /**
     * 分页查询明细，配合 PageHelper
     *
     * @param impId 股票导入批次号
     * @param chkRslt 可选行级校验结果筛选
     * @param keyword 可选股票代码或名称关键字
     * @return 符合条件的导入明细列表
     */
    List<SysImpTmpDetlBo> queryItemPage(@Param("impId") String impId,
                                     @Param("chkRslt") String chkRslt, @Param("keyword") String keyword);

    /**
     * 按关键字统计各行级校验状态的明细数量
     *
     * @param impId 股票导入批次号
     * @param keyword 可选股票代码或名称关键字
     * @return 全部、待校验、通过、失败的命中数量
     */
    FilterCounts queryItemFilterCounts(@Param("impId") String impId, @Param("keyword") String keyword);

    /**
     * 按校验基准模式查询导入明细主键列表
     *
     * @param impId 股票导入批次号
     * @param mode 基准模式：all / eligible / passed
     * @return 导入明细主键列表
     */
    List<Long> queryItemSelectionIds(@Param("impId") String impId, @Param("mode") String mode);

    /**
     * 按主键列表批量查询导入明细
     *
     * @param impId 股票导入批次号
     * @param ids 待读取的导入明细主键列表
     * @return 按行号排序的导入明细列表
     */
    List<SysImpTmpDetlBo> queryItemsByIds(@Param("impId") String impId, @Param("ids") List<Long> ids);

    /**
     * 将本次未勾选的旧通过明细重置为待校验状态
     *
     * @param impId 股票导入批次号
     * @param ids 待重置的导入明细主键列表
     * @param updtTime 本次更新时间
     * @return 受影响的行数
     */
    int resetItemStatusByIds(@Param("impId") String impId, @Param("ids") List<Long> ids,
                             @Param("updtTime") Date updtTime);

    /**
     * 查询当前批次全部有效明细
     *
     * @param impId 股票导入批次号
     * @return 符合条件的导入明细列表
     */
    List<SysImpTmpDetlBo> queryBatchItemList(@Param("impId") String impId);

    /**
     * 回写明细校验、目标池及权威股票名称
     *
     * @param item 包含校验结果、解析池及主档股票名称的来源明细
     * @return 受影响的行数
     */
    int editItemCheckResult(SysImpTmpDetlBo item);

    /**
     * 回写已提交来源行保存结果
     *
     * @param item 已成功生成股票审批申请的来源明细
     * @return 受影响的行数
     */
    int editItemSaveResult(SysImpTmpDetlBo item);

    /**
     * 逻辑删除当前批次明细
     *
     * @param impId 待取消的股票导入批次号
     * @return 受影响的行数
     */
    int deleteItemsByImpIdSoft(@Param("impId") String impId);

    /**
     * 按批匹配 Excel 中填写的父子池名称，保留匹配到多个投资池的结果
     *
     * @param names 待匹配的成对父子池名称
     * @return 支持股票的启用叶子池及其原始查找条件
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
     * 统计多个目标池当前的有效股票成员数
     *
     * @param ids 本次获准查询的池
     * @return 当前有在池成员的目标池及成员数
     */
    List<AssetClearPoolDto> queryClearPoolCountList(@Param("ids") List<Long> ids);
}
