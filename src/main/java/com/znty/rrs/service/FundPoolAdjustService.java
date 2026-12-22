package com.znty.rrs.service;

import com.znty.rrs.common.constants.BusinessSwitches;
import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.ApprovalStrategy;
import com.znty.rrs.common.enums.AttachmentCategory;
import com.znty.rrs.common.enums.AttachmentPurpose;
import com.znty.rrs.common.enums.AuditStatus;
import com.znty.rrs.common.enums.FlowStatus;
import com.znty.rrs.common.enums.FlowType;
import com.znty.rrs.common.enums.FundInvestmentType;
import com.znty.rrs.common.enums.HandlerType;
import com.znty.rrs.common.enums.NodeType;
import com.znty.rrs.common.enums.PermissionType;
import com.znty.rrs.common.enums.PoolCategory;
import com.znty.rrs.common.enums.PoolType;
import com.znty.rrs.common.enums.ProcessAction;
import com.znty.rrs.common.enums.RelationType;
import com.znty.rrs.common.enums.StepStatus;
import com.znty.rrs.common.util.AdminUserIdUtil;
import com.znty.rrs.common.util.AssetExcelAdjustRules;
import com.znty.rrs.common.util.AssetExcelFlowOptionHelper;
import com.znty.rrs.entity.excelimport.AssetExcelCheckData;
import com.znty.rrs.entity.excelimport.AssetExcelClearReq;
import com.znty.rrs.entity.bo.AdjustFundSnapshotBo;
import com.znty.rrs.entity.bo.FlowDefinitionBo;
import com.znty.rrs.entity.bo.FlowEdgeBo;
import com.znty.rrs.entity.bo.FlowNodeBo;
import com.znty.rrs.entity.bo.FlowVersionBo;
import com.znty.rrs.entity.bo.FundAdjustLogBo;
import com.znty.rrs.entity.bo.FundAdjustStepBo;
import com.znty.rrs.entity.bo.FundInfoBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.NodeApprovalConfigBo;
import com.znty.rrs.entity.bo.NodeApprovalHandlerBo;
import com.znty.rrs.entity.bo.PoolPermissionBo;
import com.znty.rrs.entity.bo.PoolRelationBo;
import com.znty.rrs.entity.bo.RoleBo;
import com.znty.rrs.entity.bo.UserBo;
import com.znty.rrs.entity.common.SecurityTypeOptionDto;
import com.znty.rrs.entity.fundpooladjust.FundAdjustLogDto;
import com.znty.rrs.entity.fundpooladjust.FundAdjustCheckDto;
import com.znty.rrs.entity.fundpooladjust.FundAdjustCheckReq;
import com.znty.rrs.entity.fundpooladjust.FundAdjustSubmitDto;
import com.znty.rrs.entity.fundpooladjust.FundInfoDto;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustReq;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustSubmitReq;
import com.znty.rrs.entity.fundpooladjust.FundPoolDto;
import com.znty.rrs.entity.fundpooladjust.FundPoolStatusDto;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.FundPoolAdjustMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.TempFundCodeMapper;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.annotation.Resource;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 校验和提交基金池调入调出申请
 *
 * 为页面、批量调库和 Excel 导入共用基金在池状态、调库条件及流程候选的判断
 * 提交时保存基金调库日志、附件和审批步骤，直通项或终审通过项复核后更新基金池状态
 * {@link FundPoolAdjustFlowService} 在结束审批时调用本类完成生效前复核和落池
 */
@Service
public class FundPoolAdjustService {

    /** 管理员用户 ID */
    private static final String ADMIN_USER_ID = "1";

    /** 基金调库附件关联表 */
    private static final String FUND_ADJUST_LOG_TABLE = "ip_adjust_log_fund";

    /** 基金品种编码 */
    private static final String FUND_VARIETY_TOKEN = "\"fund\"";

    /** 启用状态 */
    private static final String ENABLED = "enabled";

    /** 手工调整项 */
    private static final String ITEM_MANUAL = "manual";

    /** 联动调整项 */
    private static final String ITEM_LINKAGE = "linkage";

    /** 互斥调整项 */
    private static final String ITEM_MUTEX = "mutex";

    /** 基金池调整数据访问组件 */
    @Resource
    private FundPoolAdjustMapper fundPoolAdjustMapper;

    /** 通用投资池数据访问组件 */
    @Resource
    private InvestmentPoolMapper investmentPoolMapper;

    /** 通用流程定义数据访问组件 */
    @Resource
    private FlowMapper flowMapper;

    /** 投资池公共服务 */
    @Resource
    private InvestmentPoolService investmentPoolService;

    /** 附件公共服务 */
    @Resource
    private SysAttachmentService sysAttachmentService;

    /** 基金临时代码登记数据访问组件，用于 O32 人工处理判断 */
    @Resource
    private TempFundCodeMapper tempFundCodeMapper;

    /** 临时代码是否和正式代码一样自动通过 O32 节点 */
    private boolean temporaryCodeO32AutoApproval = BusinessSwitches.TEMPORARY_CODE_O32_AUTO_APPROVAL;

    /**
     * 分页查询有效基金
     *
     * 执行顺序：
     * 1. 按请求的页码和每页条数开启分页，并用筛选条件查询记录
     * 2. 将本页记录和查询总条数一起返回
     *
     * @param req 基金代码、名称、类型及分页条件
     * @return 分页基金信息列表
     */
    public PageResult<FundInfoDto> queryFundPage(FundPoolAdjustReq req) {
        // 在查询基金列表前设置分页条件
        Page<FundInfoDto> page = PageHelper.startPage(req.getPageIndex(), req.getPageSize());
        List<FundInfoDto> records = fundPoolAdjustMapper.queryFundPage(req);
        return new PageResult<>(records, page.getTotal(), req.getPageIndex(), req.getPageSize());
    }

    /**
     * 查询有效基金产品类型
     *
     * 执行顺序：
     * 1. 查询调整历史中出现的基金类型选项
     *
     * @return 基金类型选项列表
     */
    public List<SecurityTypeOptionDto> queryFundTypeList() {
        return fundPoolAdjustMapper.queryFundTypeList();
    }

    /**
     * 查询基金只读基础信息
     *
     * 执行顺序：
     * 1. 校验基金代码
     * 2. 非新发起调库且携带日志 ID 或批次号时，优先回显该笔提交快照
     * 3. 新发起调库或缺少本笔快照（如批量/Excel 调库）时，回退读取当前主档信息
     *
     * @param req 需携带基金代码的查询条件
     * @return 基金只读基础信息
     */
    public FundInfoDto queryFundDetail(FundPoolAdjustReq req) {
        String fundCode = req.getFundCode();
        if (fundCode == null || fundCode.trim().isEmpty()) {
            throw new BizException("基金代码不能为空");
        }
        String code = fundCode.trim();
        boolean newAdjustment = req.isNewAdjustment() && req.getAdjustLogId() == null;
        FundInfoDto dto = null;
        // 1. 非新发起调库时优先按日志 ID 或批次号回显提交快照
        if (!newAdjustment) {
            if (req.getAdjustLogId() != null) {
                dto = fundPoolAdjustMapper.queryFundSnapshotDetailByAdjustLogId(req.getAdjustLogId(), code);
            } else if (req.getAdjustBatchNo() != null && !req.getAdjustBatchNo().trim().isEmpty()) {
                dto = fundPoolAdjustMapper.queryFundSnapshotDetailByBatchNo(req.getAdjustBatchNo().trim(), code);
            }
        }
        // 2. 新发起调库或未生成快照时回退读取基金主档
        if (dto == null) {
            dto = fundPoolAdjustMapper.queryFundDetailByCode(code);
        }
        if (dto == null) {
            throw new BizException("基金不存在或已删除");
        }
        return dto;
    }

    /**
     * 查询当前用户可调整的基金池
     *
     * 执行顺序：
     * 1. 校验基金可调整状态并读取基金信息
     * 2. 保留支持该基金市场的投资池及其祖先节点
     * 3. 按调入和调出方向收集投资池互斥关系
     * 4. 组装前端展示所需的池信息、当前数量及互斥池 ID
     *
     * @param req 需携带基金代码和当前用户 ID 的查询条件
     * @return 当前用户可调整的基金池列表
     */
    public List<FundPoolDto> queryAdjustPoolList(FundPoolAdjustReq req) {
        // 1. 校验基金可调整状态并读取基金信息
        FundInfoBo fund = requireFund(req.getFundCode(), true);
        List<InvestmentPoolBo> allPools = investmentPoolMapper.queryPoolList();
        if (!AdminUserIdUtil.isAdminUser(req.getCurrentUserId())) {
            // 解析用户 ID 并按调整权限过滤可见投资池
            allPools = filterPoolsByPermission(allPools, parseUserId(req.getCurrentUserId()));
        }
        // 2. 保留支持该基金市场的投资池及其祖先节点
        allPools = retainFundPoolsAndAncestors(allPools, fund.getMarketCode());
        Map<Long, Integer> countMap = fundPoolAdjustMapper.queryPoolCurrentCountList().stream()
                .collect(Collectors.toMap(FundPoolDto::getId, FundPoolDto::getCurrentCount));
        Map<Long, List<Long>> inMutexMap = new HashMap<>();
        Map<Long, List<Long>> outMutexMap = new HashMap<>();
        // 3. 按调入和调出方向收集投资池互斥关系
        for (PoolRelationBo relation : fundPoolAdjustMapper.queryAllPoolRelationList()) {
            if (RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())) {
                inMutexMap.computeIfAbsent(relation.getPoolId(), key -> new ArrayList<>())
                        .add(relation.getRelationPoolId());
            } else if (RelationType.OUT_MUTEX.getCode().equals(relation.getRelationType())) {
                outMutexMap.computeIfAbsent(relation.getPoolId(), key -> new ArrayList<>())
                        .add(relation.getRelationPoolId());
            }
        }
        List<FundPoolDto> result = new ArrayList<>();
        // 4. 组装前端展示所需的池信息、当前数量及互斥池 ID
        for (InvestmentPoolBo pool : allPools) {
            FundPoolDto dto = new FundPoolDto();
            dto.setId(pool.getId());
            dto.setParentId(pool.getParentId());
            dto.setPoolName(pool.getPoolName());
            dto.setPoolCode(pool.getPoolCode());
            dto.setPoolType(pool.getPoolType());
            dto.setPoolLevel(pool.getPoolLevel());
            dto.setMaxCapacity(pool.getMaxCapacity());
            dto.setCurrentCount(countMap.getOrDefault(pool.getId(), 0));
            dto.setInMutexPoolIds(inMutexMap.getOrDefault(pool.getId(), Collections.emptyList()));
            dto.setOutMutexPoolIds(outMutexMap.getOrDefault(pool.getId(), Collections.emptyList()));
            result.add(dto);
        }
        return result;
    }

    /**
     * 查询基金当前所在池，不查询发行主体或债券池
     *
     * 执行顺序：
     * 1. 校验基金代码及基金记录是否存在
     * 2. 用投资池全路径名称补全基金当前池展示信息
     *
     * @param req 需携带基金代码的查询条件
     * @return 基金当前池状态列表
     */
    public List<FundPoolStatusDto> queryFundPoolStatus(FundPoolAdjustReq req) {
        String fundCode = req.getFundCode();
        // 1. 校验基金代码及基金记录是否存在
        requireFund(fundCode, false);
        List<FundPoolStatusDto> statuses = fundPoolAdjustMapper.queryFundPoolStatusList(fundCode.trim());
        Map<Long, String> fullNameMap = investmentPoolService.queryPoolFullNameMap();
        // 2. 用投资池全路径名称补全基金当前池展示信息
        for (FundPoolStatusDto status : statuses) {
            String fullName = fullNameMap.get(status.getTargetPoolId());
            if (fullName != null && !fullName.isEmpty()) {
                status.setPoolName(fullName);
            }
        }
        return statuses;
    }

    /**
     * 查询基金调库记录，详情页按批次展示完整上下文
     *
     * 执行顺序：
     * 1. 检查基金代码不能为空
     * 2. 查询调库记录列表（全量，不分页）
     *
     * @param req 需携带基金代码的查询条件
     * @return 基金调库记录列表
     */
    public List<FundAdjustLogDto> queryAdjustLogList(FundPoolAdjustReq req) {
        if (req.getFundCode() == null || req.getFundCode().trim().isEmpty()) {
            throw new BizException("基金代码不能为空");
        }
        return fundPoolAdjustMapper.queryAdjustLogList(req);
    }

    /**
     * 查询基金调库审批步骤，批次号优先于单条记录 ID
     *
     * 执行顺序：
     * 1. 查询指定调库记录或同批次共用流程的步骤列表
     *
     * @param req 需携带批次号或调库记录 ID 的查询条件
     * @return 基金调库审批步骤列表
     */
    public List<FundAdjustStepBo> queryAdjustStepList(FundPoolAdjustReq req) {
        if (req.getAdjustLogId() == null
                && (req.getAdjustBatchNo() == null || req.getAdjustBatchNo().trim().isEmpty())) {
            throw new BizException("调库记录 ID 或批次号不能为空");
        }
        return fundPoolAdjustMapper.queryAdjustStepList(req.getAdjustLogId(), req.getAdjustBatchNo());
    }

    /**
     * 基金调库最终审批落池前，按当前基金状态重新校验批次中的全部调整项
     *
     * 执行顺序：
     * 1. 锁定待落池基金主档，与临时代码变更串行处理
     * 2. 使用已锁定的当前主档复核基金状态
     *
     * @param logs 同一基金调库批次的日志列表
     */
    public void recheckBeforeFinalApproval(List<FundAdjustLogBo> logs) {
        if (logs == null || logs.isEmpty()) {
            throw new BizException("基金调库批次记录不存在");
        }
        FundAdjustLogBo firstLog = logs.get(0);
        // 1. 锁定待落池基金主档，与临时代码变更串行处理
        Map<String, FundInfoBo> lockedFunds = lockFundList(Collections.singletonList(firstLog.getFundCode()));
        // 2. 使用已锁定的当前主档复核基金状态、权限、规则及报告
        // 同批日志以实际发起流程的主项识别 Excel 来源
        boolean excelImport = logs.stream().anyMatch(log -> AssetExcelAdjustRules.isExcelType(log.getAdjustType()));
        // 从锁定主档映射中校验并读取目标基金记录
        FundInfoBo fund = requireLoadedFund(firstLog.getFundCode(), lockedFunds, !excelImport);
        Map<Long, InvestmentPoolBo> poolMap = investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> currentPoolIds = new HashSet<>(fundPoolAdjustMapper.queryFundCurrentPoolIdList(fund.getFundCode()));
        List<PoolRelationBo> relations = excelImport ? Collections.emptyList() : fundPoolAdjustMapper.queryAllPoolRelationList();
        Set<Long> sourcePoolIds = new HashSet<>(currentPoolIds);
        Set<Long> batchInPoolIds = new HashSet<>();
        Set<Long> batchOutPoolIds = new HashSet<>();
        for (FundAdjustLogBo log : logs) {
            if (log != null && log.getTargetPoolId() != null) {
                if (AdjustMode.IN.getCode().equals(log.getAdjustMode())) {
                    sourcePoolIds.add(log.getTargetPoolId());
                    batchInPoolIds.add(log.getTargetPoolId());
                } else if (AdjustMode.OUT.getCode().equals(log.getAdjustMode())) {
                    batchOutPoolIds.add(log.getTargetPoolId());
                }
            }
        }
        String adjusterId = firstLog.getAdjusterId();
        // 解析调整人 ID 并按权限加载其可调整的投资池集合
        Set<Long> adjustablePoolIds = excelImport || AdminUserIdUtil.isAdminUser(adjusterId)
                ? poolMap.keySet()
                : queryAdjustablePoolIds(parseUserId(adjusterId));
        for (FundAdjustLogBo log : logs) {
            if (log == null || !fund.getFundCode().equals(log.getFundCode())) {
                throw new BizException("基金调库批次包含无效记录");
            }
            // 确认本条调库记录的目标投资池仍然存在
            InvestmentPoolBo pool = requirePool(poolMap, log.getTargetPoolId());
            if (!excelImport && !adjustablePoolIds.contains(pool.getId())) {
                throw new BizException("调整人已无目标投资池调整权限：" + pool.getPoolName());
            }
            // 按当前池状态和顶级池组在途情况复核本条调整规则，并排除正在审批的批次
            List<String> failures = excelImport
                    ? AssetExcelAdjustRules.validateState("基金", log.getAdjustMode(), currentPoolIds.contains(pool.getId()),
                            () -> hasPendingProcessInPoolGroup(fund.getFundCode(), pool.getId(), poolMap, log.getAdjustBatchNo(), null))
                    : validatePoolAdjust(fund, pool, log.getAdjustMode(), currentPoolIds, sourcePoolIds, poolMap, relations,
                            log.getAdjustBatchNo(), false, null, batchInPoolIds, batchOutPoolIds, log.getFundScore(), true);
            if (!failures.isEmpty()) {
                throw new BizException(pool.getPoolName() + "：" + String.join("；", failures));
            }
            if (!excelImport && sysAttachmentService != null) {
                boolean isManual = "手工调整".equals(log.getAdjustType()) || "手动批量调整".equals(log.getAdjustType());
                String restriction = isManual
                        ? (AdjustMode.IN.getCode().equals(log.getAdjustMode())
                                ? pool.getInReportRestriction() : pool.getOutReportRestriction())
                        : "none";
                sysAttachmentService.validateFundBoundReports(log.getId(), restriction);
                String materialRestriction = isManual
                        ? (AdjustMode.IN.getCode().equals(log.getAdjustMode())
                                ? pool.getInMaterialRestriction() : pool.getOutMaterialRestriction())
                        : "none";
                sysAttachmentService.validateFundBoundMaterials(log.getId(), materialRestriction);
            }
        }
    }

    /**
     * 将基金调库审批通过的整批日志应用到当前基金池状态
     *
     * 执行顺序：
     * 1. 逐项新增基金投资池状态
     * 2. 删除基金投资池状态
     *
     * @param logs 已通过审批的同批次调库日志
     */
    public void applyPoolStatusChanges(List<FundAdjustLogBo> logs) {
        // Excel 调出已不在池的对象时，池状态无需再次删除
        boolean excelImport = logs.stream().anyMatch(log -> AssetExcelAdjustRules.isExcelType(log.getAdjustType()));
        for (FundAdjustLogBo log : logs) {
            if (AdjustMode.IN.getCode().equals(log.getAdjustMode())) {
                // 调入时新增基金当前池状态
                if (fundPoolAdjustMapper.addFundPoolStatus(log) == 0) {
                    throw new BizException("基金入池状态写入失败");
                }
            } else if (AdjustMode.OUT.getCode().equals(log.getAdjustMode())) {
                // 调出时移除基金当前池状态
                if (fundPoolAdjustMapper.deleteFundPoolStatus(log.getFundCode(), log.getTargetPoolId()) == 0
                        && !excelImport) {
                    throw new BizException("基金当前池状态已发生变化，请刷新后重试");
                }
            } else {
                throw new BizException("基金调库方向不合法");
            }
        }
    }

    /**
     * 执行基金调库校验并展开联动、互斥项
     *
     * 执行顺序：
     * 1. 未选择目标投资池时终止处理
     * 2. 校验基金可调整状态并读取基金信息
     * 3. 查询投资池列表
     * 4. 查询基金当前投资池 ID列表
     * 5. 查询全部投资池关系列表
     * 6. 逐项生成单条校验结果
     *
     * @param req 基金代码及手工选择的目标池调整项
     * @return 基金调库校验结果及联动、互斥项
     */
    public FundAdjustCheckDto checkAdjust(FundAdjustCheckReq req) {
        // 单笔校验使用当前主档和池状态
        return checkAdjust(req, null, null, false);
    }

    /**
     * 使用批量预加载的数据执行基金调库校验，供批量调库服务避免逐只重复查库
     *
     * 执行顺序：
     * 1. 复用已预加载的主档、投资池配置、关系及在池在途状态执行校验与关系展开
     *
     * @param req 基金代码及目标池调整项
     * @param masters 已批量查询的基金主档
     * @param batchData 已批量查询的池配置、关系和状态缓存
     * @return 按来源展开的基金校验结果
     */
    FundAdjustCheckDto checkBatchAdjustItem(FundAdjustCheckReq req, Map<String, FundInfoBo> masters,
                                            AssetExcelCheckData batchData) {
        // 复用预加载主档与缓存执行基金调库规则校验
        return checkAdjust(req, masters, batchData, false);
    }

    /**
     * 使用本次已读取的数据执行基金调库规则
     *
     * 执行顺序：
     * 1. 加载主档、在池状态、同批来源池和池关系
     * 2. 按手工目标展开校验与配套项
     * 3. 非 Excel 入口按传入用户核对调整权限，并在同组内执行双向失败传播
     *
     * @param req 调库校验请求
     * @param masters 批次已读取的主档，单笔时为空
     * @param excel 批次共用的校验数据缓存，单笔时为空
     * @param excelImport 是否由 Excel 入口单独匹配审批流程
     * @return 按来源展开的校验结果
     */
    private FundAdjustCheckDto checkAdjust(FundAdjustCheckReq req, Map<String, FundInfoBo> masters,
                                             AssetExcelCheckData excel, boolean excelImport) {
        if (req.getItems() == null || req.getItems().isEmpty()) {
            throw new BizException("至少选择一个目标投资池");
        }
        // 1. 取得本轮主档和在池数据，再校验基金状态
        FundInfoBo fund = excel == null ? requireFund(req.getFundCode(), !excelImport)
                : requireLoadedFund(req.getFundCode(), masters, !excelImport);
        // 临时基金占位记录即使在 Excel 导入场景下也不允许退市状态继续发起调库
        if (excelImport && excel == null && "D".equals(fund.getSecurityStatus()) && isTemporaryFundMaster(fund)) {
            throw new BizException("已终止或退市基金不能发起调库");
        }
        Map<Long, InvestmentPoolBo> poolMap = excel == null ? investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool)) : excel.pools;
        Set<Long> currentPoolIds = excel == null ? new HashSet<>(fundPoolAdjustMapper.queryFundCurrentPoolIdList(fund.getFundCode()))
                : excel.currentPools(fund.getFundCode());
        List<PoolRelationBo> relations = excel == null ? fundPoolAdjustMapper.queryAllPoolRelationList() : excel.relations;
        Set<Long> requestInPoolIds = new HashSet<>();
        Set<Long> requestOutPoolIds = new HashSet<>();
        Set<Long> sourcePoolIds = new HashSet<>(currentPoolIds);
        for (FundAdjustCheckReq.CheckItem item : req.getItems()) {
            if (item != null && item.getTargetPoolId() != null) {
                if (AdjustMode.IN.getCode().equals(item.getAdjustMode())) {
                    requestInPoolIds.add(item.getTargetPoolId());
                    sourcePoolIds.add(item.getTargetPoolId());
                } else if (AdjustMode.OUT.getCode().equals(item.getAdjustMode())) {
                    requestOutPoolIds.add(item.getTargetPoolId());
                }
            }
        }
        LinkedHashMap<String, FundAdjustCheckDto.CheckResultItem> resultMap = new LinkedHashMap<>();
        int groupIndex = 1;
        // 2. 按来源展开基金主项和配套项
        for (FundAdjustCheckReq.CheckItem item : req.getItems()) {
            String groupKey = "fund-group-" + groupIndex++;
            // 校验并记录手工选择的目标池调整项
            addCheckResult(resultMap, fund, item.getTargetPoolId(), item.getAdjustMode(), ITEM_MANUAL,
                    groupKey, poolMap, currentPoolIds, sourcePoolIds, relations, excel, excelImport,
                    requestInPoolIds, requestOutPoolIds, req.getFundScore());
            // 根据目标池关系补充联动和互斥调整项
            expandRelationItems(resultMap, fund, item, groupKey, poolMap, currentPoolIds, sourcePoolIds,
                    relations, excel, excelImport, requestInPoolIds, requestOutPoolIds, req.getFundScore());
        }
        // 3. 非 Excel 入口按需核对用户调整权限，并执行同组双向失败传播
        if (!excelImport) {
            if (req.getCurrentUserId() != null && !req.getCurrentUserId().trim().isEmpty()) {
                // 解析当前操作人 ID 并获取其可调整投资池权限集合
                Set<Long> allowed = excel != null ? excel.adjustablePools
                        : AdminUserIdUtil.isAdminUser(req.getCurrentUserId()) ? poolMap.keySet()
                        : queryAdjustablePoolIds(parseUserId(req.getCurrentUserId()));
                for (FundAdjustCheckDto.CheckResultItem item : resultMap.values()) {
                    if (item.getTargetPoolId() != null && !allowed.contains(item.getTargetPoolId())) {
                        List<String> reasons = new ArrayList<>(item.getFailReasons());
                        reasons.add("当前用户没有投资池调整权限");
                        item.setFailReasons(reasons);
                        item.setCanAdjust(false);
                        // 权限校验失败时禁用该项下所有审批流程候选
                        disableFlowOptions(item);
                    }
                }
            }
            // 前端传入附件状态时，在预校验阶段对手工主项校验研报限制和其他材料限制
            applyAttachmentRestrictionCheckFailures(req, poolMap, resultMap.values());
            // 同组内手工项与配套联动/互斥项双向传播阻断状态，避免双池或联动缺失
            propagateGroupFailures(resultMap.values());
        }
        FundAdjustCheckDto dto = new FundAdjustCheckDto();
        dto.setItems(new ArrayList<>(resultMap.values()));
        return dto;
    }

    /**
     * 在基金调库预校验阶段对手工主项补充研报限制和其他材料限制的失败原因
     *
     * 执行顺序：
     * 1. 检查请求中是否携带附件状态，未携带时保持旧口径直接跳过
     * 2. 对手工主项按目标池方向校验研报限制与其他材料限制并写入 failReasons
     *
     * @param req 基金调库校验请求
     * @param poolMap 投资池配置映射
     * @param items 预校验结果集合
     */
    private void applyAttachmentRestrictionCheckFailures(FundAdjustCheckReq req,
                                                         Map<Long, InvestmentPoolBo> poolMap,
                                                         Collection<FundAdjustCheckDto.CheckResultItem> items) {
        if (sysAttachmentService == null || req.getItems() == null || items == null || items.isEmpty()) {
            return;
        }
        // 1. 按目标池和方向索引请求中的附件状态，未携带附件状态时直接跳过
        boolean hasAttachmentPayload = false;
        Map<String, FundAdjustCheckReq.CheckItem> reqItemMap = new HashMap<>();
        for (FundAdjustCheckReq.CheckItem ci : req.getItems()) {
            if (ci == null || ci.getTargetPoolId() == null) {
                continue;
            }
            reqItemMap.put(ci.getTargetPoolId() + "_" + ci.getAdjustMode(), ci);
            if (ci.getHasReportFile() != null || ci.getHasMaterialFile() != null
                    || ci.getReportSourceAttachmentIds() != null || ci.getMaterialSourceAttachmentIds() != null) {
                hasAttachmentPayload = true;
            }
        }
        if (!hasAttachmentPayload) {
            return;
        }
        // 2. 对手工主项按目标池方向校验研报限制与其他材料限制，写入失败原因
        for (FundAdjustCheckDto.CheckResultItem ri : items) {
            // 仅手工主项受研报与其他材料限制约束，联动和互斥配套项跳过
            if (!ITEM_MANUAL.equals(ri.getItemTag())) {
                continue;
            }
            InvestmentPoolBo pool = poolMap.get(ri.getTargetPoolId());
            if (pool == null) {
                continue;
            }
            // 按目标池和方向匹配前端传入的附件状态并读取对应限制配置
            FundAdjustCheckReq.CheckItem ci = reqItemMap.get(ri.getTargetPoolId() + "_" + ri.getAdjustMode());
            boolean inbound = AdjustMode.IN.getCode().equals(ri.getAdjustMode());
            String reportRestriction = inbound ? pool.getInReportRestriction() : pool.getOutReportRestriction();
            String materialRestriction = inbound ? pool.getInMaterialRestriction() : pool.getOutMaterialRestriction();
            // 汇总研报与其他材料必填及报告库来源校验的未通过原因
            List<String> failures = sysAttachmentService.collectRestrictionCheckFailures(
                    pool,
                    reportRestriction,
                    false,
                    ci != null ? ci.getHasReportFile() : Boolean.FALSE,
                    ci != null ? ci.getReportSourceAttachmentIds() : null,
                    null,
                    materialRestriction,
                    ci != null ? ci.getHasMaterialFile() : Boolean.FALSE,
                    ci != null ? ci.getMaterialSourceAttachmentIds() : null);
            // 存在未通过原因时追加到调整说明，标记不可调整并禁用审批流程候选
            if (!failures.isEmpty()) {
                List<String> merged = ri.getFailReasons() == null ? new ArrayList<>() : new ArrayList<>(ri.getFailReasons());
                merged.addAll(failures);
                ri.setFailReasons(merged);
                ri.setCanAdjust(false);
                // 禁用未通过项下的全部审批流程候选
                disableFlowOptions(ri);
            }
        }
    }

    /**
     * 在非 Excel 调库分组内双向传播校验失败状态
     *
     * 执行顺序：
     * 1. 按分组归集手工主项与联动、互斥配套项
     * 2. 配套项失败时反阻断同组手工主项并记录具体原因
     * 3. 手工主项失败时同步阻断同组全部配套项并禁用审批流程候选
     *
     * @param items 当前基金展开后的全部校验结果项
     */
    private void propagateGroupFailures(Collection<FundAdjustCheckDto.CheckResultItem> items) {
        Map<String, List<FundAdjustCheckDto.CheckResultItem>> byGroup = new LinkedHashMap<>();
        for (FundAdjustCheckDto.CheckResultItem item : items) {
            byGroup.computeIfAbsent(item.getAdjustGroupKey(), key -> new ArrayList<>()).add(item);
        }
        for (List<FundAdjustCheckDto.CheckResultItem> groupItems : byGroup.values()) {
            FundAdjustCheckDto.CheckResultItem manual = null;
            List<FundAdjustCheckDto.CheckResultItem> autoItems = new ArrayList<>();
            for (FundAdjustCheckDto.CheckResultItem item : groupItems) {
                if (ITEM_MANUAL.equals(item.getItemTag())) {
                    manual = item;
                } else {
                    autoItems.add(item);
                }
            }
            if (manual == null) {
                continue;
            }
            // 配套联动或互斥项失败时反向阻断同组手工主项，防止双池或联动缺失
            for (FundAdjustCheckDto.CheckResultItem auto : autoItems) {
                if (!auto.isCanAdjust()) {
                    String prefix = ITEM_MUTEX.equals(auto.getItemTag()) ? "配套互斥调整失败" : "配套联动调整失败";
                    String poolLabel = auto.getPoolName() == null ? "" : "（" + auto.getPoolName() + "）";
                    String detail = auto.getFailReasons() == null || auto.getFailReasons().isEmpty()
                            ? prefix + poolLabel
                            : prefix + poolLabel + "：" + String.join("；", auto.getFailReasons());
                    List<String> reasons = new ArrayList<>(manual.getFailReasons());
                    if (!reasons.contains(detail)) {
                        reasons.add(detail);
                    }
                    manual.setFailReasons(reasons);
                    manual.setCanAdjust(false);
                    // 同步禁用被反阻断手工主项下的全部流程候选
                    disableFlowOptions(manual);
                }
            }
            // 手工主项失败时同步阻断同组所有配套项
            if (!manual.isCanAdjust()) {
                for (FundAdjustCheckDto.CheckResultItem auto : autoItems) {
                    if (auto.isCanAdjust()) {
                        List<String> reasons = new ArrayList<>(auto.getFailReasons());
                        if (reasons.isEmpty()) {
                            reasons.add("同组手工调整项未通过校验");
                        }
                        auto.setFailReasons(reasons);
                        auto.setCanAdjust(false);
                        // 同步禁用被阻断配套项下的全部流程候选
                        disableFlowOptions(auto);
                    }
                }
            }
        }
    }

    /**
     * 禁用单个校验结果项下的全部审批流程候选
     *
     * 执行顺序：
     * 1. 将该项下所有流程候选项标记为不可选
     *
     * @param item 待禁用流程的校验结果项
     */
    private void disableFlowOptions(FundAdjustCheckDto.CheckResultItem item) {
        if (item.getFlowOptions() == null) {
            return;
        }
        for (FundAdjustCheckDto.FlowOption option : item.getFlowOptions()) {
            option.setSelectable(false);
        }
    }

    /**
     * 校验 Excel 导入调整项，补充调整权限和无报告附件入口的限制
     *
     * 执行顺序：
     * 1. 执行基金调库校验并展开联动、互斥项
     * 2. 查询投资池列表
     * 3. 查询当前导入用户的调整权限，管理员沿用单笔申请的权限口径
     * 4. 逐项校验投资池报告限制
     *
     * @param req 基金代码及本次导入的目标池调整项
     * @param adjusterId 当前导入用户 ID
     * @return 基金完整校验结果及一般、批量审批流程候选
     */
    public FundAdjustCheckDto checkExcelImportAdjust(FundAdjustCheckReq req, String adjusterId) {
        // 单独调用时实时读取本次所需数据
        return checkExcelImportAdjust(req, adjusterId, null, null);
    }

    /**
     * 复用整批数据校验一个 Excel 来源组
     *
     * 执行顺序：
     * 1. 执行基础调库校验，展开主项及配套项
     * 2. 复核实际目标池权限和主项报告要求，再更新可选流程
     *
     * @param req 来源组校验请求
     * @param adjusterId 当前导入用户 ID
     * @param masters 已批量查询的主档
     * @param excel 已批量查询的池和审批状态
     * @return 当前来源组校验结果
     */
    FundAdjustCheckDto checkExcelImportAdjust(FundAdjustCheckReq req, String adjusterId,
            Map<String, FundInfoBo> masters, AssetExcelCheckData excel) {
        // 1. 复用本轮主档和池状态计算调整结果
        FundAdjustCheckDto dto = checkAdjust(req, masters, excel, true);
        Map<Long, InvestmentPoolBo> poolMap = excel != null ? excel.pools : investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        // 对齐债券 Excel 导入权限口径：仅校验手工目标池的 Excel 导入权限，报告限制在 Excel 导入不阻断
        Set<Long> importablePoolIds = excel != null ? excel.excelImportablePools
                : AdminUserIdUtil.isAdminUser(adjusterId)
                ? poolMap.keySet() : queryExcelImportablePoolIds(parseUserId(adjusterId));
        // 2. 核对手工主项导入权限并匹配一般及批量审批流程
        for (FundAdjustCheckDto.CheckResultItem result : dto.getItems()) {
            List<String> failures = new ArrayList<>(result.getFailReasons());
            InvestmentPoolBo pool = poolMap.get(result.getTargetPoolId());
            if (pool != null && ITEM_MANUAL.equals(result.getItemTag())
                    && !importablePoolIds.contains(pool.getId())) {
                failures.add("当前用户没有投资池 Excel 导入权限：" + pool.getPoolName());
            }
            if (pool != null && ITEM_MANUAL.equals(result.getItemTag())) {
                // 主项按对应方向选择流程，配套项沿用本组主项流程
                List<FundAdjustCheckDto.FlowOption> options = buildExcelFlowOptions(
                        pool, result.getAdjustMode(), result.getFundCode(), excel, failures);
                result.setFlowOptions(options);
                if (options.isEmpty()) {
                    failures.add("目标池未配置可用的一般或批量审批流程");
                }
            }
            result.setFailReasons(failures);
            result.setCanAdjust(failures.isEmpty());
        }
        return dto;
    }

    /**
     * 按目标池配置提供基金 Excel 的一般和批量审批候选
     *
     * 执行顺序：
     * 1. 保留目标池已发布且可进入人工审批的一般候选
     * 2. 对应方向的批量候选可用时，将其放在首位并设为唯一推荐
     *
     * @param pool 本行主项目标池
     * @param mode 调入或调出编码
     * @param fundCode 当前基金代码，用于判断临时代码审批规则
     * @param excel 本轮批量读取的数据，单独调用时为空
     * @param failures 当前行的阻断原因
     * @return 可用的一般和批量流程，无有效配置时返回空列表
     */
    private List<FundAdjustCheckDto.FlowOption> buildExcelFlowOptions(InvestmentPoolBo pool, String mode,
            String fundCode, AssetExcelCheckData excel, List<String> failures) {
        // 1. 复用一般流程候选的字段，Excel 额外核对实际审批路径
        List<FundAdjustCheckDto.FlowOption> options = new ArrayList<>(
                buildNormalFlowOptions(fundCode, pool, mode, failures, excel, true));

        if (!failures.isEmpty()) {
            // 保留不可选的一般候选及业务原因，阻断行无需匹配批量流程
            return options;
        }

        // 2. 复用证券池的批量配置取法，可用时优先推荐批量流程
        AdjustCheckDto.FlowOption configured = AssetExcelFlowOptionHelper.resolveConfiguredBatchFlow(pool, mode, flowMapper, excel);
        // 目标池的批量流程允许按配置直通结束或进入人工审批
        if (configured != null && isExcelFlowAvailable(configured.getFlowId(), configured.getFlowKey(), fundCode, excel, true)) {
            FundAdjustCheckDto.FlowOption batch = new FundAdjustCheckDto.FlowOption();
            BeanUtils.copyProperties(configured, batch);
            batch.setSelectable(failures.isEmpty());
            options.forEach(option -> option.setRecommended(false));
            options.add(0, batch);
        }
        return options;
    }

    /**
     * 核对基金 Excel 流程的发布状态及初始路由
     *
     * 执行顺序：
     * 1. 核对流程 ID 和 Key 指向已发布的同一流程，确认存在结束节点
     * 2. 沿实际路由找到人工审批时通过，只有批量流程可在首个人工节点前结束
     *
     * @param flowId 流程定义主键
     * @param flowKey 流程配置中的 Key
     * @param fundCode 当前基金代码
     * @param excel 本轮批量读取的数据，单独调用时为空
     * @param allowDirect 是否为允许直通的批量流程
     * @return true=按配置可进入人工审批或批量直通，false=流程不可作为 Excel 申请候选
     */
    private boolean isExcelFlowAvailable(Long flowId, String flowKey, String fundCode, AssetExcelCheckData excel,
            boolean allowDirect) {
        // 1. 读取已发布的流程快照，并检查配置和结束节点
        FlowSnapshot snapshot = buildFlowSnapshot(flowId, fundCode, excel, allowDirect);
        if (snapshot == null || flowKey == null || !flowKey.equals(snapshot.definition.getFlowKey())) {
            return false;
        }
        // 核对流程包含结束节点
        if (findNode(snapshot.nodes, NodeType.END.getCode()) == null) {
            return false;
        }
        // 2. 从开始节点按实际提交路由查找第一个人工审批节点
        FlowNodeBo node = findNode(snapshot.nodes, NodeType.START.getCode());
        Set<Long> visited = new HashSet<>();
        while (node != null && node.getId() != null && visited.add(node.getId())) {
            // 按当前节点的提交或通过连线前进
            node = findNextNode(snapshot, node);
            if (node == null) {
                break;
            }
            if (NodeType.END.getCode().equals(node.getNodeType())) {
                return allowDirect;
            }
            if (!NodeType.APPROVAL.getCode().equals(node.getNodeType())) {
                continue;
            }
            NodeApprovalConfigBo config = snapshot.configMap.get(node.getId());
            // 根据临时代码状态识别系统自动节点
            boolean auto = isSystemAutoApproval(config, snapshot.manualO32);
            // 发起人自动提交步骤不计入人工审批
            boolean submit = config != null && ApprovalStrategy.INITIATOR.getCode().equals(config.getApprovalStrategy())
                    && hasOutgoingRouteAction(snapshot, node, ProcessAction.SUBMIT.getCode());
            if (!auto && !submit) {
                return true;
            }
        }
        return false;
    }

    /**
     * 读取本轮 Excel 校验共用的投资池、关系和操作权限
     *
     * 执行顺序：
     * 1. 读取池配置和关系，普通用户再查询可调整的投资池
     *
     * @param userId 当前导入用户
     * @return 本轮用于基金或股票 Excel 校验的数据
     */
    AssetExcelCheckData loadExcelCheckData(String userId) {
        Map<Long, InvestmentPoolBo> pools = investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        if (AdminUserIdUtil.isAdminUser(userId)) {
            return new AssetExcelCheckData(pools, fundPoolAdjustMapper.queryAllPoolRelationList(),
                    pools.keySet(), pools.keySet());
        }
        // 解析非管理员用户 ID 后分别查询调整权限与 Excel 导入权限
        Long parsedUserId = parseUserId(userId);
        // 查询用户具备调整权限的投资池
        Set<Long> adjustable = queryAdjustablePoolIds(parsedUserId);
        // 查询用户具备 Excel 导入权限的投资池
        Set<Long> importable = queryExcelImportablePoolIds(parsedUserId);
        return new AssetExcelCheckData(pools, fundPoolAdjustMapper.queryAllPoolRelationList(), adjustable, importable);
    }

    /**
     * 补充整批代码的在池、在途和提交时需要核对的近期申请
     *
     * 执行顺序：
     * 1. 每批最多读取 1000 个代码的在池、在途及临时代码记录
     * 2. 提交时同时读取近期重复申请，将查询结果按代码和池归集
     *
     * @param data 本次校验共用的数据
     * @param codes 当前主档代码
     * @param userId 提交人，校验阶段为空
     * @param recentSince 提交时核对的时间下限，校验阶段为空
     */
    void loadExcelStates(AssetExcelCheckData data, Set<String> codes, String userId, Date recentSince) {
        // 1. 分批读取当前状态，提交时一并核对近期申请
        List<String> keys = new ArrayList<>(codes);
        for (int offset = 0; offset < keys.size(); offset += 1000) {
            // 2. 将查询结果存入本轮状态，供各来源组共用
            data.addStates(fundPoolAdjustMapper.queryExcelStateList(
                    keys.subList(offset, Math.min(offset + 1000, keys.size())), userId, recentSince));
        }
    }

    /**
     * 原子提交 Excel 导入的来源分组，全部完成复核后才写入基金审批申请
     *
     * 执行顺序：
     * 1. 在任何申请写入之前识别跨来源分组的同基金同目标池冲突
     * 2. 沿用多单统一锁定、全部复核后再写入的原子提交路径
     *
     * @param requests 已由导入模块按持久化快照构建的来源分组请求
     * @return 按来源分组返回的基金调库提交结果
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public List<FundAdjustSubmitDto> addExcelImportAdjustLogList(List<FundPoolAdjustSubmitReq> requests) {
        if (requests == null || requests.isEmpty()) {
            throw new BizException("至少提交一个基金 Excel 导入分组");
        }
        // 1. 在任何申请写入之前识别跨来源分组的同基金同目标池冲突
        validateExcelImportRequests(requests);
        // 2. 沿用多单统一锁定、全部复核后再写入的原子提交路径
        return submitAdjustLogList(requests, null, false);
    }

    /**
     * 原子提交基金批量申请，支持整批共用附件及完整关系项复核
     *
     * 执行顺序：
     * 1. 批量调整申请列表为空时终止处理
     * 2. 逐项校验提交级字段
     * 3. 批量页面必须提交每只基金完整的主项和关系项
     *
     * @param requests 每只基金独立的单笔申请
     * @param submissionFiles 整批共用的上传文件上下文
     * @return 每只基金的独立批次和日志 ID
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public List<FundAdjustSubmitDto> addBatchAdjustLogList(List<FundPoolAdjustSubmitReq> requests,
                                                         SysAttachmentService.SubmissionFiles submissionFiles) {
        if (requests == null || requests.isEmpty()) {
            throw new BizException("至少提交一组基金批量调整申请");
        }
        Set<String> fundCodes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (FundPoolAdjustSubmitReq req : requests) {
            if (req == null || req.getFundCode() == null || req.getFundCode().trim().isEmpty()) {
                throw new BizException("基金批量调整的基金代码不能为空");
            }
            if (!fundCodes.add(req.getFundCode().trim())) {
                throw new BizException("基金批量调整存在重复基金：" + req.getFundCode());
            }
            // 在取得主档锁前校验单笔必填字段
            validateSubmitRequest(req);
            if (submissionFiles == null) {
                for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
                    if (item != null && ((item.getReportFileIndexes() != null && !item.getReportFileIndexes().isEmpty())
                            || (item.getMaterialFileIndexes() != null && !item.getMaterialFileIndexes().isEmpty()))) {
                        throw new BizException("基金批量申请包含本地文件索引，请通过 multipart 同时上传对应文件");
                    }
                }
            }
        }
        // 批量页面必须提交每只基金完整的主项和关系项
        return submitAdjustLogList(requests, submissionFiles, true);
    }

    /**
     * 统一锁定基金并在全部复核通过后按单笔规则写入多单申请
     *
     * 执行顺序：
     * 1. 按主键顺序锁定整批基金主档
     * 2. Excel 提交在主档锁内批量读取当前状态和近期申请
     * 3. 执行全部来源组的复核，批量调整入口另行核对完整关系
     * 4. Excel 批量写日志和初始审批步骤，其他入口按原方式保存申请及附件
     *
     * @param requests 已由导入模块按持久化快照构建的来源分组请求
     * @param submissionFiles 已校验的上传文件上下文，可为空
     * @param requireCompleteRelations 是否在基金主档锁内重新展开并核对关系项的完整性
     * @return 基金调库提交列表
     */
    private List<FundAdjustSubmitDto> submitAdjustLogList(List<FundPoolAdjustSubmitReq> requests,
                                                         SysAttachmentService.SubmissionFiles submissionFiles,
                                                         boolean requireCompleteRelations) {
        // 1. 按主键顺序锁定整批基金主档
        Map<String, FundInfoBo> lockedFunds = lockFundList(requests.stream()
                .map(FundPoolAdjustSubmitReq::getFundCode).collect(Collectors.toList()));
        // 2. 批量按操作人预加载投资池、关系、权限、在池、在途及近期申请，消除批量与 Excel 的逐只查库
        Map<String, AssetExcelCheckData> dataByUser = new HashMap<>();
        Map<String, Set<String>> codesByUser = requests.stream().collect(Collectors.groupingBy(
                FundPoolAdjustSubmitReq::getAdjusterId, Collectors.mapping(FundPoolAdjustSubmitReq::getFundCode, Collectors.toSet())));
        Date recentSince = new Date(System.currentTimeMillis() - 30000L);
        for (Map.Entry<String, Set<String>> entry : codesByUser.entrySet()) {
            AssetExcelCheckData data = loadExcelCheckData(entry.getKey());
            loadExcelStates(data, entry.getValue(), entry.getKey(), recentSince);
            dataByUser.put(entry.getKey(), data);
        }
        // 3. 逐组复核，全部通过后才开始批量写入
        boolean excelImport = !requireCompleteRelations;
        List<PreparedSubmit> preparedRequests = new ArrayList<>();
        for (FundPoolAdjustSubmitReq req : requests) {
            AssetExcelCheckData data = dataByUser.get(req.getAdjusterId());
            if (requireCompleteRelations) {
                // 在主档锁内读取目标基金主档
                FundInfoBo locked = requireLoadedFund(req.getFundCode(), lockedFunds, true);
                // 复用批量预加载数据重新展开关系，拒绝遗漏、增补或伪造的关系明细
                validateSubmittedRelations(req, locked, data.pools, data.currentPools(locked.getFundCode()),
                        data.relations, true);
            }
            // 先复核全部分组，防止本批新写入待办影响后续分组的校验
            preparedRequests.add(prepareSubmit(req, lockedFunds, data, excelImport));
        }
        if (excelImport) {
            // 4. Excel 批量写入日志、初始步骤和直通池状态
            return saveExcelPrepared(preparedRequests, false, dataByUser);
        }
        // 4. 手动批量同样走批量写入日志和初始步骤，再为各日志绑定共享附件
        return saveBatchPrepared(preparedRequests, submissionFiles, dataByUser);
    }

    /**
     * 批量写入手动批量调库的基金日志、初始审批步骤并绑定共享附件
     *
     * 执行顺序：
     * 1. 为每组生成批次号、日志和初始步骤，确认一般流程不会静默直通
     * 2. 按每批 1000 条批量插入日志并回填主键
     * 3. 绑定上传及报告库来源附件，再批量插入初始审批步骤
     *
     * @param requests 已完成复核的批量基金申请
     * @param submissionFiles 整批共用的上传文件上下文，可为空
     * @param dataByUser 按操作人缓存的本轮数据，供处理人解析复用角色缓存
     * @return 与请求顺序一致的批量提交结果
     */
    private List<FundAdjustSubmitDto> saveBatchPrepared(List<PreparedSubmit> requests,
                                                        SysAttachmentService.SubmissionFiles submissionFiles,
                                                        Map<String, AssetExcelCheckData> dataByUser) {
        List<List<FundAdjustLogBo>> logsByRequest = new ArrayList<>();
        List<FundAdjustLogBo> logs = new ArrayList<>();
        List<FundPoolAdjustSubmitReq.AdjustItem> itemsByLog = new ArrayList<>();
        List<String> adjustersByLog = new ArrayList<>();
        List<FundAdjustStepBo> steps = new ArrayList<>();
        Map<String, FundAdjustLogBo> mainByBatch = new HashMap<>();
        // 1. 按分组组装日志与初始审批步骤
        for (PreparedSubmit prepared : requests) {
            FundPoolAdjustSubmitReq req = prepared.req;
            AssetExcelCheckData cache = dataByUser == null ? null : dataByUser.get(req.getAdjusterId());
            List<FundAdjustLogBo> requestLogs = new ArrayList<>();
            logsByRequest.add(requestLogs);
            Map<String, String> batchByGroup = new HashMap<>();
            for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
                // 读取分组标识
                String groupKey = requireGroupKey(item);
                // 按分组生成唯一调库批次号
                String batchNo = batchByGroup.computeIfAbsent(groupKey, key -> generateBatchNo());
                FlowSnapshot snapshot = prepared.snapshotByGroup.get(groupKey);
                // 按基金主档与目标池配置构造待落库的调库日志
                FundAdjustLogBo log = buildAdjustLog(req, prepared.fund, item, prepared.manualByGroup.get(groupKey),
                        prepared.poolMap.get(item.getTargetPoolId()), prepared.poolMap, batchNo, snapshot);
                logs.add(log);
                itemsByLog.add(item);
                adjustersByLog.add(req.getAdjusterId());
                requestLogs.add(log);
                if (ITEM_MANUAL.equals(item.getItemTag())) {
                    mainByBatch.put(batchNo, log);
                    // 按已发布流程快照初始化开始、发起及首个待办审批步骤
                    boolean finished = createInitialSteps(null, batchNo, snapshot, req.getAdjusterId(),
                            req.getAdjusterName(), steps::add, cache);
                    if (finished) {
                        throw new BizException("一般审批流程必须包含实际人工审批节点");
                    }
                }
            }
        }
        // 2. 分批批量写入调库日志并回填主键 ID
        for (int offset = 0; offset < logs.size(); offset += 1000) {
            List<FundAdjustLogBo> chunk = logs.subList(offset, Math.min(offset + 1000, logs.size()));
            if (fundPoolAdjustMapper.addExcelAdjustLogList(chunk) != chunk.size()
                    || chunk.stream().anyMatch(log -> log.getId() == null)) {
                throw new BizException("基金批量调库日志写入失败");
            }
        }
        // 3. 绑定每条日志的共享上传文件或报告库来源附件
        for (int index = 0; index < logs.size(); index++) {
            bindAttachments(logs.get(index).getId(), itemsByLog.get(index), submissionFiles, adjustersByLog.get(index));
        }
        // 4. 回填主项日志 ID 并分批批量写入初始审批步骤
        for (FundAdjustStepBo step : steps) {
            step.setAdjustLogId(mainByBatch.get(step.getAdjustBatchNo()).getId());
        }
        for (int offset = 0; offset < steps.size(); offset += 1000) {
            List<FundAdjustStepBo> chunk = steps.subList(offset, Math.min(offset + 1000, steps.size()));
            if (fundPoolAdjustMapper.addExcelAdjustStepList(chunk) != chunk.size()) {
                throw new BizException("基金批量调库审批步骤写入失败");
            }
        }
        List<FundAdjustSubmitDto> results = new ArrayList<>();
        for (List<FundAdjustLogBo> requestLogs : logsByRequest) {
            FundAdjustSubmitDto result = new FundAdjustSubmitDto();
            result.setAdjustLogIds(requestLogs.stream().map(FundAdjustLogBo::getId).collect(Collectors.toList()));
            result.setAdjustBatchNos(requestLogs.stream().map(FundAdjustLogBo::getAdjustBatchNo).distinct().collect(Collectors.toList()));
            results.add(result);
        }
        return results;
    }

    /**
     * 按当前池关系重新展开单笔或批量申请的主项，核对分组、池、方向及来源标签完整一致
     *
     * 执行顺序：
     * 1. 检查提交明细目标池非空、分组标识合法且无重复项
     * 2. 按所有手工主项及当前所在池重新展开联动和调入互斥调出明细
     * 3. 核对提交明细与最新关系展开集合完全一致，防止遗漏配套互斥调出造成双池
     *
     * @param req 基金调库申请及调整明细
     * @param fund 当前基金主档
     * @param poolMap 当前投资池映射
     * @param currentPoolIds 基金当前所在投资池 ID
     * @param relations 当前全量池关系配置
     * @param singleManualOnly 是否要求整个申请仅含一条手工主项（批量每只基金场景为 true）
     */
    private void validateSubmittedRelations(FundPoolAdjustSubmitReq req, FundInfoBo fund,
                                            Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                            List<PoolRelationBo> relations, boolean singleManualOnly) {
        int manualCount = 0;
        Set<String> actualKeys = new HashSet<>();
        Map<String, String> expectedKeyByPoolMode = new LinkedHashMap<>();
        List<FundPoolAdjustSubmitReq.AdjustItem> manuals = new ArrayList<>();
        // 1. 校验明细完整性并收集手工主项
        for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            if (item == null || item.getTargetPoolId() == null) {
                throw new BizException("基金调库明细的目标池不能为空：" + fund.getFundCode());
            }
            // 读取当前明细所属的调库分组标识
            String groupKey = requireGroupKey(item);
            String actualKey = groupKey + "|" + item.getTargetPoolId() + "|"
                    + item.getAdjustMode() + "|" + item.getItemTag();
            if (!actualKeys.add(actualKey)) {
                throw new BizException("基金调库存在重复明细：" + fund.getFundCode());
            }
            if (ITEM_MANUAL.equals(item.getItemTag())) {
                manualCount++;
                manuals.add(item);
            }
        }
        if (manualCount == 0 || (singleManualOnly && manualCount != 1)) {
            throw new BizException(singleManualOnly
                    ? "基金批量每组必须包含一条手工调整项：" + fund.getFundCode()
                    : "至少包含一条手工调整项：" + fund.getFundCode());
        }
        // 2. 按最新池关系重新展开应包含的全部主项、联动和调入互斥调出项
        for (FundPoolAdjustSubmitReq.AdjustItem manual : manuals) {
            // 读取手工主项分组标识
            String groupKey = requireGroupKey(manual);
            // 构造手工主项的池与方向唯一键
            String manualPoolMode = itemKey(manual.getTargetPoolId(), manual.getAdjustMode());
            expectedKeyByPoolMode.putIfAbsent(manualPoolMode,
                    groupKey + "|" + manual.getTargetPoolId() + "|" + manual.getAdjustMode() + "|" + ITEM_MANUAL);
            for (PoolRelationBo relation : relations) {
                if (!manual.getTargetPoolId().equals(relation.getPoolId())) {
                    continue;
                }
                if (AdjustMode.IN.getCode().equals(manual.getAdjustMode())) {
                    if (RelationType.IN_LINKED.getCode().equals(relation.getRelationType())) {
                        // 构造调入联动目标池唯一键并记录期望项
                        String key = itemKey(relation.getRelationPoolId(), AdjustMode.IN.getCode());
                        expectedKeyByPoolMode.putIfAbsent(key,
                                groupKey + "|" + relation.getRelationPoolId() + "|" + AdjustMode.IN.getCode() + "|" + ITEM_LINKAGE);
                    } else if (RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())
                            && currentPoolIds.contains(relation.getRelationPoolId())) {
                        // 构造调入互斥配套调出唯一键并记录期望项
                        String key = itemKey(relation.getRelationPoolId(), AdjustMode.OUT.getCode());
                        expectedKeyByPoolMode.putIfAbsent(key,
                                groupKey + "|" + relation.getRelationPoolId() + "|" + AdjustMode.OUT.getCode() + "|" + ITEM_MUTEX);
                    }
                } else if (AdjustMode.OUT.getCode().equals(manual.getAdjustMode())) {
                    if (RelationType.OUT_LINKED.getCode().equals(relation.getRelationType())) {
                        // 构造调出联动目标池唯一键并记录期望项
                        String key = itemKey(relation.getRelationPoolId(), AdjustMode.OUT.getCode());
                        expectedKeyByPoolMode.putIfAbsent(key,
                                groupKey + "|" + relation.getRelationPoolId() + "|" + AdjustMode.OUT.getCode() + "|" + ITEM_LINKAGE);
                    }
                }
            }
        }
        // 3. 核对提交明细与最新展开集合完全一致
        Set<String> expectedKeys = new HashSet<>(expectedKeyByPoolMode.values());
        if (!actualKeys.equals(expectedKeys)) {
            throw new BizException("基金调库主项、联动或互斥明细与最新关系不一致，请重新校验：" + fund.getFundCode());
        }
    }

    /**
     * 提交不含本地文件的基金调库申请
     *
     * 执行顺序：
     * 1. 提交基金调库日志与初始步骤
     *
     * @param req 基金调库申请及调整明细
     * @return 基金调库申请提交结果
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public FundAdjustSubmitDto addAdjustLog(FundPoolAdjustSubmitReq req) {
        // 按无本地上传文件的方式保存基金调库申请
        return addAdjustLogInternal(req, null);
    }

    /**
     * 提交含 multipart 文件的基金调库申请
     *
     * 执行顺序：
     * 1. 解析前端 FormData 字段 {@code originalFileNameListJson}（JSON 数组字符串）
     * 2. 创建本次提交的文件上下文（无前端原始文件名列表）
     * 3. 将上传文件随基金调库申请一并提交
     *
     * @param req 基金调库申请及调整明细
     * @param files 本次上传的附件文件
     * @param originalFileNameListJson 前端提供的原始文件名列表
     * @return 基金调库申请提交结果
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public FundAdjustSubmitDto addAdjustLog(FundPoolAdjustSubmitReq req, List<MultipartFile> files,
                                             String originalFileNameListJson) {
        List<String> names = sysAttachmentService.parseOriginalFileNameListJson(originalFileNameListJson);
        SysAttachmentService.SubmissionFiles submissionFiles = sysAttachmentService.createSubmissionFiles(
                files, req.getAdjusterId(), names);
        // 将上传文件随基金调库申请一并提交
        return addAdjustLogInternal(req, submissionFiles);
    }

    /**
     * 提交基金调库日志与初始步骤
     *
     * 执行顺序：
     * 1. 先校验提交级必填字段，避免无效请求获取主档锁
     * 2. 与临时代码变更共用主档锁，在任何基金日志或步骤写入前取得
     * 3. 完成全部基金、权限、目标池、报告及流程复核并固定写入上下文
     * 4. 将已通过复核的单笔申请写入基金专属运行表
     *
     * @param req 基金调库申请及调整明细
     * @param submissionFiles 已校验的上传文件上下文，可为空
     * @return 基金调库申请提交结果
     */
    private FundAdjustSubmitDto addAdjustLogInternal(FundPoolAdjustSubmitReq req,
                                                      SysAttachmentService.SubmissionFiles submissionFiles) {
        // 1. 先校验提交级必填字段，避免无效请求获取主档锁
        validateSubmitRequest(req);
        // 2. 与临时代码变更共用主档锁，在任何基金日志或步骤写入前取得
        Map<String, FundInfoBo> lockedFunds = lockFundList(Collections.singletonList(req.getFundCode()));
        // 3. 完成全部基金、关系完整性、权限、目标池、报告及流程复核并固定写入上下文
        PreparedSubmit prepared = prepareSubmit(req, lockedFunds, null, false);
        // 4. 将已通过复核的单笔申请写入基金专属运行表
        return submitPrepared(prepared, submissionFiles);
    }

    /**
     * 复核基金申请并固定主档、投资池与审批流程快照，不写运行表
     *
     * 执行顺序：
     * 1. 核对申请参数和主档状态
     * 2. 读取本轮池配置、在池状态与池关系，非 Excel 入口复核关系完整性
     * 3. 复核实际提交项及审批流程快照
     *
     * @param req 待提交基金申请
     * @param lockedFunds 按主档主键顺序取得锁后的当前基金信息
     * @param cache 本轮批量或 Excel 预加载的数据缓存，单笔时为空
     * @param excelImport 是否为 Excel 导入提交入口
     * @return 全部复核通过的提交上下文
     */
    private PreparedSubmit prepareSubmit(FundPoolAdjustSubmitReq req, Map<String, FundInfoBo> lockedFunds,
                                         AssetExcelCheckData cache, boolean excelImport) {
        // 1. 核对来源和申请参数，只有 Excel 入口能写入 Excel 主项类型
        validateSubmitRequest(req);
        if (!excelImport && (AssetExcelAdjustRules.isExcelType(req.getAdjustType())
                || AssetExcelClearService.CLEAR_TYPE.equals(req.getAdjustType()))) {
            throw new BizException("Excel 调整类型只能由 Excel 导入发起");
        }
        // 复核基金当前主档状态
        FundInfoBo fund = requireLoadedFund(req.getFundCode(), lockedFunds, !excelImport);
        // 2. 使用本轮的池配置和状态，复核关系完整性与实际提交项
        Map<Long, InvestmentPoolBo> poolMap = cache != null ? cache.pools : investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> currentPoolIds = cache != null ? cache.currentPools(fund.getFundCode())
                : new HashSet<>(fundPoolAdjustMapper.queryFundCurrentPoolIdList(fund.getFundCode()));
        List<PoolRelationBo> relations = cache != null ? cache.relations : fundPoolAdjustMapper.queryAllPoolRelationList();
        if (!excelImport && cache == null) {
            // 单笔提交同样复核联动及配套互斥调出明细，防止绕过互斥造成双池
            validateSubmittedRelations(req, fund, poolMap, currentPoolIds, relations, false);
        }
        // 用最新业务数据复核实际提交项
        validateSubmitItems(req, fund, poolMap, currentPoolIds, relations, cache, excelImport);

        // 3. 确认各来源组使用的主项及审批流程
        Map<String, FundPoolAdjustSubmitReq.AdjustItem> manualByGroup = new HashMap<>();
        for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            if (ITEM_MANUAL.equals(item.getItemTag())) {
                // 校验手工调整项的分组标识并建立分组索引
                manualByGroup.put(requireGroupKey(item), item);
            }
        }
        FundPoolAdjustSubmitReq.AdjustItem sourcePrimary = req.getExcelSourcePrimary();
        if (excelImport && sourcePrimary != null) {
            // 读取提供默认流程的来源主项目标池
            InvestmentPoolBo sourcePool = requirePool(poolMap, sourcePrimary.getTargetPoolId());
            // 核对来源池的默认审批流程仍可用
            validateExcelFlow(sourcePrimary, sourcePool, fund.getFundCode(), cache);
            // 按分组登记只提供流程的原主项
            manualByGroup.put(requireGroupKey(sourcePrimary), sourcePrimary);
        }
        Map<String, FlowSnapshot> snapshotByGroup = new HashMap<>();
        for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            // 以分组标识匹配选中的主项或提供默认流程的原主项
            String groupKey = requireGroupKey(item);
            FundPoolAdjustSubmitReq.AdjustItem manual = manualByGroup.get(groupKey);
            if (manual == null) {
                throw new BizException("每个调库分组必须包含一条手工调整项");
            }
            if (!snapshotByGroup.containsKey(groupKey)) {
                // 在写入前固定来源组使用的已发布流程快照
                FlowSnapshot snapshot = buildFlowSnapshot(manual.getFlowId(), fund.getFundCode(), cache,
                        excelImport && AssetExcelFlowOptionHelper.isBatchFlow(manual.getFlowType()));
                if (snapshot == null) {
                    // 读取主项目标池以定位流程不可用的业务错误
                    InvestmentPoolBo pool = requirePool(poolMap, manual.getTargetPoolId());
                    throw new BizException("目标投资池的审批流程未发布或不可用：" + pool.getPoolName());
                }
                // 确认流程具备起始节点，避免后续写入阶段才发现配置残缺
                if (findNode(snapshot.nodes, NodeType.START.getCode()) == null) {
                    throw new BizException("一般审批流程缺少开始节点");
                }
                snapshotByGroup.put(groupKey, snapshot);
            }
        }
        return new PreparedSubmit(req, fund, poolMap, manualByGroup, snapshotByGroup);
    }

    /**
     * 使用已复核上下文保存基金日志、审批快照、初始步骤和附件
     *
     * 执行顺序：
     * 1. 逐项生成基金调库批次号
     * 2. 构建基金调库日志，不信任前端基金名称和产品类型
     *
     * @param prepared 已完成全部复核的基金申请
     * @param submissionFiles 已校验的上传文件上下文，可为空
     * @return 基金调库提交结果
     */
    private FundAdjustSubmitDto submitPrepared(PreparedSubmit prepared,
                                               SysAttachmentService.SubmissionFiles submissionFiles) {
        FundPoolAdjustSubmitReq req = prepared.req;
        Map<String, String> batchByGroup = new HashMap<>();
        List<Long> logIds = new ArrayList<>();
        LinkedHashSet<String> batchNos = new LinkedHashSet<>();
        for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            // 校验当前明细的分组标识以关联手工调整项
            String groupKey = requireGroupKey(item);
            FundPoolAdjustSubmitReq.AdjustItem manual = prepared.manualByGroup.get(groupKey);
            // 为同一分组复用批次号，首次出现时生成新批次号
            String batchNo = batchByGroup.computeIfAbsent(groupKey, key -> generateBatchNo());
            batchNos.add(batchNo);
            InvestmentPoolBo pool = prepared.poolMap.get(item.getTargetPoolId());
            FlowSnapshot snapshot = prepared.snapshotByGroup.get(groupKey);
            // 依据基金和流程快照生成当前调整项日志
            FundAdjustLogBo log = buildAdjustLog(req, prepared.fund, item, manual, pool,
                    prepared.poolMap, batchNo, snapshot);
            fundPoolAdjustMapper.addAdjustLog(log);
            logIds.add(log.getId());
            // 单笔基金调库提交时写入基金信息快照，批量及 Excel 导入不写快照
            fundPoolAdjustMapper.addAdjustFundSnapshot(
                    buildAdjustFundSnapshot(prepared.fund, log.getId(), req.getAdjusterId(), log.getSubmitTime()));
            // 将上传及来源附件绑定到当前调库日志
            bindAttachments(log.getId(), item, submissionFiles, req.getAdjusterId());
            if (ITEM_MANUAL.equals(item.getItemTag())) {
                // 为手工调整项创建流程起始和待审批步骤，防止无人工节点静默滞留流程中
                boolean finished = createInitialSteps(log.getId(), batchNo, snapshot, req.getAdjusterId(),
                        req.getAdjusterName(), fundPoolAdjustMapper::addAdjustStep, null);
                if (finished) {
                    throw new BizException("一般审批流程必须包含实际人工审批节点");
                }
            }
        }
        FundAdjustSubmitDto dto = new FundAdjustSubmitDto();
        dto.setAdjustLogIds(logIds);
        dto.setAdjustBatchNos(new ArrayList<>(batchNos));
        return dto;
    }

    /**
     * 按单笔调库规则核对独立清空的全部成员，再通过专用流程批量直通
     *
     * 执行顺序：
     * 1. 待清空成员为空时直接返回空列表，否则按顺序锁定基金主档并预加载在池、在途及池配置
     * 2. 加载独立清空专用免审批流程
     * 3. 勾选跳过校验时直接组装所选池出库项，否则逐只展开并严格校验主项、配套项及报告和其他材料要求
     * 4. 批量写入调库日志与自动步骤，并直接落库更新基金当前池状态
     *
     * @param clear 操作人及清空参数
     * @param members 按基金代码归集的当前在池成员
     * @param allowedPools 具备 Excel 导入权限的池
     * @return 直通生效的调库日志 ID
     */
    List<Long> clearExcelPools(AssetExcelClearReq clear, Map<String, Set<Long>> members, Set<Long> allowedPools) {
        if (members.isEmpty()) {
            return Collections.emptyList();
        }
        // 1. 按主键顺序锁定主档并集中读取在池、在途和池配置
        Set<String> codes = members.keySet();
        // 按固定顺序加锁待清空基金主档防止死锁
        Map<String, FundInfoBo> lockedFunds = lockFundList(new ArrayList<>(codes));
        String userId = clear.getCurrentUserId().trim();
        AssetExcelCheckData excel = loadExcelCheckData(userId);
        loadExcelStates(excel, codes, null, null);
        // 2. 读取专用已发布流程，后续各组共享快照
        FlowDefinitionBo flow = flowMapper.queryActiveFlowByKey("fund:no-approval");
        if (flow == null) {
            throw new BizException("基金清空直通流程未发布，请检查流程定义");
        }
        // 构建独立清空专用免审批流程快照
        FlowSnapshot snapshot = buildFlowSnapshot(flow.getId(), codes.iterator().next(), excel, true);
        if (snapshot == null || snapshot.configMap.values().stream()
                .anyMatch(config -> ApprovalStrategy.O32.getCode().equals(config.getApprovalStrategy()))) {
            throw new BizException("基金清空直通流程配置无效");
        }
        // 3. 勾选跳过校验时直接组装所选池出库项，否则对主项及联动/互斥项执行严格校验
        boolean skipValidation = Boolean.TRUE.equals(clear.getSkipValidation());
        List<PreparedSubmit> prepared = new ArrayList<>();
        for (Map.Entry<String, Set<Long>> entry : members.entrySet()) {
            FundInfoBo fund = lockedFunds.get(entry.getKey().trim());
            if (fund == null) {
                // 清空出库去掉基金不存在校验，用池内代码兜底（如需恢复取消注释即可）
                // throw new BizException("基金不存在或已删除");
                fund = new FundInfoBo();
                fund.setFundCode(entry.getKey().trim());
                fund.setFundName(entry.getKey().trim());
                fund.setSecurityStatus("L");
            } else {
                // 未跳过校验时必须使用仍可正常调库的主档，跳过校验时允许直接清空退市/终止基金
                fund = requireLoadedFund(entry.getKey(), lockedFunds, !skipValidation);
            }
            Set<Long> current = excel.currentPools(fund.getFundCode());
            Map<Long, AssetExcelClearService.Target> targets;
            if (skipValidation) {
                // 跳过校验时仅针对所选目标池直接构造出库项，不展开联动与互斥
                targets = new LinkedHashMap<>();
                for (Long poolId : entry.getValue()) {
                    targets.put(poolId, new AssetExcelClearService.Target(poolId, AdjustMode.OUT.getCode(), ITEM_MANUAL));
                }
            } else {
                // 未跳过校验时按池关系展开调出联动目标池
                targets = AssetExcelClearService.expandTargets(entry.getValue(), current, excel.relations);
            }

            FundPoolAdjustSubmitReq req = new FundPoolAdjustSubmitReq();
            req.setFundCode(fund.getFundCode());
            req.setAdjustType(AssetExcelClearService.CLEAR_TYPE);
            req.setAdjusterId(userId);
            req.setAdjusterName(clear.getCurrentUserName());
            req.setFundScore(clear.getClearFundScore());
            req.setFundInvestmentType(clear.getClearFundInvestmentType());
            req.setNeedRiskLeaderApproval(clear.getClearNeedRiskLeaderApproval());
            List<FundPoolAdjustSubmitReq.AdjustItem> items = new ArrayList<>();
            Map<String, FundPoolAdjustSubmitReq.AdjustItem> mains = new HashMap<>();
            Map<String, FlowSnapshot> snapshots = new HashMap<>();
            for (Map.Entry<Long, AssetExcelClearService.Target> planned : targets.entrySet()) {
                Long poolId = planned.getKey();
                AssetExcelClearService.Target target = planned.getValue();
                if (!skipValidation && AdjustMode.IN.getCode().equals(target.mode) && clear.getPoolIds().contains(poolId)) {
                    throw new BizException("出库互斥会向本次准备清空的投资池调入，目标池 ID：" + poolId);
                }
                // 从已读取的池配置核对真实目标池及权限
                InvestmentPoolBo pool = requirePool(excel.pools, poolId);
                if (!allowedPools.contains(poolId)) {
                    throw new BizException("没有投资池清空或配套调整权限：" + pool.getPoolName());
                }
                if (!skipValidation) {
                    // 独立清空使用严格规则，目标池的一般流程不参与本入口
                    List<String> failures = validatePoolAdjust(fund, pool, target.mode, current, current, excel.pools,
                            excel.relations, null, false, excel, Collections.emptySet(), targets.keySet(),
                            clear.getClearFundScore(), false);
                    if (!failures.isEmpty()) {
                        throw new BizException("清空目标池失败，" + pool.getPoolName() + " / " + entry.getKey()
                                + "：" + String.join("；", failures));
                    }
                }
                String group = "clear:" + target.sourcePoolId;
                FundPoolAdjustSubmitReq.AdjustItem item = new FundPoolAdjustSubmitReq.AdjustItem();
                item.setTargetPoolId(poolId);
                item.setAdjustMode(target.mode);
                item.setItemTag(target.tag);
                item.setAdjustGroupKey(group);
                item.setFlowId(flow.getId());
                item.setFlowKey(flow.getFlowKey());
                item.setFlowType(FlowType.BATCH_OUTBOUND.getCode());
                if (skipValidation) {
                    item.setAdjustmentNote("跳过校验直接清空目标池");
                } else {
                    // 清空不收报告附件，主项有报告或其他材料要求时整批拦截
                    validateReportRestriction(item, pool);
                }
                items.add(item);
                if (ITEM_MANUAL.equals(target.tag)) {
                    mains.put(group, item);
                    snapshots.put(group, snapshot);
                }
            }
            req.setItems(items);
            if (!skipValidation) {
                // 核对基金评分、投资类型和风管审批字段
                validateSubmitRequest(req);
            }
            prepared.add(new PreparedSubmit(req, fund, excel.pools, mains, snapshots));
        }
        // 4. 仅在全部流程均可直通后一次写日志、步骤和池状态
        return saveExcelPrepared(prepared, true, Collections.singletonMap(userId, excel)).stream()
                .flatMap(result -> result.getAdjustLogIds().stream())
                .collect(Collectors.toList());
    }

    /**
     * 按批写入基金 Excel 的待审批申请、直通日志与池状态
     *
     * 执行顺序：
     * 1. 为每个来源组生成批次号和待写日志，并沿所用流程生成初始步骤
     * 2. 分批写入日志，取得数据库生成的日志 ID
     * 3. 把初始步骤关联到该组的主项日志，只勾选配套项时关联首条已选日志，再分批写入
     * 4. 批量更新直通组的池状态，在同一事务中返回日志 ID 和批次号
     *
     * @param requests 已完成实时复核的来源组
     * @param requireDirect 独立清空要求全部分组直接完成
     * @param dataByUser 按操作人缓存的本轮数据，供处理人解析复用角色缓存
     * @return 与来源组顺序一致的提交结果
     */
    private List<FundAdjustSubmitDto> saveExcelPrepared(List<PreparedSubmit> requests, boolean requireDirect,
                                                        Map<String, AssetExcelCheckData> dataByUser) {
        List<List<FundAdjustLogBo>> logsByRequest = new ArrayList<>();
        List<FundAdjustLogBo> logs = new ArrayList<>();
        List<FundAdjustStepBo> steps = new ArrayList<>();
        Map<String, FundAdjustLogBo> mainByBatch = new HashMap<>();
        Set<String> directBatches = new HashSet<>();
        // 1. 按来源组生成日志和审批步骤
        for (PreparedSubmit prepared : requests) {
            FundPoolAdjustSubmitReq req = prepared.req;
            AssetExcelCheckData cache = dataByUser == null ? null : dataByUser.get(req.getAdjusterId());
            List<FundAdjustLogBo> requestLogs = new ArrayList<>();
            logsByRequest.add(requestLogs);
            Map<String, String> batchByGroup = new HashMap<>();
            for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
                // 取来源分组标识，用于关联本组流程
                String group = requireGroupKey(item);
                // 只在首次遇到该来源组时生成新的基金批次号
                String batchNo = batchByGroup.computeIfAbsent(group, key -> generateBatchNo());
                FlowSnapshot snapshot = prepared.snapshotByGroup.get(group);
                // 用基金主档和该组所选流程生成实际勾选项的日志
                FundAdjustLogBo log = buildAdjustLog(req, prepared.fund, item, prepared.manualByGroup.get(group),
                        prepared.poolMap.get(item.getTargetPoolId()), prepared.poolMap, batchNo, snapshot);
                logs.add(log);
                requestLogs.add(log);
                if (ITEM_MANUAL.equals(item.getItemTag())
                        || req.getExcelSourcePrimary() != null && !mainByBatch.containsKey(batchNo)) {
                    // 只勾选配套项时，由实际发起流程的记录保留 Excel 来源
                    log.setAdjustType(requireDirect || "Excel清空".equals(req.getAdjustType())
                            ? req.getAdjustType() : "Excel导入");
                    mainByBatch.put(batchNo, log);
                    // 用原审批规则生成步骤，只勾选配套项时由首条已选日志承接
                    boolean finished = createInitialSteps(null, batchNo, snapshot,
                            req.getAdjusterId(), req.getAdjusterName(), steps::add, cache);
                    if (finished) {
                        if (!AssetExcelFlowOptionHelper.isBatchFlow(log.getFlowType())) {
                            throw new BizException("基金 Excel 仅允许配置的批量流程直通");
                        }
                        directBatches.add(batchNo);
                    }
                }
            }
        }
        // 只有初始路由已结束的批量流程写入审批通过状态
        List<FundAdjustLogBo> directLogs = logs.stream().filter(log -> directBatches.contains(log.getAdjustBatchNo()))
                .collect(Collectors.toList());
        if (requireDirect && directLogs.size() != logs.size()) {
            throw new BizException("基金清空流程必须在发起后直接结束");
        }
        directLogs.forEach(log -> {
            Date now = new Date();
            log.setAuditStatus(AuditStatus.APPROVED.getCode());
            log.setAuditTime(now);
            log.setEntryTime(now);
        });
        // 2. 批量插入日志并取得数据库回填的 ID
        for (int offset = 0; offset < logs.size(); offset += 1000) {
            List<FundAdjustLogBo> chunk = logs.subList(offset, Math.min(offset + 1000, logs.size()));
            if (fundPoolAdjustMapper.addExcelAdjustLogList(chunk) != chunk.size()
                    || chunk.stream().anyMatch(log -> log.getId() == null)) {
                throw new BizException("基金 Excel 调库日志写入失败");
            }
        }
        // 3. 将步骤关联到本组承接流程的日志，再批量写入
        for (FundAdjustStepBo step : steps) {
            step.setAdjustLogId(mainByBatch.get(step.getAdjustBatchNo()).getId());
        }
        for (int offset = 0; offset < steps.size(); offset += 1000) {
            List<FundAdjustStepBo> chunk = steps.subList(offset, Math.min(offset + 1000, steps.size()));
            if (fundPoolAdjustMapper.addExcelAdjustStepList(chunk) != chunk.size()) {
                throw new BizException("基金 Excel 调库审批步骤写入失败");
            }
        }
        // 4. 同一事务内按实际调入调出更新直通组池状态，再整理返回结果
        writeExcelDirectPoolStates(directLogs);
        List<FundAdjustSubmitDto> results = new ArrayList<>();
        for (List<FundAdjustLogBo> requestLogs : logsByRequest) {
            FundAdjustSubmitDto result = new FundAdjustSubmitDto();
            result.setAdjustLogIds(requestLogs.stream().map(FundAdjustLogBo::getId).collect(Collectors.toList()));
            result.setAdjustBatchNos(requestLogs.stream().map(FundAdjustLogBo::getAdjustBatchNo).distinct().collect(Collectors.toList()));
            results.add(result);
        }
        return results;
    }

    /**
     * 批量写入直通组的基金池状态
     *
     * 执行顺序：
     * 1. 按调库方向归集已直通日志，分批结束调出项的在池状态
     * 2. 按已回填的日志 ID 分批新增调入项的在池状态
     *
     * @param logs 已直通且日志主键已回填的调库记录
     */
    private void writeExcelDirectPoolStates(List<FundAdjustLogBo> logs) {
        // 1. 批量结束已经生效的调出项
        List<FundAdjustLogBo> outbound = logs.stream()
                .filter(log -> AdjustMode.OUT.getCode().equals(log.getAdjustMode())).collect(Collectors.toList());
        for (int offset = 0; offset < outbound.size(); offset += 1000) {
            List<FundAdjustLogBo> chunk = outbound.subList(offset, Math.min(offset + 1000, outbound.size()));
            // 已不在池的调出项保留通过日志，无需更新池状态
            fundPoolAdjustMapper.deleteExcelPoolStatusList(chunk);
        }
        // 2. 批量写入已经生效的调入项
        List<FundAdjustLogBo> inbound = logs.stream()
                .filter(log -> AdjustMode.IN.getCode().equals(log.getAdjustMode())).collect(Collectors.toList());
        for (int offset = 0; offset < inbound.size(); offset += 1000) {
            List<FundAdjustLogBo> chunk = inbound.subList(offset, Math.min(offset + 1000, inbound.size()));
            if (fundPoolAdjustMapper.addExcelPoolStatusList(chunk) != chunk.size()) {
                throw new BizException("基金 Excel 直通调入的池状态写入失败");
            }
        }
    }

    /**
     * 校验 Excel 内部整批入口的请求边界与跨来源分组冲突
     *
     * 执行顺序：
     * 1. 逐项校验提交级字段
     *
     * @param requests 按 Excel 来源分组构造的提交请求
     */
    private void validateExcelImportRequests(List<FundPoolAdjustSubmitReq> requests) {
        Map<String, String> sourceByFundPool = new HashMap<>();
        for (int index = 0; index < requests.size(); index++) {
            FundPoolAdjustSubmitReq req = requests.get(index);
            if (req == null) {
                throw new BizException("基金 Excel 导入第 " + (index + 1) + " 个来源分组为空");
            }
            // 校验每个来源分组的必填字段，确保后续冲突检查可明确定位
            validateSubmitRequest(req);
            if (req.getFundCode() == null || req.getFundCode().trim().isEmpty()) {
                throw new BizException("基金代码不能为空");
            }
            Set<String> requestPoolKeys = new HashSet<>();
            for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
                if (item == null || item.getTargetPoolId() == null) {
                    throw new BizException("基金 Excel 导入第 " + (index + 1) + " 个来源分组的目标池不能为空");
                }
                if ((item.getReportFileIndexes() != null && !item.getReportFileIndexes().isEmpty())
                        || (item.getMaterialFileIndexes() != null && !item.getMaterialFileIndexes().isEmpty())
                        || (item.getReportSourceAttachmentIds() != null && !item.getReportSourceAttachmentIds().isEmpty())
                        || (item.getMaterialSourceAttachmentIds() != null && !item.getMaterialSourceAttachmentIds().isEmpty())) {
                    throw new BizException("Excel 导入暂不支持报告或材料附件，请通过基金池单笔调库提交");
                }
                // 读取来源组标识，为批内冲突提供可追踪定位
                String groupKey = requireGroupKey(item);
                String key = req.getFundCode().trim() + "|" + item.getTargetPoolId();
                if (requestPoolKeys.add(key)) {
                    String source = "第 " + (index + 1) + " 个来源分组（" + groupKey + "）";
                    String previousSource = sourceByFundPool.putIfAbsent(key, source);
                    if (previousSource != null) {
                        throw new BizException("基金 Excel 导入来源分组冲突：基金 " + req.getFundCode().trim()
                                + "，目标池 ID " + item.getTargetPoolId() + "，" + previousSource + "与" + source
                                + "重复调整同一目标池（含相反方向）");
                    }
                }
            }
        }
    }

    /**
     * 校验提交级字段
     *
     * 执行顺序：
     * 1. 检查基金评分和投资类型，投资类型必须是已定义的值
     * 2. 检查风管领导审批选项已填写，且取值只能为 0 或 1
     * 3. 检查调整人 ID，未提交任何基金调库明细时终止处理
     *
     * @param req 待提交的基金调库申请
     */
    private void validateSubmitRequest(FundPoolAdjustSubmitReq req) {
        // 1. 检查基金评分和投资类型
        if (req.getFundScore() == null) {
            throw new BizException("基金评分不能为空");
        }
        if (!FundInvestmentType.isValid(req.getFundInvestmentType())) {
            throw new BizException("基金投资类型不能为空且必须为合法枚举值");
        }
        // 2. 检查风管领导审批选项
        if (req.getNeedRiskLeaderApproval() == null) {
            throw new BizException("请选择风管领导审批");
        }
        if (req.getNeedRiskLeaderApproval() != 0
                && req.getNeedRiskLeaderApproval() != 1) {
            throw new BizException("风管领导审批仅允许为 0 或 1");
        }
        // 3. 检查调整人和调库明细
        if (req.getAdjusterId() == null || req.getAdjusterId().trim().isEmpty()) {
            throw new BizException("调整人 ID 不能为空");
        }
        if (req.getItems() == null || req.getItems().isEmpty()) {
            throw new BizException("至少提交一条基金调库明细");
        }
    }

    /**
     * 校验提交明细与重新读取后的基金、投资池和审批流程一致
     *
     * 执行顺序：
     * 1. 非管理员需解析用户 ID 并查询可调整的投资池
     * 2. 逐项执行单池通用基金调库校验
     * 3. 按提交入口复核所选审批流程，Excel 还可选择有效的批量流程
     *
     * @param req 待提交的基金调库申请
     * @param fund 最新基金主档
     * @param poolMap 当前投资池映射
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     * @param cache 本轮批量或 Excel 校验预加载的共享缓存，普通单笔入口为空
     * @param excelImport 是否为 Excel 导入提交入口
     */
    private void validateSubmitItems(FundPoolAdjustSubmitReq req, FundInfoBo fund,
                                     Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                     List<PoolRelationBo> relations, AssetExcelCheckData cache, boolean excelImport) {
        // 1. 按入口校验权限：Excel 仅校验 Excel 导入权限，普通与批量校验调整权限
        Set<Long> allowedPoolIds;
        if (excelImport) {
            // 优先使用预加载缓存，否则解析操作人 ID 查询 Excel 导入权限池
            allowedPoolIds = cache != null ? cache.excelImportablePools
                    : AdminUserIdUtil.isAdminUser(req.getAdjusterId())
                    ? poolMap.keySet() : queryExcelImportablePoolIds(parseUserId(req.getAdjusterId()));
        } else {
            // 优先使用预加载缓存，否则解析操作人 ID 查询可调整权限池
            allowedPoolIds = cache != null ? cache.adjustablePools
                    : AdminUserIdUtil.isAdminUser(req.getAdjusterId())
                    ? poolMap.keySet() : queryAdjustablePoolIds(parseUserId(req.getAdjusterId()));
        }
        Set<Long> requestInPoolIds = new HashSet<>();
        Set<Long> requestOutPoolIds = new HashSet<>();
        Set<Long> sourcePoolIds = new HashSet<>(currentPoolIds);
        for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            if (item != null && item.getTargetPoolId() != null) {
                if (AdjustMode.IN.getCode().equals(item.getAdjustMode())) {
                    requestInPoolIds.add(item.getTargetPoolId());
                    sourcePoolIds.add(item.getTargetPoolId());
                } else if (AdjustMode.OUT.getCode().equals(item.getAdjustMode())) {
                    requestOutPoolIds.add(item.getTargetPoolId());
                }
            }
        }
        Set<String> keys = new HashSet<>();
        for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            // 确认提交明细的目标投资池仍然存在
            InvestmentPoolBo pool = requirePool(poolMap, item.getTargetPoolId());
            if ((!excelImport || ITEM_MANUAL.equals(item.getItemTag())) && !allowedPoolIds.contains(pool.getId())) {
                throw new BizException((excelImport ? "当前用户没有投资池 Excel 导入权限：" : "当前用户没有投资池调整权限：")
                        + pool.getPoolName());
            }
            // 按最新池状态和关系配置复核当前调整项
            List<String> failures = !excelImport
                    ? validatePoolAdjust(fund, pool, item.getAdjustMode(), currentPoolIds, sourcePoolIds, poolMap,
                            relations, null, true, cache, requestInPoolIds, requestOutPoolIds, req.getFundScore(), true)
                    : AssetExcelAdjustRules.validateState("基金", item.getAdjustMode(), currentPoolIds.contains(pool.getId()),
                            () -> hasPendingProcessInPoolGroup(fund.getFundCode(), pool.getId(), poolMap, null, cache));
            if (!failures.isEmpty()) {
                throw new BizException(pool.getPoolName() + "：" + String.join("；", failures));
            }
            // 生成目标池与调整方向的唯一键以检查重复明细
            String itemKey = itemKey(item.getTargetPoolId(), item.getAdjustMode());
            if (!keys.add(itemKey)) {
                throw new BizException("提交明细存在重复投资池及方向：" + pool.getPoolName());
            }
            // 阻止当前用户短时间内对同一基金和目标池重复提交
            if (cache == null ? fundPoolAdjustMapper.queryRecentDuplicate(fund.getFundCode(), pool.getId(),
                    item.getAdjustMode(), req.getAdjusterId())
                    : cache.hasRecent(fund.getFundCode(), pool.getId(), item.getAdjustMode())) {
                throw new BizException("请勿在短时间内重复提交基金调库申请：" + pool.getPoolName());
            }
            FundPoolAdjustSubmitReq.AdjustItem manual = ITEM_MANUAL.equals(item.getItemTag()) ? item : null;
            if (manual != null) {
                if (!excelImport) {
                    // 普通与批量调库仍使用目标池配置的一般流程
                    validateNormalFlow(manual, pool, fund.getFundCode(), cache);
                } else {
                    // Excel 提交时复核所选一般或批量流程仍可用
                    validateExcelFlow(manual, pool, fund.getFundCode(), cache);
                }
            }
            if (!excelImport) {
                // 对齐债券：Excel 导入不因目标池报告限制阻断；普通与批量按配置校验报告
                validateReportRestriction(item, pool);
            }
        }
    }

    /**
     * 提交前核对基金 Excel 所选流程仍属于当前目标池的有效配置
     *
     * 执行顺序：
     * 1. 重新匹配当前方向的一般和批量流程
     * 2. 核对所选流程的 ID、Key 和类型，任一不符时要求重新校验
     *
     * @param item 提交主项或提供默认流程的来源主项
     * @param pool 来源主项的实际目标池
     * @param fundCode 本次提交的基金代码
     * @param excel 本次提交已读取的状态
     */
    private void validateExcelFlow(FundPoolAdjustSubmitReq.AdjustItem item, InvestmentPoolBo pool, String fundCode,
            AssetExcelCheckData excel) {
        // 按锁定后的池配置重新取得审批候选
        List<FundAdjustCheckDto.FlowOption> options = buildExcelFlowOptions(
                pool, item.getAdjustMode(), fundCode, excel, Collections.emptyList());
        if (options.stream().noneMatch(option -> option.isSelectable()
                && Objects.equals(option.getFlowId(), item.getFlowId())
                && Objects.equals(option.getFlowKey(), item.getFlowKey())
                && Objects.equals(option.getFlowType(), item.getFlowType()))) {
            throw new BizException("目标池的一般或批量审批流程不可用，请重新校验：" + pool.getPoolName());
        }
    }

    /**
     * 校验一般流程快照，禁止快速和批量流程替代
     *
     * 执行顺序：
     * 1. 确认目标池的一般流程已发布且包含人工审批节点
     *
     * @param item 手工调整项及其选择的流程
     * @param pool 目标投资池的流程配置
     * @param fundCode 当前基金代码，用于临时代码的 O32 人工节点判断
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     */
    private void validateNormalFlow(FundPoolAdjustSubmitReq.AdjustItem item, InvestmentPoolBo pool, String fundCode,
                                    AssetExcelCheckData excel) {
        Long expectedId = AdjustMode.IN.getCode().equals(item.getAdjustMode())
                ? pool.getInFlowId() : pool.getOutFlowId();
        String expectedKey = AdjustMode.IN.getCode().equals(item.getAdjustMode())
                ? pool.getInFlowKey() : pool.getOutFlowKey();
        String expectedType = (AdjustMode.IN.getCode().equals(item.getAdjustMode())
                ? FlowType.NORMAL_INBOUND : FlowType.NORMAL_OUTBOUND).getCode();
        if (expectedId == null || !expectedId.equals(item.getFlowId())
                || expectedKey == null || !expectedKey.equals(item.getFlowKey())
                || !expectedType.equals(item.getFlowType())) {
            throw new BizException("只能选择目标投资池配置的一般审批流程：" + pool.getPoolName());
        }
        // 确认目标池的一般流程已发布且包含人工审批节点
        if (buildFlowSnapshot(expectedId, fundCode, excel) == null) {
            throw new BizException("目标投资池的一般审批流程未发布：" + pool.getPoolName());
        }
    }

    /**
     * 校验投资池报告限制和其他材料限制
     *
     * 执行顺序：
     * 1. 手工调整项按调入或调出方向读取报告限制，没有报告限制时直接通过
     * 2. 需要报告时，检查已上传报告或已选择报告库附件
     * 3. 要求内部报告时校验内部库来源，其他报告限制下检查已选择的报告库附件是否有效
     * 4. 按调入或调出方向校验其他材料限制与报告库来源
     *
     * @param item 待提交调整项及其报告和其他材料附件
     * @param pool 目标投资池的限制配置
     */
    private void validateReportRestriction(FundPoolAdjustSubmitReq.AdjustItem item, InvestmentPoolBo pool) {
        // 1. 主动引用报告库附件时无论是否必填均核验来源有效
        boolean hasManual = item.getReportFileIndexes() != null && !item.getReportFileIndexes().isEmpty();
        boolean hasSource = item.getReportSourceAttachmentIds() != null
                && !item.getReportSourceAttachmentIds().isEmpty();
        if (!ITEM_MANUAL.equals(item.getItemTag())) {
            if (hasSource) {
                sysAttachmentService.validateCreditReportSources(item.getReportSourceAttachmentIds(), false);
            }
        } else {
            String restriction = AdjustMode.IN.getCode().equals(item.getAdjustMode())
                    ? pool.getInReportRestriction() : pool.getOutReportRestriction();
            if (restriction == null || restriction.isEmpty() || "none".equals(restriction)) {
                if (hasSource) {
                    sysAttachmentService.validateCreditReportSources(item.getReportSourceAttachmentIds(), false);
                }
            } else {
                // 2. 要求内部报告时必须从内部报告库选择，其他报告限制下检查已上传或已选择报告
                boolean internalRequired = "internal".equals(restriction);
                if (internalRequired) {
                    if (!hasSource) {
                        throw new BizException("目标池[" + pool.getPoolName() + "]要求内部研究报告，请在研究报告处从内部报告库选择");
                    }
                } else if (!hasManual && !hasSource) {
                    throw new BizException("目标池[" + pool.getPoolName() + "]要求研究报告，请在研究报告处上传附件或选择报告");
                }
                // 3. 核验已选择报告库附件来源有效
                if (hasSource) {
                    sysAttachmentService.validateCreditReportSources(item.getReportSourceAttachmentIds(), internalRequired);
                }
            }
        }
        // 4. 校验其他材料限制（按调入或调出方向读取配置，主动引用报告库时同样核验来源）
        boolean hasMaterialManual = item.getMaterialFileIndexes() != null && !item.getMaterialFileIndexes().isEmpty();
        boolean hasMaterialSource = item.getMaterialSourceAttachmentIds() != null
                && !item.getMaterialSourceAttachmentIds().isEmpty();
        if (!ITEM_MANUAL.equals(item.getItemTag())) {
            if (hasMaterialSource) {
                sysAttachmentService.validateCreditReportSources(item.getMaterialSourceAttachmentIds(), false);
            }
            return;
        }
        String materialRestriction = AdjustMode.IN.getCode().equals(item.getAdjustMode())
                ? pool.getInMaterialRestriction() : pool.getOutMaterialRestriction();
        if (materialRestriction == null || materialRestriction.isEmpty() || "none".equals(materialRestriction)) {
            if (hasMaterialSource) {
                sysAttachmentService.validateCreditReportSources(item.getMaterialSourceAttachmentIds(), false);
            }
            return;
        }
        boolean materialInternalRequired = "internal".equals(materialRestriction);
        if (materialInternalRequired) {
            if (!hasMaterialSource) {
                throw new BizException("目标池[" + pool.getPoolName() + "]要求其他材料必须为内部研究报告，请在其他材料处从内部报告库选择");
            }
        } else if (!hasMaterialManual && !hasMaterialSource) {
            throw new BizException("目标池[" + pool.getPoolName() + "]要求其他材料，请在其他材料处上传附件或选择报告");
        }
        if (hasMaterialSource) {
            sysAttachmentService.validateCreditReportSources(item.getMaterialSourceAttachmentIds(), materialInternalRequired);
        }
    }

    /**
     * 生成单条校验结果
     *
     * 执行顺序：
     * 1. 用目标池和调整方向定位唯一校验结果
     * 2. 构建目标池的完整层级名称供校验结果展示
     * 3. 对存在的目标池执行基金调库规则校验
     * 4. 汇总弹性限制池提示，Excel 导入另将普通业务限制转成提示
     * 5. 为可选择的目标池生成一般流程候选项
     *
     * @param resultMap 按目标池与方向去重的校验结果
     * @param fund 当前基金主档
     * @param poolId 目标投资池 ID
     * @param adjustMode 调入或调出方向
     * @param itemTag 手工、联动或互斥来源
     * @param groupKey 手工调整项的分组标识
     * @param poolMap 当前投资池映射
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param sourcePoolIds 可用于满足来源池校验的池 ID 集合（含同批调入联动池）
     * @param relations 当前投资池关系配置
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     * @param excelImport 是否为 Excel 导入校验入口
     * @param requestInPoolIds 本次申请计划调入的投资池 ID 集合
     * @param requestOutPoolIds 本次申请计划调出的投资池 ID 集合
     * @param fundScore 当前申请填写的基金评分，为空时跳过范围校验或按必填拦截
     */
    private void addCheckResult(Map<String, FundAdjustCheckDto.CheckResultItem> resultMap, FundInfoBo fund,
                                Long poolId, String adjustMode, String itemTag, String groupKey,
                                Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                Set<Long> sourcePoolIds, List<PoolRelationBo> relations,
                                AssetExcelCheckData excel, boolean excelImport,
                                Set<Long> requestInPoolIds, Set<Long> requestOutPoolIds, BigDecimal fundScore) {
        // 1. 用目标池和调整方向定位唯一校验结果
        String key = itemKey(poolId, adjustMode);
        if (resultMap.containsKey(key)) {
            return;
        }
        InvestmentPoolBo pool = poolMap.get(poolId);
        FundAdjustCheckDto.CheckResultItem result = new FundAdjustCheckDto.CheckResultItem();
        result.setFundCode(fund.getFundCode());
        result.setFundShortName(fund.getFundShortName());
        result.setSecurityType(fund.getSecurityType());
        result.setTargetPoolId(poolId);
        // 2. 构建目标池的完整层级名称供校验结果展示
        result.setPoolName(pool == null ? null : buildPoolPath(poolId, poolMap));
        result.setPoolType(pool == null ? null : pool.getPoolType());
        result.setAdjustMode(adjustMode);
        result.setItemTag(itemTag);
        result.setAdjustGroupKey(groupKey);
        // 3. 对存在的目标池执行基金调库规则校验
        List<String> failures = pool == null
                ? new ArrayList<>(Collections.singletonList("投资池不存在或已删除"))
                // 执行单池通用基金调库校验
                : validatePoolAdjust(fund, pool, adjustMode, currentPoolIds, sourcePoolIds, poolMap, relations,
                        null, !excelImport, excel, requestInPoolIds, requestOutPoolIds, fundScore, false);
        result.setFailReasons(failures);
        // 4. 保留弹性限制，并将 Excel 普通业务限制移到调整提示
        List<String> warnings = resolveSoftRelationWarnings(poolId, adjustMode, currentPoolIds, poolMap, relations);
        if (excelImport) {
            if ("D".equals(fund.getSecurityStatus())) {
                warnings.add("已终止或退市基金不能发起调库");
            }
            if (pool != null) {
                // 缺失的池无法提交，已有池的普通规则原因仅作提示
                AssetExcelAdjustRules.moveWarnings("基金", failures, warnings);
            }
        }
        result.setWarnings(warnings);
        result.setCanAdjust(failures.isEmpty());
        // 5. 普通调库在此生成候选，Excel 按目标池配置另行匹配一般和批量流程
        result.setFlowOptions(excelImport ? Collections.emptyList() : buildNormalFlowOptions(fund.getFundCode(), pool, adjustMode, failures, excel, false));
        resultMap.put(key, result);
    }

    /**
     * 展开联动与调入互斥调出关系（调出互斥对齐债券作为阻断校验，不展开配套调入）
     *
     * 执行顺序：
     * 1. 调入时展开调入联动与已在池的调入互斥调出项
     * 2. 调出时仅展开调出联动项
     *
     * @param resultMap 已生成的调整项校验结果
     * @param fund 当前基金主档
     * @param manual 手工选择的调整项
     * @param groupKey 手工调整项的分组标识
     * @param poolMap 当前投资池映射
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param sourcePoolIds 可作为来源池判定的池 ID 集合
     * @param relations 当前投资池关系配置
     * @param excel 本轮批次预加载的数据缓存，单笔时为空
     * @param excelImport 是否由 Excel 入口单独匹配审批流程
     * @param requestInPoolIds 本次请求中同时调入的目标池 ID 集合
     * @param requestOutPoolIds 本次请求中同时调出的目标池 ID 集合
     * @param fundScore 基金评分，可为空
     */
    private void expandRelationItems(Map<String, FundAdjustCheckDto.CheckResultItem> resultMap, FundInfoBo fund,
                                     FundAdjustCheckReq.CheckItem manual, String groupKey,
                                     Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                     Set<Long> sourcePoolIds, List<PoolRelationBo> relations,
                                     AssetExcelCheckData excel, boolean excelImport,
                                     Set<Long> requestInPoolIds, Set<Long> requestOutPoolIds, BigDecimal fundScore) {
        for (PoolRelationBo relation : relations) {
            if (!manual.getTargetPoolId().equals(relation.getPoolId())) {
                continue;
            }
            if (AdjustMode.IN.getCode().equals(manual.getAdjustMode())) {
                if (RelationType.IN_LINKED.getCode().equals(relation.getRelationType())) {
                    // 为调入联动池补充同方向调整项
                    addCheckResult(resultMap, fund, relation.getRelationPoolId(), AdjustMode.IN.getCode(),
                            ITEM_LINKAGE, groupKey, poolMap, currentPoolIds, sourcePoolIds, relations,
                            excel, excelImport, requestInPoolIds, requestOutPoolIds, fundScore);
                } else if (RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())
                        && currentPoolIds.contains(relation.getRelationPoolId())) {
                    // 为已入池的调入互斥池补充调出项
                    addCheckResult(resultMap, fund, relation.getRelationPoolId(), AdjustMode.OUT.getCode(),
                            ITEM_MUTEX, groupKey, poolMap, currentPoolIds, sourcePoolIds, relations,
                            excel, excelImport, requestInPoolIds, requestOutPoolIds, fundScore);
                }
            } else if (AdjustMode.OUT.getCode().equals(manual.getAdjustMode())) {
                if (RelationType.OUT_LINKED.getCode().equals(relation.getRelationType())) {
                    // 为调出联动池补充同方向调整项
                    addCheckResult(resultMap, fund, relation.getRelationPoolId(), AdjustMode.OUT.getCode(),
                            ITEM_LINKAGE, groupKey, poolMap, currentPoolIds, sourcePoolIds, relations,
                            excel, excelImport, requestInPoolIds, requestOutPoolIds, fundScore);
                }
            }
        }
    }

    /**
     * 执行基金单池规则校验，对齐债券全局禁止池、顶级池组在途、来源池 OR、调出互斥阻断与评分限制
     *
     * 执行顺序：
     * 1. 校验目标池启用、锁定、基金大类、基金品种及市场准入配置
     * 2. 对照当前池状态判断调入或调出方向是否有效，并拦截全局禁止池调入
     * 3. 调入前检查目标池剩余容量（仅 maxCapacity > 0 生效）与基金评分限制
     * 4. 按顶级根池组拦截同池组内存在待处理审批流程的并发申请
     * 5. 校验来源池（OR 语义含同批调入）、调入调出限制池、调出互斥池及同批互斥冲突
     * 6. 校验开放日区间与调出冻结期（缺失入池时间阻断）
     * 7. 按需校验目标池配置了已发布且含人工节点的一般审批流程
     *
     * @param fund 当前基金主档
     * @param pool 目标投资池
     * @param adjustMode 调入或调出方向
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param sourcePoolIds 可作为来源池判定的池 ID（含同批调入池）
     * @param poolMap 当前投资池映射
     * @param relations 当前投资池关系配置
     * @param excludedBatchNo 复核时需要排除的调库批次号
     * @param validateFlow 是否校验目标池当前发布的一般流程
     * @param excel 本轮预加载数据缓存，单笔时为空
     * @param requestInPoolIds 本次请求同时调入的目标池 ID
     * @param requestOutPoolIds 本次请求同时调出的目标池 ID
     * @param fundScore 基金评分，可为空
     * @param requireFundRate 为 true 且目标池配置了评分限制时强制校验评分非空
     * @return 校验失败原因列表
     */
    private List<String> validatePoolAdjust(FundInfoBo fund, InvestmentPoolBo pool, String adjustMode,
                                            Set<Long> currentPoolIds, Set<Long> sourcePoolIds,
                                            Map<Long, InvestmentPoolBo> poolMap, List<PoolRelationBo> relations,
                                            String excludedBatchNo, boolean validateFlow, AssetExcelCheckData excel,
                                            Set<Long> requestInPoolIds, Set<Long> requestOutPoolIds,
                                            BigDecimal fundScore, boolean requireFundRate) {
        List<String> failures = new ArrayList<>();
        if (!AdjustMode.IN.getCode().equals(adjustMode) && !AdjustMode.OUT.getCode().equals(adjustMode)) {
            failures.add("调整方向不合法");
            return failures;
        }
        // 1. 校验目标池状态、基金大类及对基金品种、基金市场的准入配置
        if (!ENABLED.equals(pool.getStatus())) {
            failures.add("投资池未启用");
        }
        if (Integer.valueOf(1).equals(pool.getLockFlag())) {
            failures.add("投资池已锁定");
        }
        if (!PoolCategory.FUND.getCode().equals(pool.getPoolCategory())) {
            failures.add("目标投资池不属于基金大类");
        }
        if (pool.getVarietyCodes() == null || !pool.getVarietyCodes().contains(FUND_VARIETY_TOKEN)) {
            failures.add("投资池不支持基金品种");
        }
        String marketToken = "\"" + fund.getMarketCode() + "\"";
        if (pool.getMarketCodes() == null || !pool.getMarketCodes().contains(marketToken)) {
            failures.add("基金市场不在投资池允许范围内");
        }
        // 2. 对照当前池状态判断调入或调出方向是否仍然有效，并拦截全局禁止池调入
        boolean currentlyIn = currentPoolIds.contains(pool.getId());
        if (AdjustMode.IN.getCode().equals(adjustMode) && currentlyIn) {
            failures.add("基金已在目标投资池中");
        }
        if (AdjustMode.OUT.getCode().equals(adjustMode) && !currentlyIn) {
            failures.add("基金当前不在目标投资池中");
        }
        // 调入非禁止池时校验基金是否位于全局禁止池
        if (AdjustMode.IN.getCode().equals(adjustMode)
                && !PoolType.FORBIDDEN.getCode().equals(pool.getPoolType())
                && isInForbiddenPool(currentPoolIds, poolMap)) {
            failures.add("基金当前在禁止池中");
        }
        // 3. 调入前检查基金评分准入限制
        if (AdjustMode.IN.getCode().equals(adjustMode)
                && pool.getFundRateLimit() != null && !pool.getFundRateLimit().trim().isEmpty()
                && (fundScore != null || requireFundRate)) {
            // 按目标池配置的基金评分表达式核验当前评分
            String rateFailure = validateFundRateLimit(pool, fundScore);
            if (rateFailure != null) {
                failures.add(rateFailure);
            }
        }
        // 4. 按顶级根池组阻止同一基金在同池组存在未完成调库流程时再次申请
        if (hasPendingProcessInPoolGroup(fund.getFundCode(), pool.getId(), poolMap, excludedBatchNo, excel)) {
            failures.add("该基金在目标投资池存在待处理流程");
        }
        // 5. 校验目标池配置的来源池、限制池、调出互斥池及同批互斥冲突
        validateRelationRestrictions(failures, pool.getId(), adjustMode, currentPoolIds, sourcePoolIds,
                poolMap, relations, requestInPoolIds, requestOutPoolIds);
        // 6. 配置开放日限制的投资池仅在开放区间内允许调整
        if (Integer.valueOf(1).equals(pool.getOpenDayAdjust())) {
            String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
            boolean open = excel == null ? fundPoolAdjustMapper.queryPoolInOpenDay(pool.getId(), today)
                    : excel.openPools.computeIfAbsent(pool.getId(), id -> fundPoolAdjustMapper.queryPoolInOpenDay(id, today));
            if (!open) {
                failures.add("当前日期不在投资池开放日区间内");
            }
        }
        // 7. 调出前核对基金入池时间是否满足冻结期要求
        if (AdjustMode.OUT.getCode().equals(adjustMode) && pool.getFrozenPeriodIn() != null
                && pool.getFrozenPeriodIn() > 0) {
            Date entryTime = excel == null ? fundPoolAdjustMapper.queryFundPoolEntryTime(fund.getFundCode(), pool.getId())
                    : excel.entryTime(fund.getFundCode(), pool.getId());
            if (entryTime == null) {
                failures.add("基金入池生效时间缺失，无法复核冻结期");
            } else {
                LocalDate entryDate = entryTime.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
                long days = ChronoUnit.DAYS.between(entryDate, LocalDate.now());
                if (days < pool.getFrozenPeriodIn()) {
                    failures.add("基金仍在调出冻结期内");
                }
            }
        }
        if (validateFlow) {
            Long flowId = AdjustMode.IN.getCode().equals(adjustMode) ? pool.getInFlowId() : pool.getOutFlowId();
            // 确认目标池配置了已发布且含人工审批的流程
            if (flowId == null || buildFlowSnapshot(flowId, fund.getFundCode(), excel) == null) {
                failures.add("目标投资池未配置已发布的一般审批流程");
            }
        }
        return failures;
    }

    /**
     * 判断基金当前是否处于任意全局禁止池中
     *
     * 执行顺序：
     * 1. 遍历基金当前在池 ID，检查对应池配置是否为 forbidden 类型
     *
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param poolMap 投资池配置映射
     * @return true=当前在全局禁止池中，false=不在全局禁止池中
     */
    private boolean isInForbiddenPool(Set<Long> currentPoolIds, Map<Long, InvestmentPoolBo> poolMap) {
        if (currentPoolIds == null || currentPoolIds.isEmpty() || poolMap == null) {
            return false;
        }
        for (Long poolId : currentPoolIds) {
            InvestmentPoolBo pool = poolMap.get(poolId);
            if (pool != null && PoolType.FORBIDDEN.getCode().equals(pool.getPoolType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按顶级根池组判断基金是否存在未完结的调库流程
     *
     * 执行顺序：
     * 1. 存在批次缓存时直接复用缓存的根池组在途判定
     * 2. 无缓存时查询全部在途目标池并归并至顶级根池比对，同时兼容单池查询兜底
     *
     * @param fundCode 基金代码
     * @param targetPoolId 目标投资池 ID
     * @param poolMap 当前投资池映射
     * @param excludedBatchNo 需排除的当前审批批次号
     * @param excel 批次缓存，可为空
     * @return true=同顶级池组存在待处理流程，false=不存在
     */
    private boolean hasPendingProcessInPoolGroup(String fundCode, Long targetPoolId,
                                                 Map<Long, InvestmentPoolBo> poolMap,
                                                 String excludedBatchNo, AssetExcelCheckData excel) {
        if (excel != null) {
            return excel.hasPending(fundCode, targetPoolId);
        }
        List<Long> pendingPools = fundPoolAdjustMapper.queryFundPendingPoolIdList(fundCode, excludedBatchNo);
        if (pendingPools != null && !pendingPools.isEmpty()) {
            Long targetRoot = AssetExcelCheckData.resolveRootPoolId(targetPoolId, poolMap);
            for (Long pendingPoolId : pendingPools) {
                if (Objects.equals(targetPoolId, pendingPoolId)
                        || (targetRoot != null && targetRoot.equals(AssetExcelCheckData.resolveRootPoolId(pendingPoolId, poolMap)))) {
                    return true;
                }
            }
        }
        return fundPoolAdjustMapper.queryFundHasPendingProcess(fundCode, targetPoolId, excludedBatchNo);
    }

    /**
     * 按投资池配置的基金评分表达式（如 60<=#rate<=100）校验基金评分
     *
     * 执行顺序：
     * 1. 目标池未配置评分限制时直接通过
     * 2. 评分缺失时返回池评分要求提示
     * 3. 依次校验下限（<=#rate、<#rate）与上限（#rate<=、#rate<）
     *
     * @param pool 目标投资池
     * @param fundScore 基金评分
     * @return 校验失败提示，通过时返回 null
     */
    private String validateFundRateLimit(InvestmentPoolBo pool, BigDecimal fundScore) {
        if (pool == null || pool.getFundRateLimit() == null || pool.getFundRateLimit().trim().isEmpty()) {
            return null;
        }
        String rate = pool.getFundRateLimit().replaceAll("\\s+", "");
        if (fundScore == null) {
            return pool.getPoolName() + "的评分，必须在" + rate.replace("#rate", "基金评分");
        }
        double value = fundScore.doubleValue();
        boolean ok = true;
        if (rate.indexOf("<=#rate") > 0) {
            // 解析闭区间下限边界并比对当前评分
            Double lower = parseRateBound(rate.substring(0, rate.indexOf("<=#rate")));
            if (lower == null || !(lower <= value)) {
                ok = false;
            }
        } else if (rate.indexOf("<#rate") > 0) {
            // 解析开区间下限边界并比对当前评分
            Double lower = parseRateBound(rate.substring(0, rate.indexOf("<#rate")));
            if (lower == null || !(lower < value)) {
                ok = false;
            }
        }
        int leIdx = rate.indexOf("#rate<=");
        int ltIdx = rate.indexOf("#rate<");
        if (leIdx >= 0) {
            // 解析闭区间上限边界并比对当前评分
            Double upper = parseRateBound(rate.substring(leIdx + "#rate<=".length()));
            if (upper == null || !(value <= upper)) {
                ok = false;
            }
        } else if (ltIdx >= 0) {
            // 解析开区间上限边界并比对当前评分
            Double upper = parseRateBound(rate.substring(ltIdx + "#rate<".length()));
            if (upper == null || !(value < upper)) {
                ok = false;
            }
        }
        return ok ? null : pool.getPoolName() + "的评分，必须在" + rate.replace("#rate", "基金评分");
    }

    /**
     * 严格解析评分表达式边界值，非法数值返回 null
     *
     * 执行顺序：
     * 1. 去除首尾空白并校验非空后转为 Double，解析失败返回 null
     *
     * @param text 边界值文本
     * @return 数值边界，非法或为空时返回 null
     */
    private Double parseRateBound(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        try {
            return Double.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 校验来源池（OR 语义）、限制池、调出互斥池及同批互斥冲突关系
     *
     * 执行顺序：
     * 1. 收集来源池配置并按 OR 语义对照当前在池与同批调入池判断
     * 2. 校验调入/调出限制池及调出互斥池（命中时阻断并展示具体池路径）
     * 3. 校验同次请求同时勾选互斥池的冲突
     *
     * @param failures 待追加阻断原因的结果列表
     * @param poolId 目标投资池 ID
     * @param adjustMode 调入或调出方向
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param sourcePoolIds 参与来源校验的池 ID（含同批调入池）
     * @param poolMap 投资池配置映射
     * @param relations 当前投资池关系配置
     * @param requestInPoolIds 本次请求同时调入的目标池 ID
     * @param requestOutPoolIds 本次请求同时调出的目标池 ID
     */
    private void validateRelationRestrictions(List<String> failures, Long poolId, String adjustMode,
                                              Set<Long> currentPoolIds, Set<Long> sourcePoolIds,
                                              Map<Long, InvestmentPoolBo> poolMap, List<PoolRelationBo> relations,
                                              Set<Long> requestInPoolIds, Set<Long> requestOutPoolIds) {
        boolean hasSource = false;
        boolean matchesSource = false;
        List<String> sourceNames = new ArrayList<>();
        for (PoolRelationBo relation : relations) {
            if (!poolId.equals(relation.getPoolId())) {
                continue;
            }
            Long relPoolId = relation.getRelationPoolId();
            // 拼装关联投资池完整路径供阻断提示展示
            String relPoolName = buildPoolPath(relPoolId, poolMap);
            String nameSuffix = relPoolName.isEmpty() ? "" : "：" + relPoolName;
            if (RelationType.SOURCE.getCode().equals(relation.getRelationType())) {
                hasSource = true;
                if (sourcePoolIds != null && sourcePoolIds.contains(relPoolId)) {
                    matchesSource = true;
                }
                if (!relPoolName.isEmpty()) {
                    sourceNames.add(relPoolName);
                }
            }
            if (RelationType.IN_RESTRICT.getCode().equals(relation.getRelationType())
                    && AdjustMode.IN.getCode().equals(adjustMode)
                    && currentPoolIds.contains(relPoolId)) {
                failures.add("基金命中调入限制池" + nameSuffix);
            }
            if (RelationType.OUT_RESTRICT.getCode().equals(relation.getRelationType())
                    && AdjustMode.OUT.getCode().equals(adjustMode)
                    && currentPoolIds.contains(relPoolId)) {
                failures.add("基金命中调出限制池" + nameSuffix);
            }
            if (RelationType.OUT_MUTEX.getCode().equals(relation.getRelationType())
                    && AdjustMode.OUT.getCode().equals(adjustMode)
                    && currentPoolIds.contains(relPoolId)) {
                failures.add("基金命中调出互斥池" + nameSuffix);
            }
            if (RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())
                    && AdjustMode.IN.getCode().equals(adjustMode)
                    && requestInPoolIds != null && requestInPoolIds.contains(relPoolId)) {
                failures.add("与以下互斥池不可同时调入" + nameSuffix);
            }
            if (RelationType.OUT_MUTEX.getCode().equals(relation.getRelationType())
                    && AdjustMode.OUT.getCode().equals(adjustMode)
                    && requestOutPoolIds != null && requestOutPoolIds.contains(relPoolId)) {
                failures.add("与以下互斥池不可同时调出" + nameSuffix);
            }
        }
        if (AdjustMode.IN.getCode().equals(adjustMode) && hasSource && !matchesSource) {
            failures.add("基金不在任一配置的来源池中" + (sourceNames.isEmpty() ? "" : "：" + String.join("、", sourceNames)));
        }
    }

    /**
     * 解析弹性限制关系警告
     *
     * 执行顺序：
     * 1. 按调入或调出方向选择弹性限制关系类型
     * 2. 遍历匹配本目标池的关系，命中当前所在池时加入警告（展示全路径池名）
     *
     * @param poolId 目标投资池 ID
     * @param adjustMode 调入或调出方向
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param poolMap 当前投资池映射
     * @param relations 当前投资池关系配置
     * @return 弹性限制警告列表
     */
    private List<String> resolveSoftRelationWarnings(Long poolId, String adjustMode, Set<Long> currentPoolIds,
                                                     Map<Long, InvestmentPoolBo> poolMap,
                                                     List<PoolRelationBo> relations) {
        List<String> warnings = new ArrayList<>();
        String expected = AdjustMode.IN.getCode().equals(adjustMode)
                ? RelationType.IN_SOFT_RESTRICT.getCode() : RelationType.OUT_SOFT_RESTRICT.getCode();
        for (PoolRelationBo relation : relations) {
            if (poolId.equals(relation.getPoolId()) && expected.equals(relation.getRelationType())
                    && currentPoolIds.contains(relation.getRelationPoolId())) {
                // 拼装命中弹性限制池的完整路径用于生成提示文案
                String poolPath = buildPoolPath(relation.getRelationPoolId(), poolMap);
                warnings.add("基金命中弹性限制池"
                        + (poolPath.isEmpty() ? "" : "：" + poolPath));
            }
        }
        return warnings;
    }

    /**
     * 构建目标池唯一的一般流程候选
     *
     * 执行顺序：
     * 1. 投资池为空时返回空列表
     * 2. 仅为已发布且可用的一般流程生成候选项
     *
     * @param fundCode 当前基金的主档代码
     * @param pool 目标投资池
     * @param adjustMode 调入或调出方向
     * @param failures 已发现的调库阻断原因
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     * @param excelImport 是否额外检查 Excel 的实际审批路径
     * @return 一般流程候选项列表
     */
    private List<FundAdjustCheckDto.FlowOption> buildNormalFlowOptions(String fundCode, InvestmentPoolBo pool, String adjustMode,
                                                                       List<String> failures, AssetExcelCheckData excel,
                                                                       boolean excelImport) {
        if (pool == null) {
            return Collections.emptyList();
        }
        Long flowId = AdjustMode.IN.getCode().equals(adjustMode) ? pool.getInFlowId() : pool.getOutFlowId();
        String flowKey = AdjustMode.IN.getCode().equals(adjustMode) ? pool.getInFlowKey() : pool.getOutFlowKey();
        String flowName = AdjustMode.IN.getCode().equals(adjustMode) ? pool.getInFlowName() : pool.getOutFlowName();
        // Excel 额外核对流程 Key 和实际审批路径
        boolean available = excelImport ? isExcelFlowAvailable(flowId, flowKey, fundCode, excel, false)
                : buildFlowSnapshot(flowId, fundCode, excel) != null;
        if (!available) {
            return Collections.emptyList();
        }
        FundAdjustCheckDto.FlowOption option = new FundAdjustCheckDto.FlowOption();
        option.setFlowId(flowId);
        option.setFlowKey(flowKey);
        option.setFlowName(flowName);
        option.setFlowType((AdjustMode.IN.getCode().equals(adjustMode)
                ? FlowType.NORMAL_INBOUND : FlowType.NORMAL_OUTBOUND).getCode());
        option.setRecommended(true);
        option.setMatched(true);
        option.setSelectable(failures.isEmpty());
        option.setMatchReasons(Collections.singletonList("使用目标池配置的默认「" + flowName + "」"));
        option.setUnmatchReasons(Collections.emptyList());
        return Collections.singletonList(option);
    }

    /**
     * 构建基金调库日志，不信任前端基金名称和产品类型
     *
     * 执行顺序：
     * 1. 按手工、联动或互斥来源确定日志调整类型
     * 2. 将目标投资池全路径写入调库日志快照
     *
     * @param req 基金调库申请
     * @param fund 最新基金主档
     * @param item 当前调整项
     * @param manual 同组手工调整项，用于取得流程类型
     * @param pool 目标投资池
     * @param poolMap 当前投资池映射，用于生成完整池名
     * @param batchNo 当前调库分组的批次号
     * @param snapshot 已发布的一般流程快照
     * @return 基金调库日志记录
     */
    private FundAdjustLogBo buildAdjustLog(FundPoolAdjustSubmitReq req, FundInfoBo fund,
                                           FundPoolAdjustSubmitReq.AdjustItem item,
                                           FundPoolAdjustSubmitReq.AdjustItem manual,
                                           InvestmentPoolBo pool, Map<Long, InvestmentPoolBo> poolMap,
                                           String batchNo, FlowSnapshot snapshot) {
        FundAdjustLogBo log = new FundAdjustLogBo();
        log.setFundCode(fund.getFundCode());
        log.setFundName(fund.getFundName());
        log.setFundShortName(fund.getFundShortName());
        log.setSecurityType(fund.getSecurityType());
        log.setFundScore(req.getFundScore());
        log.setFundInvestmentType(req.getFundInvestmentType());
        log.setNeedRiskLeaderApproval(req.getNeedRiskLeaderApproval());
        // 1. 按手工、联动或互斥来源确定日志调整类型
        log.setAdjustType(resolveAdjustType(req.getAdjustType(), item.getItemTag()));
        log.setAdjustMode(item.getAdjustMode());
        log.setAdjustBatchNo(batchNo);
        log.setTargetPoolId(pool.getId());
        // 2. 将目标投资池全路径写入调库日志快照
        log.setTargetPoolName(buildPoolPath(pool.getId(), poolMap));
        log.setPoolType(pool.getPoolType());
        log.setFlowId(snapshot.definition.getId());
        log.setFlowKey(snapshot.definition.getFlowKey());
        log.setFlowType(manual.getFlowType());
        log.setAuditStatus(AuditStatus.SUBMITTED.getCode());
        log.setAdjusterId(req.getAdjusterId());
        log.setAdjusterName(req.getAdjusterName());
        log.setAdjustReason(req.getAdjustReason());
        log.setAdjustAdvice(req.getAdjustAdvice());
        log.setSubmitTime(new Date());
        return log;
    }

    /**
     * 构建投资池全路径名称
     *
     * 执行顺序：
     * 1. 递归取得父级路径以拼接完整池名称
     *
     * @param poolId 当前投资池 ID
     * @param poolMap 当前投资池及其祖先节点映射
     * @return 投资池全路径名称，池 ID 未匹配到记录时返回空字符串
     */
    private String buildPoolPath(Long poolId, Map<Long, InvestmentPoolBo> poolMap) {
        InvestmentPoolBo pool = poolMap.get(poolId);
        if (pool == null) {
            return "";
        }
        String poolName = pool.getPoolName() == null ? "" : pool.getPoolName();
        if (pool.getParentId() == null) {
            return poolName;
        }
        // 递归取得父级路径以拼接完整池名称
        String parentName = buildPoolPath(pool.getParentId(), poolMap);
        return parentName.isEmpty() ? poolName : parentName + "/" + poolName;
    }

    /**
     * 绑定基金专属分类附件
     *
     * 执行顺序：
     * 1. 将本次上传的报告和材料按基金附件分类绑定
     * 2. 将已选择的来源报告和材料复制到当前调库记录
     *
     * @param logId 当前基金调库日志 ID
     * @param item 当前调整项及其附件索引
     * @param submissionFiles 已上传的附件文件上下文，可为空
     * @param uploaderId 附件上传人 ID
     */
    void bindAttachments(Long logId, FundPoolAdjustSubmitReq.AdjustItem item,
                         SysAttachmentService.SubmissionFiles submissionFiles, String uploaderId) {
        // 1. 将本次上传的报告和材料按基金附件分类绑定
        if (submissionFiles != null) {
            sysAttachmentService.bindAttachments(FUND_ADJUST_LOG_TABLE, logId, item.getReportFileIndexes(),
                    AttachmentCategory.FUND_REPORT_HAND.getCode(), submissionFiles);
            sysAttachmentService.bindAttachments(FUND_ADJUST_LOG_TABLE, logId, item.getMaterialFileIndexes(),
                    AttachmentCategory.FUND_MATERIAL_HAND.getCode(), submissionFiles);
        }
        // 2. 将已选择的来源报告和材料复制到当前调库记录
        sysAttachmentService.copyReportAttachments(FUND_ADJUST_LOG_TABLE, logId,
                item.getReportSourceAttachmentIds(), AttachmentPurpose.CREDIT_REPORT.getCode(), uploaderId);
        sysAttachmentService.copyReportAttachments(FUND_ADJUST_LOG_TABLE, logId,
                item.getMaterialSourceAttachmentIds(), AttachmentPurpose.MATERIAL.getCode(), uploaderId);
    }

    /**
     * 构建已发布流程快照
     *
     * 执行顺序：
     * 1. 读取处于启用状态的流程定义及其已发布版本
     * 2. 固定当前发布版本的节点、连线、审批配置和处理人
     * 3. 将当前有效临时代码状态带入快照，供 O32 节点按人工方式处理
     * 4. 确认流程包含实际人工审批节点后返回快照
     *
     * @param flowId 一般审批流程定义 ID
     * @param fundCode 当前基金代码，用于判断 O32 是否需人工处理
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     * @return 已发布流程的快照，流程 ID 缺失、流程未启用或没有启用版本时返回 null
     */
    private FlowSnapshot buildFlowSnapshot(Long flowId, String fundCode, AssetExcelCheckData excel) {
        // 常规流程要求配置人工审批
        return buildFlowSnapshot(flowId, fundCode, excel, false);
    }

    /**
     * 读取当前已发布的基金审批流程快照
     *
     * 执行顺序：
     * 1. 读取启用的流程定义和发布版本，查询节点、连线及审批配置
     * 2. 标记临时代码审批规则，批量流程允许没有人工节点
     *
     * @param flowId 流程定义 ID
     * @param fundCode 当前基金代码
     * @param excel 本轮 Excel 使用的预读数据
     * @param allowDirect 是否允许该批量流程不含人工配置
     * @return 当前发布流程快照，流程或版本不可用时返回 null
     */
    private FlowSnapshot buildFlowSnapshot(Long flowId, String fundCode, AssetExcelCheckData excel, boolean allowDirect) {
        if (flowId == null) {
            return null;
        }
        // 1. 读取处于启用状态的流程定义及其已发布版本（存在缓存时复用，消除批量与 Excel 重复查询）
        FlowDefinitionBo definition;
        if (excel != null) {
            if (excel.cachedFlowIds.add(flowId)) {
                FlowDefinitionBo loaded = flowMapper.queryFlowById(flowId);
                if (loaded != null) {
                    excel.flowDefinitions.put(flowId, loaded);
                }
            }
            definition = excel.flowDefinitions.get(flowId);
        } else {
            definition = flowMapper.queryFlowById(flowId);
        }
        if (definition == null || !FlowStatus.ACTIVE.getCode().equals(definition.getStatus())) {
            return null;
        }
        FlowVersionBo activeVersion = null;
        if (excel != null) {
            if (excel.cachedFlowVersionIds.add(flowId)) {
                for (FlowVersionBo version : flowMapper.queryFlowVersionByFlowIdList(flowId, null)) {
                    if (FlowStatus.ACTIVE.getCode().equals(version.getStatus())) {
                        excel.activeFlowVersions.put(flowId, version);
                        break;
                    }
                }
            }
            activeVersion = excel.activeFlowVersions.get(flowId);
        } else {
            for (FlowVersionBo version : flowMapper.queryFlowVersionByFlowIdList(flowId, null)) {
                if (FlowStatus.ACTIVE.getCode().equals(version.getStatus())) {
                    activeVersion = version;
                    break;
                }
            }
        }
        if (activeVersion == null) {
            return null;
        }
        // 2. 固定当前发布版本的节点、连线、审批配置和处理人
        Long versionId = activeVersion.getId();
        List<FlowNodeBo> nodes;
        List<FlowEdgeBo> edges;
        Map<Long, NodeApprovalConfigBo> configMap;
        Map<Long, List<NodeApprovalHandlerBo>> handlerMap;
        if (excel != null) {
            nodes = excel.flowNodes.computeIfAbsent(versionId, flowMapper::queryFlowNodeListByVersionId);
            edges = excel.flowEdges.computeIfAbsent(versionId, flowMapper::queryFlowEdgeListByVersionId);
            configMap = excel.flowApprovalConfigs.computeIfAbsent(versionId, id -> {
                Map<Long, NodeApprovalConfigBo> map = new HashMap<>();
                for (NodeApprovalConfigBo config : flowMapper.queryApprovalConfigListByVersionId(id)) {
                    map.put(config.getNodeId(), config);
                }
                return map;
            });
            handlerMap = excel.flowApprovalHandlers.computeIfAbsent(versionId, id -> {
                Map<Long, List<NodeApprovalHandlerBo>> map = new HashMap<>();
                for (NodeApprovalHandlerBo handler : flowMapper.queryApprovalHandlerListByVersionId(id)) {
                    map.computeIfAbsent(handler.getApprovalConfigId(), key -> new ArrayList<>()).add(handler);
                }
                return map;
            });
        } else {
            nodes = flowMapper.queryFlowNodeListByVersionId(versionId);
            edges = flowMapper.queryFlowEdgeListByVersionId(versionId);
            configMap = new HashMap<>();
            for (NodeApprovalConfigBo config : flowMapper.queryApprovalConfigListByVersionId(versionId)) {
                configMap.put(config.getNodeId(), config);
            }
            handlerMap = new HashMap<>();
            for (NodeApprovalHandlerBo handler : flowMapper.queryApprovalHandlerListByVersionId(versionId)) {
                handlerMap.computeIfAbsent(handler.getApprovalConfigId(), key -> new ArrayList<>()).add(handler);
            }
        }
        FlowSnapshot snapshot = new FlowSnapshot(definition, nodes, edges, configMap, handlerMap);
        // 3. 关闭临时代码自动审批时，按有效临时登记决定 O32 是否转人工
        snapshot.manualO32 = !temporaryCodeO32AutoApproval && (excel == null
                ? tempFundCodeMapper.queryTemporaryCodeCountByFundCode(fundCode) > 0
                : excel.isTemporaryFund(fundCode));
        // 4. 普通流程检查人工审批配置，批量流程交给实际路径判断能否直通
        return allowDirect || hasManualApprovalNode(snapshot) ? snapshot : null;
    }

    /**
     * 判断基金调库一般流程是否包含至少一个实际人工审批节点
     *
     * 执行顺序：
     * 1. 遍历审批节点，排除系统自动节点和发起人提交节点，找到一个其余审批节点即返回 true
     *
     * @param snapshot 已发布流程的节点及审批配置快照
     * @return true=流程包含实际人工审批节点，false=流程没有实际人工审批节点
     */
    private boolean hasManualApprovalNode(FlowSnapshot snapshot) {
        for (FlowNodeBo node : snapshot.nodes) {
            if (!NodeType.APPROVAL.getCode().equals(node.getNodeType())) {
                continue;
            }
            NodeApprovalConfigBo config = snapshot.configMap.get(node.getId());
            // 判断审批节点是否由系统自动处理
            boolean autoNode = isSystemAutoApproval(config, snapshot.manualO32);
            // 识别通过提交连线流转的发起人节点
            boolean submitNode = config != null
                    && ApprovalStrategy.INITIATOR.getCode().equals(config.getApprovalStrategy())
                    // 判断流程节点是否存在指定动作的后续连线
                    && hasOutgoingRouteAction(snapshot, node, ProcessAction.SUBMIT.getCode());
            if (!autoNode && !submitNode) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断基金调库审批节点是否由系统自动通过
     *
     * 执行顺序：
     * 1. 自动审批节点直接通过，O32 节点按快照记录的人工审批要求判断
     *
     * @param config 当前节点的审批配置
     * @param manualO32 当前基金到达 O32 节点时是否需要人工审批
     * @return true=此节点满足系统自动通过条件，false=此节点不满足系统自动通过条件
     */
    private boolean isSystemAutoApproval(NodeApprovalConfigBo config, boolean manualO32) {
        return config != null && (ApprovalStrategy.AUTO.getCode().equals(config.getApprovalStrategy())
                || (ApprovalStrategy.O32.getCode().equals(config.getApprovalStrategy()) && !manualO32));
    }

    /**
     * 创建开始、发起人和首个人工审批步骤
     *
     * 执行顺序：
     * 1. 定位流程开始节点以创建起始步骤
     * 2. 写入系统自动处理的流程开始步骤
     *
     * @param logId 当前基金调库日志 ID
     * @param batchNo 当前调库批次号
     * @param snapshot 已发布流程快照
     * @param adjusterId 发起人 ID
     * @param adjusterName 发起人姓名
     * @param saveStep 保存当前步骤，Excel 提交时先收集再统一写入
     * @param cache 本轮批量或 Excel 提交预加载的共享缓存，普通单笔入口为空
     * @return true=初始路由已经结束，false=流程尚未结束
     */
    private boolean createInitialSteps(Long logId, String batchNo, FlowSnapshot snapshot,
                                    String adjusterId, String adjusterName, Consumer<FundAdjustStepBo> saveStep,
                                    AssetExcelCheckData cache) {
        // 1. 定位流程开始节点以创建起始步骤
        FlowNodeBo current = findNode(snapshot.nodes, NodeType.START.getCode());
        if (current == null) {
            throw new BizException("一般审批流程缺少开始节点");
        }
        // 2. 写入系统自动处理的流程开始步骤
        insertStep(logId, batchNo, current, null, StepStatus.AUTO_PROCESS.getCode(),
                null, null, ProcessAction.AUTO_PROCESS.getCode(), new Date(), saveStep);
        Set<Long> visited = new HashSet<>();
        while (current != null && current.getId() != null && visited.add(current.getId())) {
            // 沿主流程路径推进到下一个节点
            current = findNextNode(snapshot, current);
            if (current == null) {
                break;
            }
            NodeApprovalConfigBo config = snapshot.configMap.get(current.getId());
            if (NodeType.END.getCode().equals(current.getNodeType())) {
                // 为终止节点记录系统自动完成步骤
                insertStep(logId, batchNo, current, config, StepStatus.AUTO_PROCESS.getCode(),
                        null, null, ProcessAction.AUTO_PROCESS.getCode(), new Date(), saveStep);
                return true;
            }
            // 判断非审批节点或系统自动审批节点是否可直接跳过
            if (!NodeType.APPROVAL.getCode().equals(current.getNodeType())
                    // 判断基金调库审批节点是否由系统自动通过
                    || isSystemAutoApproval(config, snapshot.manualO32)) {
                // 为无需人工处理的节点记录自动完成步骤
                insertStep(logId, batchNo, current, config, StepStatus.AUTO_PROCESS.getCode(),
                        null, null, ProcessAction.AUTO_PROCESS.getCode(), new Date(), saveStep);
                continue;
            }
            // 判断当前节点是否为提交后自动流转的发起人节点
            if (config != null && ApprovalStrategy.INITIATOR.getCode().equals(config.getApprovalStrategy())
                    // 判断流程节点是否存在指定动作的后续连线
                    && hasOutgoingRouteAction(snapshot, current, ProcessAction.SUBMIT.getCode())) {
                // 记录发起人已提交的审批步骤
                insertStep(logId, batchNo, current, config, StepStatus.SUBMIT.getCode(),
                        adjusterId, adjusterName, ProcessAction.SUBMIT.getCode(), new Date(), saveStep);
                continue;
            }
            // 根据审批配置解析首个人工节点的处理人，并排除发起人（与债券链路口径一致，不豁免管理员）
            List<HandlerTarget> configuredHandlers = resolveHandlers(config, snapshot, cache);
            if (configuredHandlers.isEmpty()) {
                // 未配置处理人时仍创建公共待办步骤供后续处理
                insertStep(logId, batchNo, current, config, StepStatus.PENDING.getCode(),
                        null, null, null, null, saveStep);
            } else {
                List<HandlerTarget> handlers = configuredHandlers.stream()
                        .filter(handler -> adjusterId == null || !adjusterId.equals(handler.id))
                        .collect(Collectors.toList());
                if (handlers.isEmpty()) {
                    throw new BizException("审批节点无可用处理人（已排除本流程已参与人员）：" + current.getLabel());
                }
                for (HandlerTarget handler : handlers) {
                    // 为每位可用处理人创建待审批步骤
                    insertStep(logId, batchNo, current, config, StepStatus.PENDING.getCode(),
                            handler.id, handler.name, null, null, saveStep);
                }
            }
            break;
        }
        return false;
    }

    /**
     * 解析审批节点处理人，支持在批量或 Excel 场景复用角色与用户缓存
     *
     * 执行顺序：
     * 1. 审批配置或配置 ID 缺失时返回空列表
     * 2. 读取节点配置的人员，按角色配置展开该角色及其子角色中的用户
     * 3. 按用户 ID 去重并返回候选处理人
     *
     * @param config 当前节点的审批配置
     * @param snapshot 包含处理人配置的流程快照
     * @param cache 本轮缓存，可为空
     * @return 去重后的审批候选人，没有有效配置或候选人时返回空列表
     */
    private List<HandlerTarget> resolveHandlers(NodeApprovalConfigBo config, FlowSnapshot snapshot,
                                                AssetExcelCheckData cache) {
        // 1. 审批配置或配置 ID 缺失时返回空列表
        if (config == null || config.getId() == null) {
            return Collections.emptyList();
        }
        LinkedHashMap<String, HandlerTarget> targets = new LinkedHashMap<>();
        List<RoleBo> allRoles = cache != null ? cache.allRoles : null;
        // 2. 读取节点配置的人员，按角色配置展开该角色及其子角色中的用户
        for (NodeApprovalHandlerBo handler : snapshot.handlerMap.getOrDefault(config.getId(), Collections.emptyList())) {
            if (handler == null || handler.getHandlerId() == null) {
                continue;
            }
            if (HandlerType.USER.getCode().equals(handler.getHandlerType())) {
                String id = String.valueOf(handler.getHandlerId());
                targets.put(id, new HandlerTarget(id, handler.getHandlerName()));
            } else if (HandlerType.ROLE.getCode().equals(handler.getHandlerType())) {
                if (allRoles == null) {
                    allRoles = flowMapper.queryRoleList();
                    if (cache != null) {
                        cache.allRoles = allRoles;
                    }
                }
                List<Long> roleIds = new ArrayList<>();
                // 收集指定角色及其子角色以展开审批用户
                collectDescendantRoleIds(handler.getHandlerId(), roleIds, allRoles, new HashSet<Long>());
                List<UserBo> users;
                if (cache != null) {
                    String roleKey = roleIds.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
                    users = cache.roleUsersCache.computeIfAbsent(roleKey, key -> flowMapper.queryUserList(roleIds, null));
                } else {
                    users = flowMapper.queryUserList(roleIds, null);
                }
                if (users != null) {
                    for (UserBo user : users) {
                        if (user != null && user.getId() != null) {
                            String id = String.valueOf(user.getId());
                            targets.put(id, new HandlerTarget(id, user.getName()));
                        }
                    }
                }
            }
        }
        // 3. 按用户 ID 去重并返回候选处理人
        return new ArrayList<>(targets.values());
    }

    /**
     * 递归收集角色及其子角色 ID
     *
     * 执行顺序：
     * 1. 跳过空角色和已访问的角色，将当前角色加入结果
     * 2. 按父角色关系递归收集未访问的子角色
     *
     * @param roleId 当前角色 ID
     * @param roleIds 已收集的角色 ID
     * @param allRoles 全部角色及父子关系
     * @param visitedRoleIds 防止角色关系循环的已访问 ID
     */
    private void collectDescendantRoleIds(Long roleId, List<Long> roleIds, List<RoleBo> allRoles,
                                          Set<Long> visitedRoleIds) {
        if (roleId == null || !visitedRoleIds.add(roleId)) {
            return;
        }
        roleIds.add(roleId);
        if (allRoles == null) {
            return;
        }
        for (RoleBo role : allRoles) {
            if (role != null && roleId.equals(role.getParentId())) {
                // 递归收集当前角色的子角色及其后代
                collectDescendantRoleIds(role.getId(), roleIds, allRoles, visitedRoleIds);
            }
        }
    }

    /**
     * 新增基金调库步骤
     *
     * 执行顺序：
     * 1. 新增调库审批步骤
     *
     * @param logId 当前基金调库日志 ID
     * @param batchNo 当前调库批次号
     * @param node 当前流程节点
     * @param config 当前节点的审批配置，可为空
     * @param status 待处理、已提交或自动处理状态
     * @param handlerId 当前步骤处理人 ID，可为空
     * @param handlerName 当前步骤处理人姓名，可为空
     * @param action 当前步骤的处理动作，可为空
     * @param processTime 当前步骤的处理时间，可为空
     * @param saveStep 接收组装完成的审批步骤
     */
    private void insertStep(Long logId, String batchNo, FlowNodeBo node, NodeApprovalConfigBo config,
                            String status, String handlerId, String handlerName, String action, Date processTime, Consumer<FundAdjustStepBo> saveStep) {
        FundAdjustStepBo step = new FundAdjustStepBo();
        step.setAdjustLogId(logId);
        step.setAdjustBatchNo(batchNo);
        step.setFlowNodeId(node.getId());
        step.setNodeCode(node.getNodeId());
        step.setNodeLabel(node.getLabel());
        step.setNodeType(node.getNodeType());
        step.setApprovalStrategy(config == null ? null : config.getApprovalStrategy());
        step.setSortOrder(node.getSortOrder());
        step.setStepStatus(status);
        step.setHandlerId(handlerId);
        step.setHandlerName(handlerName);
        step.setProcessAction(action);
        step.setStartTime(new Date());
        step.setProcessTime(processTime);
        saveStep.accept(step);
    }

    /**
     * 沿非驳回主路径查找下一节点
     *
     * 执行顺序：
     * 1. 查找从当前节点出发且动作不是驳回的连线
     * 2. 沿连线查找目标节点，未找到时返回 null
     *
     * @param snapshot 当前流程快照
     * @param current 当前流程节点
     * @return 后续流程节点，不存在时返回 null
     */
    private FlowNodeBo findNextNode(FlowSnapshot snapshot, FlowNodeBo current) {
        for (FlowEdgeBo edge : snapshot.edges) {
            if (current.getId().equals(edge.getFromNodeId())
                    && !ProcessAction.REJECT.getCode().equals(edge.getRouteAction())) {
                for (FlowNodeBo node : snapshot.nodes) {
                    if (node.getId().equals(edge.getToNodeId())) {
                        return node;
                    }
                }
            }
        }
        return null;
    }

    /**
     * 判断流程节点是否存在指定动作的后续连线
     *
     * 执行顺序：
     * 1. 逐条核对连线的起点和动作编码，两者均匹配时返回 true
     *
     * @param snapshot 当前流程快照
     * @param node 待检查的流程节点
     * @param routeAction 需要查找的流转动作
     * @return true=节点存在指定动作的出线，false=节点没有指定动作的出线
     */
    private boolean hasOutgoingRouteAction(FlowSnapshot snapshot, FlowNodeBo node, String routeAction) {
        for (FlowEdgeBo edge : snapshot.edges) {
            if (node.getId().equals(edge.getFromNodeId()) && routeAction.equals(edge.getRouteAction())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按类型查找流程节点
     *
     * 执行顺序：
     * 1. 按列表顺序查找类型相同的第一个节点，没有匹配时返回 null
     *
     * @param nodes 当前流程的节点列表
     * @param nodeType 需要查找的节点类型
     * @return 流程节点，不存在时返回 null
     */
    private FlowNodeBo findNode(List<FlowNodeBo> nodes, String nodeType) {
        for (FlowNodeBo node : nodes) {
            if (nodeType.equals(node.getNodeType())) {
                return node;
            }
        }
        return null;
    }

    /**
     * 按调整权限过滤投资池并保留祖先
     *
     * 执行顺序：
     * 1. 查询当前用户可直接调整的投资池 ID
     * 2. 按调整权限过滤投资池并保留祖先
     *
     * @param pools 全部投资池
     * @param userId 当前用户 ID
     * @return 按调整权限过滤后的投资池列表
     */
    private List<InvestmentPoolBo> filterPoolsByPermission(List<InvestmentPoolBo> pools, Long userId) {
        // 查询当前用户可直接调整的投资池 ID
        Set<Long> allowedIds = queryAdjustablePoolIds(userId);
        Map<Long, InvestmentPoolBo> poolMap = pools.stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> visibleIds = new HashSet<>();
        for (Long allowedId : allowedIds) {
            InvestmentPoolBo current = poolMap.get(allowedId);
            while (current != null && visibleIds.add(current.getId())) {
                current = poolMap.get(current.getParentId());
            }
        }
        return pools.stream().filter(pool -> visibleIds.contains(pool.getId())).collect(Collectors.toList());
    }

    /**
     * 查询用户直接或通过角色拥有调整权限的池
     *
     * 执行顺序：
     * 1. 汇总用户所属角色及池级可调整人员配置
     * 2. 按类型查询权限列表
     *
     * @param userId 当前用户 ID
     * @return 用户可调整的池 ID 集合
     */
    private Set<Long> queryAdjustablePoolIds(Long userId) {
        // 按调整权限类型查询用户及角色对应的投资池集合
        return queryPoolIdsByPermission(userId, PermissionType.ADJUSTABLE);
    }

    /**
     * 查询用户直接或通过角色拥有 Excel 导入权限的池
     *
     * 执行顺序：
     * 1. 汇总用户所属角色及池级 Excel 导入权限配置
     *
     * @param userId 当前用户 ID
     * @return 用户拥有 Excel 导入权限的池 ID 集合
     */
    private Set<Long> queryExcelImportablePoolIds(Long userId) {
        // 按 Excel 导入权限类型查询用户及角色对应的投资池集合
        return queryPoolIdsByPermission(userId, PermissionType.EXCEL_IMPORTABLE);
    }

    /**
     * 按权限类型查询用户本人及所属角色对应的投资池 ID
     *
     * 执行顺序：
     * 1. 读取用户所属角色 ID 集合
     * 2. 筛选匹配该用户或其所属角色的池权限记录
     *
     * @param userId 当前用户 ID
     * @param type 权限类型
     * @return 符合条件的投资池 ID 集合
     */
    private Set<Long> queryPoolIdsByPermission(Long userId, PermissionType type) {
        // 1. 读取用户所属角色 ID 集合
        Set<Long> roleIds = new HashSet<>(investmentPoolMapper.queryUserRoleIdList(userId));
        Set<Long> poolIds = new HashSet<>();
        // 2. 筛选匹配该用户或其所属角色的池权限记录
        for (PoolPermissionBo permission : investmentPoolMapper.queryPermissionListByType(type.getCode())) {
            if (permission.getPoolId() == null || permission.getHandlerId() == null) {
                continue;
            }
            if (HandlerType.USER.getCode().equals(permission.getHandlerType())
                    && permission.getHandlerId().equals(userId)) {
                poolIds.add(permission.getPoolId());
            } else if (HandlerType.ROLE.getCode().equals(permission.getHandlerType())
                    && roleIds.contains(permission.getHandlerId())) {
                poolIds.add(permission.getPoolId());
            }
        }
        return poolIds;
    }

    /**
     * 保留归属基金大类且支持当前市场的池及其祖先
     *
     * 执行顺序：
     * 1. 仅保留归属基金大类且支持当前市场的启用池，并补齐其祖先节点
     *
     * @param pools 待筛选的投资池列表
     * @param marketCode 当前基金所属市场编码
     * @return 归属基金大类且支持当前市场的投资池列表
     */
    private List<InvestmentPoolBo> retainFundPoolsAndAncestors(List<InvestmentPoolBo> pools, String marketCode) {
        Map<Long, InvestmentPoolBo> poolMap = pools.stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> retained = new HashSet<>();
        String marketToken = "\"" + marketCode + "\"";
        // 仅保留归属基金大类且支持当前市场的启用池，并补齐其祖先节点
        for (InvestmentPoolBo pool : pools) {
            if (!ENABLED.equals(pool.getStatus())
                    || !PoolCategory.FUND.getCode().equals(pool.getPoolCategory())
                    || pool.getMarketCodes() == null || !pool.getMarketCodes().contains(marketToken)) {
                continue;
            }
            InvestmentPoolBo current = pool;
            while (current != null && retained.add(current.getId())) {
                current = poolMap.get(current.getParentId());
            }
        }
        return pools.stream().filter(pool -> retained.contains(pool.getId())).collect(Collectors.toList());
    }

    /**
     * 按主档主键顺序取得整批基金锁，并保持代码大小写与数据库匹配口径一致
     *
     * 执行顺序：
     * 1. 通过主档行锁串行处理业务变更，并清除锁前的 MyBatis 查询缓存
     *
     * @param fundCodes 本次写入涉及的基金代码
     * @return 以代码索引的已锁定当前基金主档
     */
    private Map<String, FundInfoBo> lockFundList(List<String> fundCodes) {
        Set<String> distinctCodes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String fundCode : fundCodes) {
            if (fundCode == null || fundCode.trim().isEmpty()) {
                throw new BizException("基金代码不能为空");
            }
            distinctCodes.add(fundCode.trim());
        }
        // 通过主档行锁串行处理业务变更，并清除锁前的 MyBatis 查询缓存
        List<FundInfoBo> funds = fundPoolAdjustMapper.queryFundListForUpdate(new ArrayList<>(distinctCodes));
        Map<String, FundInfoBo> lockedFunds = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (FundInfoBo fund : funds) {
            if (lockedFunds.put(fund.getFundCode(), fund) != null) {
                throw new BizException("基金主档代码存在重复，请先处理数据，基金代码：" + fund.getFundCode());
            }
        }
        return lockedFunds;
    }

    /**
     * 使用已锁定的当前主档校验基金可调整状态
     *
     * 执行顺序：
     * 1. 基金不存在或已删除时终止处理
     * 2. 已终止或退市基金不能发起调库时终止处理
     *
     * @param fundCode 待提交或终审的基金代码
     * @param masters 已批量读取或锁定的基金主档
     * @param requireActive 是否按普通调库要求校验主档状态
     * @return 可继续调库的当前基金主档
     */
    private FundInfoBo requireLoadedFund(String fundCode, Map<String, FundInfoBo> masters, boolean requireActive) {
        FundInfoBo fund = masters.get(fundCode.trim());
        if (fund == null) {
            throw new BizException("基金不存在或已删除");
        }
        // 临时基金占位记录即使在非强活跃校验下也不允许退市状态继续发起调库
        if ("D".equals(fund.getSecurityStatus()) && (requireActive || isTemporaryFundMaster(fund))) {
            throw new BizException("已终止或退市基金不能发起调库");
        }
        return fund;
    }

    /**
     * 判断基金主档是否为临时代码占位记录（优先识别 security_source，兼容旧口径 source_system）
     *
     * 执行顺序：
     * 1. 检查基金主档不为空，且 securitySource 或 sourceSystem 为 temporary
     *
     * @param fund 基金主档
     * @return true=临时代码占位基金，false=非临时占位基金
     */
    private boolean isTemporaryFundMaster(FundInfoBo fund) {
        return fund != null && ("temporary".equals(fund.getSecuritySource())
                || "temporary".equals(fund.getSourceSystem()));
    }

    /**
     * 根据本次单笔调库锁定的基金主档构建基金信息快照
     *
     * 执行顺序：
     * 1. 复制基金主档字段至快照实体
     * 2. 回填调库日志 ID、提交人、提交时间与有效删除标记
     *
     * @param fund 本次锁定的基金主档
     * @param adjustLogId 关联基金调库日志 ID
     * @param submitterId 提交人 ID
     * @param submitTime 提交时间
     * @return 待落库的基金信息快照
     */
    static AdjustFundSnapshotBo buildAdjustFundSnapshot(FundInfoBo fund, Long adjustLogId,
                                                        String submitterId, Date submitTime) {
        AdjustFundSnapshotBo snapshot = new AdjustFundSnapshotBo();
        if (fund != null) {
            BeanUtils.copyProperties(fund, snapshot);
        }
        snapshot.setId(null);
        snapshot.setAdjustLogId(adjustLogId);
        snapshot.setSubmitterId(submitterId);
        snapshot.setSubmitTime(submitTime);
        snapshot.setIsDeleted(0);
        return snapshot;
    }

    /**
     * 读取并校验基金
     *
     * 执行顺序：
     * 1. 检查基金代码不能为空
     * 2. 按代码查询基金
     * 3. 基金不存在或已删除时终止处理
     * 4. 已终止或退市基金不能发起调库时终止处理
     *
     * @param fundCode 基金代码
     * @param requireActive 是否要求基金仍可发起调库
     * @return 校验通过的基金主档
     */
    private FundInfoBo requireFund(String fundCode, boolean requireActive) {
        if (fundCode == null || fundCode.trim().isEmpty()) {
            throw new BizException("基金代码不能为空");
        }
        FundInfoBo fund = fundPoolAdjustMapper.queryFundByCode(fundCode.trim());
        if (fund == null) {
            throw new BizException("基金不存在或已删除");
        }
        if (requireActive && "D".equals(fund.getSecurityStatus())) {
            throw new BizException("已终止或退市基金不能发起调库");
        }
        return fund;
    }

    /**
     * 读取投资池
     *
     * 执行顺序：
     * 1. 投资池不存在或已删除时终止处理
     *
     * @param poolMap 当前投资池映射
     * @param poolId 目标投资池 ID
     * @return 投资池信息
     */
    private InvestmentPoolBo requirePool(Map<Long, InvestmentPoolBo> poolMap, Long poolId) {
        InvestmentPoolBo pool = poolMap.get(poolId);
        if (pool == null) {
            throw new BizException("投资池不存在或已删除");
        }
        return pool;
    }

    /**
     * 解析数字用户 ID
     *
     * 执行顺序：
     * 1. 检查当前用户 ID 不能为空
     *
     * @param userId 当前用户 ID 字符串
     * @return 解析后的用户 ID
     */
    private Long parseUserId(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            throw new BizException("当前用户 ID 不能为空");
        }
        try {
            return Long.valueOf(userId.trim());
        } catch (NumberFormatException e) {
            throw new BizException("当前用户 ID 不合法");
        }
    }

    /**
     * 生成基金调库批次号
     *
     * 执行顺序：
     * 1. 取当前时间和 UUID 的前 8 位大写字符，拼成以 FUND 开头的批次号
     *
     * @return 基金调库批次号
     */
    private String generateBatchNo() {
        String time = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
        return "FUND-" + time + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    /**
     * 获取非空分组标识
     *
     * 执行顺序：
     * 1. 检查调库分组标识不能为空
     *
     * @param item 当前调整项
     * @return 非空分组标识
     */
    private String requireGroupKey(FundPoolAdjustSubmitReq.AdjustItem item) {
        if (item.getAdjustGroupKey() == null || item.getAdjustGroupKey().trim().isEmpty()) {
            throw new BizException("调库分组标识不能为空");
        }
        return item.getAdjustGroupKey().trim();
    }

    /**
     * 生成池及方向唯一键
     *
     * 执行顺序：
     * 1. 用竖线连接池 ID 和调库方向，供同一池同一方向去重
     *
     * @param poolId 目标投资池 ID
     * @param adjustMode 调入或调出方向
     * @return 池及调整方向的组合键
     */
    private String itemKey(Long poolId, String adjustMode) {
        return String.valueOf(poolId) + "|" + adjustMode;
    }

    /**
     * 按调整项来源解析调整类型
     *
     * 执行顺序：
     * 1. 联动和互斥项使用各自的调整类型
     * 2. 主项使用请求调整类型，未填写时按手工调整处理
     *
     * @param requested 请求中填写的调整类型
     * @param itemTag 手工、联动或互斥来源
     * @return 基金调库调整类型
     */
    private String resolveAdjustType(String requested, String itemTag) {
        if (ITEM_LINKAGE.equals(itemTag)) {
            return "联动调整";
        }
        if (ITEM_MUTEX.equals(itemTag)) {
            return "互斥调整";
        }
        return requested == null || requested.trim().isEmpty() ? "手工调整" : requested.trim();
    }

    /**
     * 保存已通过复核的基金调库提交数据
     *
     * 在写入前保留当前基金主档和投资池配置，以及各来源组手工主项所用的流程快照
     */
    private static class PreparedSubmit {

        /** 来源分组的申请字段与明细 */
        private final FundPoolAdjustSubmitReq req;

        /** 当前基金主档 */
        private final FundInfoBo fund;

        /** 当前投资池映射 */
        private final Map<Long, InvestmentPoolBo> poolMap;

        /** 来源组手工主项 */
        private final Map<String, FundPoolAdjustSubmitReq.AdjustItem> manualByGroup;

        /** 来源组已发布流程快照 */
        private final Map<String, FlowSnapshot> snapshotByGroup;

        /**
         * 保存已复核的主档、目标池与一般流程快照
         *
         * 执行顺序：
         * 1. 保存来源分组申请、基金主档、池配置，以及各组的手工主项和一般流程快照
         *
         * @param req 来源分组申请
         * @param fund 当前基金主档
         * @param poolMap 当前投资池映射
         * @param manualByGroup 各来源组的手工主项
         * @param snapshotByGroup 各来源组的一般流程快照
         */
        PreparedSubmit(FundPoolAdjustSubmitReq req, FundInfoBo fund, Map<Long, InvestmentPoolBo> poolMap,
                       Map<String, FundPoolAdjustSubmitReq.AdjustItem> manualByGroup,
                       Map<String, FlowSnapshot> snapshotByGroup) {
            this.req = req;
            this.fund = fund;
            this.poolMap = poolMap;
            this.manualByGroup = manualByGroup;
            this.snapshotByGroup = snapshotByGroup;
        }
    }

    /**
     * 保存基金调库发起审批所用的已发布流程快照
     *
     * 将流程定义、审批图和处理人配置一起保存，并记录当前基金的 O32 人工审批要求
     */
    private static class FlowSnapshot {

        /** 流程定义 */
        private final FlowDefinitionBo definition;

        /** 流程节点 */
        private final List<FlowNodeBo> nodes;

        /** 流程连线 */
        private final List<FlowEdgeBo> edges;

        /** 审批配置 */
        private final Map<Long, NodeApprovalConfigBo> configMap;

        /** 审批处理人 */
        private final Map<Long, List<NodeApprovalHandlerBo>> handlerMap;

        /** 当前基金到达 O32 节点时是否需要人工审批 */
        private boolean manualO32;

        /**
         * 保存流程定义、节点、连线及审批配置快照
         *
         * 执行顺序：
         * 1. 记录基金调库的流程定义、节点、连线和审批索引
         *
         * @param definition 流程定义
         * @param nodes 流程节点
         * @param edges 流程连线
         * @param configMap 节点审批配置映射
         * @param handlerMap 节点审批处理人映射
         */
        FlowSnapshot(FlowDefinitionBo definition, List<FlowNodeBo> nodes, List<FlowEdgeBo> edges,
                     Map<Long, NodeApprovalConfigBo> configMap,
                     Map<Long, List<NodeApprovalHandlerBo>> handlerMap) {
            this.definition = definition;
            this.nodes = nodes;
            this.edges = edges;
            this.configMap = configMap;
            this.handlerMap = handlerMap;
        }
    }

    /**
     * 保存基金调库申请的候选审批处理人
     *
     * 按用户 ID 与姓名记录从节点配置解析出的人员，供创建初始审批步骤使用
     */
    private static class HandlerTarget {

        /** 人员 ID */
        private final String id;

        /** 人员姓名 */
        private final String name;

        /**
         * 保存审批处理人的 ID 和姓名
         *
         * 执行顺序：
         * 1. 记录审批处理人的 ID 和姓名
         *
         * @param id 处理人 ID
         * @param name 处理人姓名
         */
        HandlerTarget(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}
