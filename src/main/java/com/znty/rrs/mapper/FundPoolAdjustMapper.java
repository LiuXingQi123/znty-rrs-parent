package com.znty.rrs.mapper;

import com.znty.rrs.entity.excelimport.AssetExcelCheckData.State;
import com.znty.rrs.entity.bo.AdjustFundSnapshotBo;
import com.znty.rrs.entity.bo.FundAdjustLogBo;
import com.znty.rrs.entity.bo.FundAdjustStepBo;
import com.znty.rrs.entity.bo.FundInfoBo;
import com.znty.rrs.entity.bo.PoolRelationBo;
import com.znty.rrs.entity.common.SecurityTypeOptionDto;
import com.znty.rrs.entity.fundpooladjust.FundAdjustLogDto;
import com.znty.rrs.entity.fundpooladjust.FundInfoDto;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustReq;
import com.znty.rrs.entity.fundpooladjust.FundPoolDto;
import com.znty.rrs.entity.fundpooladjust.FundPoolStatusDto;
import java.util.Date;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 基金池调整数据访问接口
 */
@Mapper
public interface FundPoolAdjustMapper {

    /**
     * 分页查询有效基金
     *
     * @param req 基金筛选条件
     * @return 有效基金信息列表
     */
    List<FundInfoDto> queryFundPage(FundPoolAdjustReq req);

    /**
     * 查询有效基金产品类型
     *
     * @return 基金类型选项列表
     */
    List<SecurityTypeOptionDto> queryFundTypeList();

    /**
     * 查询基金基础信息
     *
     * @param fundCode 基金代码
     * @return 基金基础信息，不存在时返回 null
     */
    FundInfoBo queryFundByCode(@Param("fundCode") String fundCode);

    /**
     * 按基金代码查询详情和产品类型名称
     *
     * @param fundCode 基金代码
     * @return 基金详情，不存在时返回 null
     */
    FundInfoDto queryFundDetailByCode(@Param("fundCode") String fundCode);

    /**
     * 按一批代码查询当前基金主档
     *
     * @param codes 待匹配的代码
     * @return 已匹配的主档列表
     */
    List<FundInfoBo> queryExcelMasterList(@Param("codes") List<String> codes);

    /**
     * 批量查询基金的有效在池、在途、有效临时代码及近期申请
     *
     * @param codes 本批主档代码
     * @param userId 提交人 ID，校验时为空
     * @param recentSince 近期申请的起始时间，校验时为空
     * @return 本批代码的池状态、有效临时代码及申请记录
     */
    List<State> queryExcelStateList(@Param("codes") List<String> codes,
                                    @Param("userId") String userId, @Param("recentSince") Date recentSince);

    /**
     * 按主键顺序锁定基金主档并读取最新状态，供调库及临时代码变更共用
     *
     * 清除当前 SqlSession 的查询缓存，保证锁后日志及步骤复核不复用锁前结果
     *
     * @param fundCodes 需要锁定的非空基金代码列表
     * @return 按主键升序排列的当前基金主档
     */
    List<FundInfoBo> queryFundListForUpdate(@Param("fundCodes") List<String> fundCodes);

    /**
     * 查询基金当前所在池
     *
     * @param fundCode 基金代码
     * @return 基金池状态列表
     */
    List<FundPoolStatusDto> queryFundPoolStatusList(@Param("fundCode") String fundCode);

    /**
     * 查询基金当前所在池 ID
     *
     * @param fundCode 基金代码
     * @return 基金所在池 ID 列表
     */
    List<Long> queryFundCurrentPoolIdList(@Param("fundCode") String fundCode);

    /**
     * 查询基金调库记录；未指定批次时仅返回未结束流程
     *
     * @param req 调库批次号或调库记录 ID
     * @return 基金调库记录列表
     */
    List<FundAdjustLogDto> queryAdjustLogList(FundPoolAdjustReq req);

    /**
     * 查询指定批次或调库记录的基金审批步骤
     *
     * @param adjustLogId 调库记录 ID
     * @param adjustBatchNo 调库批次号
     * @return 基金审批步骤列表
     */
    List<FundAdjustStepBo> queryAdjustStepList(@Param("adjustLogId") Long adjustLogId,
                                                @Param("adjustBatchNo") String adjustBatchNo);

    /**
     * 查询指定批次或调库记录的基金审批步骤，批次号优先
     *
     * @param adjustLogId 调库记录 ID
     * @param adjustBatchNo 调库批次号
     * @return 基金审批步骤列表
     */
    List<FundAdjustStepBo> queryAdjustStepByBatchList(@Param("adjustLogId") Long adjustLogId,
                                                       @Param("adjustBatchNo") String adjustBatchNo);

    /**
     * 按 ID 查询基金流程步骤
     *
     * @param id 流程步骤 ID
     * @return 基金流程步骤，不存在时返回 null
     */
    FundAdjustStepBo queryAdjustStepById(@Param("id") Long id);

    /**
     * 查询指定处理人在当前审批节点的待办步骤
     *
     * @param adjustLogId 调库记录 ID
     * @param adjustBatchNo 调库批次号
     * @param flowNodeId 当前审批节点 ID
     * @param handlerId 处理人 ID
     * @return 待处理步骤，不存在时返回 null
     */
    FundAdjustStepBo queryPendingStepByHandler(@Param("adjustLogId") Long adjustLogId,
                                                @Param("adjustBatchNo") String adjustBatchNo,
                                                @Param("flowNodeId") Long flowNodeId,
                                                @Param("handlerId") String handlerId);

    /**
     * 乐观更新待处理步骤
     *
     * @param id 流程步骤 ID
     * @param stepStatus 更新后的步骤状态
     * @param processAction 处理动作
     * @param processComment 处理意见
     * @return 受影响的行数
     */
    int editAdjustStepProcess(@Param("id") Long id, @Param("stepStatus") String stepStatus,
                              @Param("processAction") String processAction,
                              @Param("processComment") String processComment);

    /**
     * 查询当前节点剩余待处理步骤数
     *
     * @param adjustLogId 调库记录 ID
     * @param adjustBatchNo 调库批次号
     * @param flowNodeId 当前审批节点 ID
     * @return 剩余待处理步骤数
     */
    int queryPendingStepCountByNode(@Param("adjustLogId") Long adjustLogId,
                                    @Param("adjustBatchNo") String adjustBatchNo,
                                    @Param("flowNodeId") Long flowNodeId);

    /**
     * 将同节点其他待处理步骤标记为跳过
     *
     * @param id 当前处理的步骤 ID
     * @param adjustLogId 调库记录 ID
     * @param adjustBatchNo 调库批次号
     * @param flowNodeId 当前审批节点 ID
     * @param stepStatus 跳过状态码
     * @return 受影响的行数
     */
    int editOtherPendingStepSkipped(@Param("id") Long id, @Param("adjustLogId") Long adjustLogId,
                                    @Param("adjustBatchNo") String adjustBatchNo,
                                    @Param("flowNodeId") Long flowNodeId,
                                    @Param("stepStatus") String stepStatus);

    /**
     * 更新批次审核状态
     *
     * @param adjustBatchNo 调库批次号
     * @param auditStatus 更新后的审核状态
     * @return 受影响的行数
     */
    int editAdjustLogAuditStatus(@Param("adjustBatchNo") String adjustBatchNo,
                                 @Param("auditStatus") String auditStatus,
                                 @Param("auditTime") Date auditTime);

    /**
     * 更新驳回待修改批次的调整原因和意见
     *
     * @param adjustBatchNo 当前待办所属批次号
     * @param adjustReason 调整原因，null 表示不修改
     * @param adjustAdvice 调整意见，null 表示不修改
     * @return 受影响的行数
     */
    int editAdjustLogReasonAdvice(@Param("adjustBatchNo") String adjustBatchNo,
                                  @Param("adjustReason") String adjustReason,
                                  @Param("adjustAdvice") String adjustAdvice);

    /**
     * 查询批次调整日志
     *
     * @param adjustBatchNo 调库批次号
     * @return 批次调库记录列表
     */
    List<FundAdjustLogBo> queryAdjustLogListForAudit(@Param("adjustBatchNo") String adjustBatchNo);

    /**
     * 新增基金池状态记录
     *
     * @param log 审批通过的基金调库记录
     * @return 受影响的行数
     */
    int addFundPoolStatus(FundAdjustLogBo log);

    /**
     * 逻辑删除基金在目标池的有效状态
     *
     * @param fundCode 基金代码
     * @param targetPoolId 目标池 ID
     * @return 受影响的行数
     */
    int deleteFundPoolStatus(@Param("fundCode") String fundCode, @Param("targetPoolId") Long targetPoolId);

    /**
     * 批量新增已经直通的基金在池状态
     *
     * @param items 已获批且具有日志 ID 的调入记录
     * @return 受影响的行数
     */
    int addExcelPoolStatusList(@Param("items") List<FundAdjustLogBo> items);

    /**
     * 批量结束已直通调出的基金在池状态
     *
     * @param items 已获批的调出记录，按主档代码和目标池匹配
     * @return 受影响的行数
     */
    int deleteExcelPoolStatusList(@Param("items") List<FundAdjustLogBo> items);

    /**
     * 查询基金在指定池的入池时间
     *
     * @param fundCode 基金代码
     * @param targetPoolId 目标池 ID
     * @return 基金入池时间，不存在时返回 null
     */
    Date queryFundPoolEntryTime(@Param("fundCode") String fundCode, @Param("targetPoolId") Long targetPoolId);

    /**
     * 查询各池当前基金数
     *
     * @return 各池当前基金数量列表
     */
    List<FundPoolDto> queryPoolCurrentCountList();

    /**
     * 查询指定池当前基金数
     *
     * @param poolId 投资池 ID
     * @return 指定池当前基金数量
     */
    int queryPoolCurrentCount(@Param("poolId") Long poolId);

    /**
     * 查询全量池关系
     *
     * @return 全量池关系列表
     */
    List<PoolRelationBo> queryAllPoolRelationList();

    /**
     * 查询指定日期是否在池开放区间
     *
     * @param poolId 投资池 ID
     * @param today 待判断日期
     * @return true=指定日期在池开放区间内，false=不在池开放区间内
     */
    boolean queryPoolInOpenDay(@Param("poolId") Long poolId, @Param("today") String today);

    /**
     * 查询基金是否存在进行中的目标池流程
     *
     * @param fundCode 基金代码
     * @param targetPoolId 目标池 ID
     * @param excludedBatchNo 排除的当前审批批次号
     * @return true=存在进行中的目标池流程，false=不存在
     */
    boolean queryFundHasPendingProcess(@Param("fundCode") String fundCode,
                                       @Param("targetPoolId") Long targetPoolId,
                                       @Param("excludedBatchNo") String excludedBatchNo);

    /**
     * 查询基金当前存在待处理步骤的目标池 ID 列表，供顶级池组并发拦截使用
     *
     * @param fundCode 基金代码
     * @param excludedBatchNo 排除的当前审批批次号，可为空
     * @return 存在待处理步骤的目标池 ID 列表
     */
    List<Long> queryFundPendingPoolIdList(@Param("fundCode") String fundCode,
                                          @Param("excludedBatchNo") String excludedBatchNo);

    /**
     * 查询最近短时间内是否已提交相同申请
     *
     * @param fundCode 基金代码
     * @param targetPoolId 目标池 ID
     * @param adjustMode 调整方向
     * @param adjusterId 调整人 ID
     * @return true=存在近期重复申请，false=不存在
     */
    boolean queryRecentDuplicate(@Param("fundCode") String fundCode,
                                 @Param("targetPoolId") Long targetPoolId,
                                 @Param("adjustMode") String adjustMode,
                                 @Param("adjusterId") String adjusterId);

    /**
     * 新增基金调库记录
     *
     * 写入后将生成的主键回填到入参的 id 字段
     *
     * @param log 基金调库记录
     * @return 受影响的行数
     */
    int addAdjustLog(FundAdjustLogBo log);

    /**
     * 批量写入基金 Excel 调库日志
     *
     * 写入后将生成的主键回填到各元素的 id 字段
     *
     * @param items 待写入的调库日志
     * @return 受影响的行数
     */
    int addExcelAdjustLogList(@Param("items") List<FundAdjustLogBo> items);

    /**
     * 新增基金调库步骤
     *
     * 写入后将生成的主键回填到入参的 id 字段
     *
     * @param step 基金调库流程步骤
     * @return 受影响的行数
     */
    int addAdjustStep(FundAdjustStepBo step);

    /**
     * 批量写入基金 Excel 调库的初始审批步骤
     *
     * @param items 待写入的审批步骤
     * @return 受影响的行数
     */
    int addExcelAdjustStepList(@Param("items") List<FundAdjustStepBo> items);

    /**
     * 新增单笔基金调库信息快照
     *
     * 写入后将生成的主键回填到入参的 id 字段
     *
     * @param snapshot 基金调库信息快照
     * @return 受影响的行数
     */
    int addAdjustFundSnapshot(AdjustFundSnapshotBo snapshot);

    /**
     * 按调库日志 ID 和基金代码查询该笔提交的基金信息快照
     *
     * @param adjustLogId 基金调库日志 ID
     * @param fundCode 基金代码
     * @return 基金信息快照详情，不存在时返回 null
     */
    FundInfoDto queryFundSnapshotDetailByAdjustLogId(@Param("adjustLogId") Long adjustLogId,
                                                     @Param("fundCode") String fundCode);

    /**
     * 按调库批次号和基金代码查询该批次的基金信息快照
     *
     * @param adjustBatchNo 基金调库批次号
     * @param fundCode 基金代码
     * @return 基金信息快照详情，不存在时返回 null
     */
    FundInfoDto queryFundSnapshotDetailByBatchNo(@Param("adjustBatchNo") String adjustBatchNo,
                                                 @Param("fundCode") String fundCode);
}
