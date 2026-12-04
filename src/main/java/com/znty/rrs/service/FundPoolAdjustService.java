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
import com.znty.rrs.common.enums.ProcessAction;
import com.znty.rrs.common.enums.RelationType;
import com.znty.rrs.common.enums.StepStatus;
import com.znty.rrs.common.util.AssetExcelAdjustRules;
import com.znty.rrs.common.util.AssetExcelFlowOptionHelper;
import com.znty.rrs.entity.excelimport.AssetExcelCheckData;
import com.znty.rrs.entity.excelimport.AssetExcelClearReq;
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
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
     * 2. 查询只读详情和产品类型名称
     *
     * @param req 需携带基金代码的查询条件
     * @return 基金只读基础信息
     */
    public FundInfoDto queryFundDetail(FundPoolAdjustReq req) {
        String fundCode = req.getFundCode();
        if (fundCode == null || fundCode.trim().isEmpty()) {
            throw new BizException("基金代码不能为空");
        }
        FundInfoDto dto = fundPoolAdjustMapper.queryFundDetailByCode(fundCode.trim());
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
        if (!ADMIN_USER_ID.equals(req.getCurrentUserId())) {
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
        // 2. 使用已锁定的当前主档复核基金状态
        // 同批日志以实际发起流程的主项识别 Excel 来源
        boolean excelImport = logs.stream().anyMatch(log -> AssetExcelAdjustRules.isExcelType(log.getAdjustType()));
        FundInfoBo fund = requireLoadedFund(firstLog.getFundCode(), lockedFunds, !excelImport);
        Map<Long, InvestmentPoolBo> poolMap = investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> currentPoolIds = new HashSet<>(fundPoolAdjustMapper.queryFundCurrentPoolIdList(fund.getFundCode()));
        List<PoolRelationBo> relations = excelImport ? Collections.emptyList() : fundPoolAdjustMapper.queryAllPoolRelationList();
        for (FundAdjustLogBo log : logs) {
            if (log == null || !fund.getFundCode().equals(log.getFundCode())) {
                throw new BizException("基金调库批次包含无效记录");
            }
            // 确认本条调库记录的目标投资池仍然存在
            InvestmentPoolBo pool = requirePool(poolMap, log.getTargetPoolId());
            // 按当前池状态复核本条调整规则，并排除正在审批的批次
            List<String> failures = excelImport
                    ? AssetExcelAdjustRules.validateState("基金", log.getAdjustMode(), currentPoolIds.contains(pool.getId()),
                            () -> fundPoolAdjustMapper.queryFundHasPendingProcess(fund.getFundCode(), pool.getId(), log.getAdjustBatchNo()))
                    : validatePoolAdjust(fund, pool, log.getAdjustMode(), currentPoolIds, relations,
                            log.getAdjustBatchNo(), false, null);
            if (!failures.isEmpty()) {
                throw new BizException(pool.getPoolName() + "：" + String.join("；", failures));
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
     * 使用本次已读取的数据执行基金调库规则
     *
     * 执行顺序：
     * 1. 加载主档、在池状态和池关系
     * 2. 按手工目标展开校验与配套项
     *
     * @param req 调库校验请求
     * @param masters Excel 批次已读取的主档，单笔时为空
     * @param excel Excel 批次的共用校验数据，单笔时为空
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
        if (excelImport && excel == null && "D".equals(fund.getSecurityStatus()) && "temporary".equals(fund.getSourceSystem())) {
            throw new BizException("已终止或退市基金不能发起调库");
        }
        Map<Long, InvestmentPoolBo> poolMap = excel == null ? investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool)) : excel.pools;
        Set<Long> currentPoolIds = excel == null ? new HashSet<>(fundPoolAdjustMapper.queryFundCurrentPoolIdList(fund.getFundCode()))
                : excel.currentPools(fund.getFundCode());
        List<PoolRelationBo> relations = excel == null ? fundPoolAdjustMapper.queryAllPoolRelationList() : excel.relations;
        LinkedHashMap<String, FundAdjustCheckDto.CheckResultItem> resultMap = new LinkedHashMap<>();
        int groupIndex = 1;
        // 2. 按来源展开基金主项和配套项
        for (FundAdjustCheckReq.CheckItem item : req.getItems()) {
            String groupKey = "fund-group-" + groupIndex++;
            // 校验并记录手工选择的目标池调整项
            addCheckResult(resultMap, fund, item.getTargetPoolId(), item.getAdjustMode(), ITEM_MANUAL,
                    groupKey, poolMap, currentPoolIds, relations, excel, excelImport);
            // 根据目标池关系补充联动和互斥调整项
            expandRelationItems(resultMap, fund, item, groupKey, poolMap, currentPoolIds, relations, excel, excelImport);
        }
        FundAdjustCheckDto dto = new FundAdjustCheckDto();
        dto.setItems(new ArrayList<>(resultMap.values()));
        return dto;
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
        // 查询当前导入用户的调整权限，管理员沿用单笔申请的权限口径
        Set<Long> adjustablePoolIds = excel != null ? excel.adjustablePools
                : ADMIN_USER_ID.equals(adjusterId)
                // 查询用户直接或通过角色拥有调整权限的池，再解析数字用户 ID
                ? poolMap.keySet() : queryAdjustablePoolIds(parseUserId(adjusterId));
        // 2. 核对调整权限和主项报告要求
        for (FundAdjustCheckDto.CheckResultItem result : dto.getItems()) {
            List<String> failures = new ArrayList<>(result.getFailReasons());
            InvestmentPoolBo pool = poolMap.get(result.getTargetPoolId());
            if (pool != null && !adjustablePoolIds.contains(pool.getId())) {
                failures.add("当前用户没有投资池调整权限：" + pool.getPoolName());
            }
            if (pool != null && ITEM_MANUAL.equals(result.getItemTag())) {
                FundPoolAdjustSubmitReq.AdjustItem reportItem = new FundPoolAdjustSubmitReq.AdjustItem();
                reportItem.setItemTag(ITEM_MANUAL);
                reportItem.setAdjustMode(result.getAdjustMode());
                try {
                    // 用无附件的主项复核报告要求，关系项维持单笔申请的报告规则
                    validateReportRestriction(reportItem, pool);
                } catch (BizException exception) {
                    failures.add(exception.getMessage() + "；Excel 导入暂不支持报告附件，请通过基金池单笔调库提交");
                }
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
        AdjustCheckDto.FlowOption configured = AssetExcelFlowOptionHelper.resolveConfiguredBatchFlow(pool, mode, flowMapper);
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
        // 管理员可调整所有池，其他用户读取本人及角色拥有的调整权限
        Set<Long> adjustable = ADMIN_USER_ID.equals(userId)
                ? pools.keySet() : queryAdjustablePoolIds(parseUserId(userId));
        return new AssetExcelCheckData(pools, fundPoolAdjustMapper.queryAllPoolRelationList(), adjustable);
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
        Map<String, AssetExcelCheckData> excelByUser = new HashMap<>();
        if (!requireCompleteRelations) {
            // 2. Excel 申请按操作人批量读取当前状态和近期申请
            Map<String, Set<String>> codesByUser = requests.stream().collect(Collectors.groupingBy(
                    FundPoolAdjustSubmitReq::getAdjusterId, Collectors.mapping(FundPoolAdjustSubmitReq::getFundCode, Collectors.toSet())));
            Date recentSince = new Date(System.currentTimeMillis() - 30000L);
            for (Map.Entry<String, Set<String>> entry : codesByUser.entrySet()) {
                AssetExcelCheckData excel = loadExcelCheckData(entry.getKey());
                loadExcelStates(excel, entry.getValue(), entry.getKey(), recentSince);
                excelByUser.put(entry.getKey(), excel);
            }
        }
        // 3. 逐组复核，全部通过后才开始写申请
        List<PreparedSubmit> preparedRequests = new ArrayList<>();
        for (FundPoolAdjustSubmitReq req : requests) {
            if (requireCompleteRelations) {
                // 在主档锁内重新展开关系，拒绝遗漏、增补或伪造的关系明细
                validateBatchRelationItems(req, requireLoadedFund(req.getFundCode(), lockedFunds, true));
            }
            // 先复核全部分组，防止本批新写入待办影响后续分组的校验
            preparedRequests.add(prepareSubmit(req, lockedFunds, excelByUser.get(req.getAdjusterId())));
        }
        if (!requireCompleteRelations) {
            // 4. 批量写入已复核的基金申请和初始审批步骤
            return saveExcelPrepared(preparedRequests, false);
        }
        List<FundAdjustSubmitDto> results = new ArrayList<>();
        for (PreparedSubmit prepared : preparedRequests) {
            // 复用单笔基金申请的日志、流程快照及初始步骤写入
            results.add(submitPrepared(prepared, submissionFiles));
        }
        return results;
    }

    /**
     * 批量页面按当前关系重新展开主项，核对分组、池、方向及来源标签
     *
     * 执行顺序：
     * 1. 查询投资池列表
     * 2. 查询基金当前投资池 ID列表
     * 3. 查询全部投资池关系列表
     * 4. 逐项生成单条校验结果
     *
     * @param req 基金调库申请及调整明细
     * @param fund 当前基金主档
     */
    private void validateBatchRelationItems(FundPoolAdjustSubmitReq req, FundInfoBo fund) {
        Map<Long, InvestmentPoolBo> poolMap = investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> currentPoolIds = new HashSet<>(fundPoolAdjustMapper.queryFundCurrentPoolIdList(fund.getFundCode()));
        List<PoolRelationBo> relations = fundPoolAdjustMapper.queryAllPoolRelationList();
        LinkedHashMap<String, FundAdjustCheckDto.CheckResultItem> expected = new LinkedHashMap<>();
        int manualCount = 0;
        Set<String> actualKeys = new HashSet<>();
        for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            if (item == null || item.getTargetPoolId() == null) {
                throw new BizException("基金调库明细的目标池不能为空：" + fund.getFundCode());
            }
            // 取得完整分组标识，避免关系项跨组或缺少来源标签
            String groupKey = requireGroupKey(item);
            String actualKey = groupKey + "|" + item.getTargetPoolId() + "|"
                    + item.getAdjustMode() + "|" + item.getItemTag();
            if (!actualKeys.add(actualKey)) {
                throw new BizException("基金批量调库存在重复明细：" + fund.getFundCode());
            }
            if (ITEM_MANUAL.equals(item.getItemTag())) {
                manualCount++;
                // 按最新目标池和基金所在池重新生成主项
                addCheckResult(expected, fund, item.getTargetPoolId(), item.getAdjustMode(), ITEM_MANUAL,
                        groupKey, poolMap, currentPoolIds, relations, null, false);
                FundAdjustCheckReq.CheckItem manual = new FundAdjustCheckReq.CheckItem();
                manual.setTargetPoolId(item.getTargetPoolId());
                manual.setAdjustMode(item.getAdjustMode());
                // 关系项包含相反方向互斥调整，不按主项方向截断
                expandRelationItems(expected, fund, manual, groupKey, poolMap, currentPoolIds, relations, null, false);
            }
        }
        if (manualCount != 1) {
            throw new BizException("基金批量每组必须包含一条手工调整项：" + fund.getFundCode());
        }
        Set<String> expectedKeys = new HashSet<>();
        for (FundAdjustCheckDto.CheckResultItem item : expected.values()) {
            expectedKeys.add(item.getAdjustGroupKey() + "|" + item.getTargetPoolId() + "|"
                    + item.getAdjustMode() + "|" + item.getItemTag());
        }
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
        // 3. 完成全部基金、权限、目标池、报告及流程复核并固定写入上下文
        PreparedSubmit prepared = prepareSubmit(req, lockedFunds, null);
        // 4. 将已通过复核的单笔申请写入基金专属运行表
        return submitPrepared(prepared, submissionFiles);
    }

    /**
     * 复核基金申请并固定主档、投资池与审批流程快照，不写运行表
     *
     * 执行顺序：
     * 1. 核对申请参数和主档状态
     * 2. 读取本轮池配置、在池状态与池关系，复核实际提交项
     * 3. 按同组主项流程构建已发布流程快照，单独提交配套项时使用原主项流程
     *
     * @param req 待提交基金申请
     * @param lockedFunds 按主档主键顺序取得锁后的当前基金信息
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     * @return 全部复核通过的提交上下文
     */
    private PreparedSubmit prepareSubmit(FundPoolAdjustSubmitReq req, Map<String, FundInfoBo> lockedFunds,
                                         AssetExcelCheckData excel) {
        // 1. 核对来源和申请参数，只有 Excel 入口能写入 Excel 主项类型
        validateSubmitRequest(req);
        if (excel == null && (AssetExcelAdjustRules.isExcelType(req.getAdjustType())
                || AssetExcelClearService.CLEAR_TYPE.equals(req.getAdjustType()))) {
            throw new BizException("Excel 调整类型只能由 Excel 导入发起");
        }
        // 复核基金当前主档状态
        FundInfoBo fund = requireLoadedFund(req.getFundCode(), lockedFunds, excel == null);
        // 2. 使用本轮的池配置和状态，复核实际提交项
        Map<Long, InvestmentPoolBo> poolMap = excel != null ? excel.pools : investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> currentPoolIds = excel != null ? excel.currentPools(fund.getFundCode())
                : new HashSet<>(fundPoolAdjustMapper.queryFundCurrentPoolIdList(fund.getFundCode()));
        List<PoolRelationBo> relations = excel != null ? excel.relations : fundPoolAdjustMapper.queryAllPoolRelationList();
        // 用最新业务数据复核实际提交项
        validateSubmitItems(req, fund, poolMap, currentPoolIds, relations, excel);

        // 3. 确认各来源组使用的主项及审批流程
        Map<String, FundPoolAdjustSubmitReq.AdjustItem> manualByGroup = new HashMap<>();
        for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            if (ITEM_MANUAL.equals(item.getItemTag())) {
                // 校验手工调整项的分组标识并建立分组索引
                manualByGroup.put(requireGroupKey(item), item);
            }
        }
        FundPoolAdjustSubmitReq.AdjustItem sourcePrimary = req.getExcelSourcePrimary();
        if (excel != null && sourcePrimary != null) {
            // 读取提供默认流程的来源主项目标池
            InvestmentPoolBo sourcePool = requirePool(poolMap, sourcePrimary.getTargetPoolId());
            // 核对来源池的默认审批流程仍可用
            validateExcelFlow(sourcePrimary, sourcePool, fund.getFundCode(), excel);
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
                FlowSnapshot snapshot = buildFlowSnapshot(manual.getFlowId(), fund.getFundCode(), excel,
                        excel != null && AssetExcelFlowOptionHelper.isBatchFlow(manual.getFlowType()));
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
            // 将上传及来源附件绑定到当前调库日志
            bindAttachments(log.getId(), item, submissionFiles, req.getAdjusterId());
            if (ITEM_MANUAL.equals(item.getItemTag())) {
                // 为手工调整项创建流程起始和待审批步骤
                createInitialSteps(log.getId(), batchNo, snapshot, req.getAdjusterId(), req.getAdjusterName(), fundPoolAdjustMapper::addAdjustStep);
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
     * @param clear 操作人及清空参数
     * @param members 按基金代码归集的当前在池成员
     * @param allowedPools 同时具备导入和调整权限的池
     * @return 直通生效的调库日志 ID
     */
    List<Long> clearExcelPools(AssetExcelClearReq clear, Map<String, Set<Long>> members, Set<Long> allowedPools) {
        if (members.isEmpty()) {
            return Collections.emptyList();
        }
        // 1. 按主键顺序锁定主档并集中读取在池、在途和池配置
        Set<String> codes = members.keySet();
        Map<String, FundInfoBo> lockedFunds = lockFundList(new ArrayList<>(codes));
        String userId = clear.getCurrentUserId().trim();
        AssetExcelCheckData excel = loadExcelCheckData(userId);
        loadExcelStates(excel, codes, null, null);
        // 2. 读取专用已发布流程，后续各组共享快照
        FlowDefinitionBo flow = flowMapper.queryActiveFlowByKey("fund:no-approval");
        if (flow == null) {
            throw new BizException("基金清空直通流程未发布，请检查流程定义");
        }
        FlowSnapshot snapshot = buildFlowSnapshot(flow.getId(), codes.iterator().next(), excel, true);
        if (snapshot == null || snapshot.configMap.values().stream()
                .anyMatch(config -> ApprovalStrategy.O32.getCode().equals(config.getApprovalStrategy()))) {
            throw new BizException("基金清空直通流程配置无效");
        }
        // 3. 对所有清空主项以及展开的联动、互斥项执行严格校验
        List<PreparedSubmit> prepared = new ArrayList<>();
        for (Map.Entry<String, Set<Long>> entry : members.entrySet()) {
            // 清空必须使用仍可正常调库的主档
            FundInfoBo fund = requireLoadedFund(entry.getKey(), lockedFunds, true);
            Set<Long> current = excel.currentPools(fund.getFundCode());
            Map<Long, AssetExcelClearService.Target> targets = AssetExcelClearService.expandTargets(
                    entry.getValue(), current, excel.relations);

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
                if (AdjustMode.IN.getCode().equals(target.mode) && clear.getPoolIds().contains(poolId)) {
                    throw new BizException("出库互斥会向本次准备清空的投资池调入，目标池 ID：" + poolId);
                }
                // 从已读取的池配置核对真实目标池及权限
                InvestmentPoolBo pool = requirePool(excel.pools, poolId);
                if (!allowedPools.contains(poolId)) {
                    throw new BizException("没有投资池清空或配套调整权限：" + pool.getPoolName());
                }
                // 独立清空使用严格规则，目标池的一般流程不参与本入口
                List<String> failures = validatePoolAdjust(fund, pool, target.mode, current, excel.relations, null, false, excel);
                if (!failures.isEmpty()) {
                    throw new BizException("清空目标池失败，" + pool.getPoolName() + " / " + entry.getKey()
                            + "：" + String.join("；", failures));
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
                // 清空不收报告附件，主项有报告要求时整批拦截
                validateReportRestriction(item, pool);
                items.add(item);
                if (ITEM_MANUAL.equals(target.tag)) {
                    mains.put(group, item);
                    snapshots.put(group, snapshot);
                }
            }
            req.setItems(items);
            // 核对基金评分、投资类型和风管审批字段
            validateSubmitRequest(req);
            prepared.add(new PreparedSubmit(req, fund, excel.pools, mains, snapshots));
        }
        // 4. 仅在全部流程均可直通后一次写日志、步骤和池状态
        return saveExcelPrepared(prepared, true).stream().flatMap(result -> result.getAdjustLogIds().stream())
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
     * @return 与来源组顺序一致的提交结果
     */
    private List<FundAdjustSubmitDto> saveExcelPrepared(List<PreparedSubmit> requests, boolean requireDirect) {
        List<List<FundAdjustLogBo>> logsByRequest = new ArrayList<>();
        List<FundAdjustLogBo> logs = new ArrayList<>();
        List<FundAdjustStepBo> steps = new ArrayList<>();
        Map<String, FundAdjustLogBo> mainByBatch = new HashMap<>();
        Set<String> directBatches = new HashSet<>();
        // 1. 按来源组生成日志和审批步骤
        for (PreparedSubmit prepared : requests) {
            FundPoolAdjustSubmitReq req = prepared.req;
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
                            req.getAdjusterId(), req.getAdjusterName(), steps::add);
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
        directLogs.forEach(log -> log.setAuditStatus(AuditStatus.APPROVED.getCode()));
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
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     */
    private void validateSubmitItems(FundPoolAdjustSubmitReq req, FundInfoBo fund,
                                     Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                     List<PoolRelationBo> relations, AssetExcelCheckData excel) {
        // 非管理员需解析用户 ID 并查询可调整的投资池
        Set<Long> adjustablePoolIds = excel != null ? excel.adjustablePools
                : ADMIN_USER_ID.equals(req.getAdjusterId())
                // 管理员使用全部投资池，其他用户先解析 ID，再查询本人和角色获准调整的池
                ? poolMap.keySet() : queryAdjustablePoolIds(parseUserId(req.getAdjusterId()));
        Set<String> keys = new HashSet<>();
        for (FundPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            // 确认提交明细的目标投资池仍然存在
            InvestmentPoolBo pool = requirePool(poolMap, item.getTargetPoolId());
            if (!adjustablePoolIds.contains(pool.getId())) {
                throw new BizException("当前用户没有投资池调整权限：" + pool.getPoolName());
            }
            // 按最新池状态和关系配置复核当前调整项
            List<String> failures = excel == null
                    ? validatePoolAdjust(fund, pool, item.getAdjustMode(), currentPoolIds, relations, null, true, null)
                    : AssetExcelAdjustRules.validateState("基金", item.getAdjustMode(), currentPoolIds.contains(pool.getId()),
                            () -> excel.hasPending(fund.getFundCode(), pool.getId()));
            if (!failures.isEmpty()) {
                throw new BizException(pool.getPoolName() + "：" + String.join("；", failures));
            }
            // 生成目标池与调整方向的唯一键以检查重复明细
            String itemKey = itemKey(item.getTargetPoolId(), item.getAdjustMode());
            if (!keys.add(itemKey)) {
                throw new BizException("提交明细存在重复投资池及方向：" + pool.getPoolName());
            }
            // 阻止当前用户短时间内对同一基金和目标池重复提交
            if (excel == null ? fundPoolAdjustMapper.queryRecentDuplicate(fund.getFundCode(), pool.getId(),
                    item.getAdjustMode(), req.getAdjusterId())
                    : excel.hasRecent(fund.getFundCode(), pool.getId(), item.getAdjustMode())) {
                throw new BizException("请勿在短时间内重复提交基金调库申请：" + pool.getPoolName());
            }
            FundPoolAdjustSubmitReq.AdjustItem manual = ITEM_MANUAL.equals(item.getItemTag()) ? item : null;
            if (manual != null) {
                if (excel == null) {
                    // 普通调库仍使用目标池配置的一般流程
                    validateNormalFlow(manual, pool, fund.getFundCode(), null);
                } else {
                    // Excel 提交时复核所选一般或批量流程仍可用
                    validateExcelFlow(manual, pool, fund.getFundCode(), excel);
                }
            }
            // 只勾选配套项时，首条实际发起流程的项目按主项核对报告要求
            FundPoolAdjustSubmitReq.AdjustItem reportItem = item;
            if (excel != null && req.getExcelSourcePrimary() != null && item == req.getItems().get(0)) {
                reportItem = new FundPoolAdjustSubmitReq.AdjustItem();
                reportItem.setItemTag(ITEM_MANUAL);
                reportItem.setAdjustMode(item.getAdjustMode());
            }
            // 根据本条实际提交角色核对目标池报告要求
            validateReportRestriction(reportItem, pool);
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
     * 校验投资池报告限制
     *
     * 执行顺序：
     * 1. 手工调整项按调入或调出方向读取报告限制，没有报告限制时直接通过
     * 2. 需要报告时，检查已上传报告或已选择报告库附件
     * 3. 要求内部报告时校验内部库来源，其他报告限制下检查已选择的报告库附件是否有效
     *
     * @param item 待提交调整项及其报告附件
     * @param pool 目标投资池的报告限制配置
     */
    private void validateReportRestriction(FundPoolAdjustSubmitReq.AdjustItem item, InvestmentPoolBo pool) {
        // 1. 手工调整项按调入或调出方向读取报告限制，没有报告限制时直接通过
        if (!ITEM_MANUAL.equals(item.getItemTag())) {
            return;
        }
        String restriction = AdjustMode.IN.getCode().equals(item.getAdjustMode())
                ? pool.getInReportRestriction() : pool.getOutReportRestriction();
        if (restriction == null || "none".equals(restriction)) {
            return;
        }
        // 2. 需要报告时，检查已上传报告或已选择报告库附件
        boolean hasManual = item.getReportFileIndexes() != null && !item.getReportFileIndexes().isEmpty();
        boolean hasSource = item.getReportSourceAttachmentIds() != null
                && !item.getReportSourceAttachmentIds().isEmpty();
        if (!hasManual && !hasSource) {
            throw new BizException("投资池要求提交基金报告：" + pool.getPoolName());
        }
        // 3. 要求内部报告时校验内部库来源，其他报告限制下检查已选择的报告库附件是否有效
        if ("internal".equals(restriction)) {
            if (!hasSource) {
                throw new BizException("投资池要求选择有效的内部基金报告：" + pool.getPoolName());
            }
            sysAttachmentService.validateCreditReportSources(item.getReportSourceAttachmentIds(), true);
        } else if (hasSource) {
            sysAttachmentService.validateCreditReportSources(item.getReportSourceAttachmentIds(), false);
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
     * @param relations 当前投资池关系配置
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     */
    private void addCheckResult(Map<String, FundAdjustCheckDto.CheckResultItem> resultMap, FundInfoBo fund,
                                Long poolId, String adjustMode, String itemTag, String groupKey,
                                Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                List<PoolRelationBo> relations, AssetExcelCheckData excel, boolean excelImport) {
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
                : validatePoolAdjust(fund, pool, adjustMode, currentPoolIds, relations, null, !excelImport, excel);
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
     * 展开联动与互斥关系
     *
     * 执行顺序：
     * 1. 逐项生成单条校验结果
     *
     * @param resultMap 已生成的调整项校验结果
     * @param fund 当前基金主档
     * @param manual 手工选择的调整项
     * @param groupKey 手工调整项的分组标识
     * @param poolMap 当前投资池映射
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     * @param excelImport 是否由 Excel 入口单独匹配审批流程
     */
    private void expandRelationItems(Map<String, FundAdjustCheckDto.CheckResultItem> resultMap, FundInfoBo fund,
                                     FundAdjustCheckReq.CheckItem manual, String groupKey,
                                     Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                     List<PoolRelationBo> relations, AssetExcelCheckData excel, boolean excelImport) {
        for (PoolRelationBo relation : relations) {
            if (!manual.getTargetPoolId().equals(relation.getPoolId())) {
                continue;
            }
            if (AdjustMode.IN.getCode().equals(manual.getAdjustMode())) {
                if (RelationType.IN_LINKED.getCode().equals(relation.getRelationType())) {
                    // 为调入联动池补充同方向调整项
                    addCheckResult(resultMap, fund, relation.getRelationPoolId(), AdjustMode.IN.getCode(),
                            ITEM_LINKAGE, groupKey, poolMap, currentPoolIds, relations, excel, excelImport);
                } else if (RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())
                        && currentPoolIds.contains(relation.getRelationPoolId())) {
                    // 为已入池的调入互斥池补充调出项
                    addCheckResult(resultMap, fund, relation.getRelationPoolId(), AdjustMode.OUT.getCode(),
                            ITEM_MUTEX, groupKey, poolMap, currentPoolIds, relations, excel, excelImport);
                }
            } else if (AdjustMode.OUT.getCode().equals(manual.getAdjustMode())) {
                if (RelationType.OUT_LINKED.getCode().equals(relation.getRelationType())) {
                    // 为调出联动池补充同方向调整项
                    addCheckResult(resultMap, fund, relation.getRelationPoolId(), AdjustMode.OUT.getCode(),
                            ITEM_LINKAGE, groupKey, poolMap, currentPoolIds, relations, excel, excelImport);
                } else if (RelationType.OUT_MUTEX.getCode().equals(relation.getRelationType())
                        && !currentPoolIds.contains(relation.getRelationPoolId())) {
                    // 为尚未入池的调出互斥池补充调入项
                    addCheckResult(resultMap, fund, relation.getRelationPoolId(), AdjustMode.IN.getCode(),
                            ITEM_MUTEX, groupKey, poolMap, currentPoolIds, relations, excel, excelImport);
                }
            }
        }
    }

    /**
     * 执行单池通用基金调库校验
     *
     * 执行顺序：
     * 1. 以证券当前所在的池和本次调整方向校验目标池，本次不排除任何审批批次
     *
     * @param fund 当前基金主档
     * @param pool 目标投资池
     * @param adjustMode 调入或调出方向
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     * @return 校验失败原因列表
     */
    private List<String> validatePoolAdjust(FundInfoBo fund, InvestmentPoolBo pool, String adjustMode,
                                            Set<Long> currentPoolIds, List<PoolRelationBo> relations) {
        // 使用默认参数校验单个基金目标池调整项
        return validatePoolAdjust(fund, pool, adjustMode, currentPoolIds, relations, null);
    }

    /**
     * 校验基金单池调整规则，可排除当前正在审批的批次
     *
     * 执行顺序：
     * 1. 用传入的批次号排除正在审批的本批记录，并复核目标池的一般流程配置
     *
     * @param fund 当前基金主档
     * @param pool 目标投资池
     * @param adjustMode 调入或调出方向
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     * @param excludedBatchNo 复核时需要排除的调库批次号
     * @return 校验失败原因列表
     */
    private List<String> validatePoolAdjust(FundInfoBo fund, InvestmentPoolBo pool, String adjustMode,
                                            Set<Long> currentPoolIds, List<PoolRelationBo> relations,
                                            String excludedBatchNo) {
        // 排除指定批次后复用完整的基金单池校验
        return validatePoolAdjust(fund, pool, adjustMode, currentPoolIds, relations, excludedBatchNo, true, null);
    }

    /**
     * 执行基金单池规则校验，可控制是否复核当前发布的一般流程
     *
     * 执行顺序：
     * 1. 校验目标池状态及对基金品种、基金市场的准入配置
     * 2. 对照当前池状态判断调入或调出方向是否仍然有效
     * 3. 调入前检查目标池是否仍有剩余容量
     * 4. 阻止同一基金在目标池存在未完成调库流程时再次申请
     * 5. 校验目标池配置的来源池及调入调出限制池
     * 6. 配置开放日限制的投资池仅在开放区间内允许调整
     * 7. 调出前核对基金入池时间是否满足冻结期要求
     *
     * @param fund 当前基金主档
     * @param pool 目标投资池
     * @param adjustMode 调入或调出方向
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     * @param excludedBatchNo 复核时需要排除的调库批次号
     * @param validateFlow 是否校验目标池当前发布的一般流程
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     * @return 校验失败原因列表
     */
    private List<String> validatePoolAdjust(FundInfoBo fund, InvestmentPoolBo pool, String adjustMode,
                                            Set<Long> currentPoolIds, List<PoolRelationBo> relations,
                                            String excludedBatchNo, boolean validateFlow, AssetExcelCheckData excel) {
        List<String> failures = new ArrayList<>();
        if (!AdjustMode.IN.getCode().equals(adjustMode) && !AdjustMode.OUT.getCode().equals(adjustMode)) {
            failures.add("调整方向不合法");
            return failures;
        }
        // 1. 校验目标池状态及对基金品种、基金市场的准入配置
        if (!ENABLED.equals(pool.getStatus())) {
            failures.add("投资池未启用");
        }
        if (Integer.valueOf(1).equals(pool.getLockFlag())) {
            failures.add("投资池已锁定");
        }
        if (pool.getVarietyCodes() == null || !pool.getVarietyCodes().contains(FUND_VARIETY_TOKEN)) {
            failures.add("投资池不支持基金品种");
        }
        String marketToken = "\"" + fund.getMarketCode() + "\"";
        if (pool.getMarketCodes() == null || !pool.getMarketCodes().contains(marketToken)) {
            failures.add("基金市场不在投资池允许范围内");
        }
        // 2. 对照当前池状态判断调入或调出方向是否仍然有效
        boolean currentlyIn = currentPoolIds.contains(pool.getId());
        if (AdjustMode.IN.getCode().equals(adjustMode) && currentlyIn) {
            failures.add("基金已在目标投资池中");
        }
        if (AdjustMode.OUT.getCode().equals(adjustMode) && !currentlyIn) {
            failures.add("基金当前不在目标投资池中");
        }
        // 3. 调入前检查目标池是否仍有剩余容量
        if (AdjustMode.IN.getCode().equals(adjustMode) && pool.getMaxCapacity() != null
                && (excel == null ? fundPoolAdjustMapper.queryPoolCurrentCount(pool.getId())
                        : excel.currentCounts.computeIfAbsent(pool.getId(), fundPoolAdjustMapper::queryPoolCurrentCount))
                   >= pool.getMaxCapacity()) {
            failures.add("目标投资池容量已满");
        }
        // 4. 阻止同一基金在目标池存在未完成调库流程时再次申请
        if (excel == null ? fundPoolAdjustMapper.queryFundHasPendingProcess(fund.getFundCode(), pool.getId(), excludedBatchNo)
                : excel.hasPending(fund.getFundCode(), pool.getId())) {
            failures.add("该基金在目标投资池存在待处理流程");
        }
        // 5. 校验目标池配置的来源池及调入调出限制池
        validateRelationRestrictions(failures, pool.getId(), adjustMode, currentPoolIds, relations);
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
            if (entryTime != null) {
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
     * 校验来源池、限制池关系
     *
     * 执行顺序：
     * 1. 只检查目标池配置的关系
     * 2. 调入时检查是否缺少来源池或命中调入限制池，调出时检查是否命中调出限制池，将失败原因加入列表
     *
     * @param failures 待追加阻断原因的结果列表
     * @param poolId 目标投资池 ID
     * @param adjustMode 调入或调出方向
     * @param currentPoolIds 基金当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     */
    private void validateRelationRestrictions(List<String> failures, Long poolId, String adjustMode,
                                              Set<Long> currentPoolIds, List<PoolRelationBo> relations) {
        for (PoolRelationBo relation : relations) {
            if (!poolId.equals(relation.getPoolId())) {
                continue;
            }
            if (RelationType.SOURCE.getCode().equals(relation.getRelationType())
                    && AdjustMode.IN.getCode().equals(adjustMode)
                    && !currentPoolIds.contains(relation.getRelationPoolId())) {
                failures.add("基金不在配置的来源池中");
            }
            if (RelationType.IN_RESTRICT.getCode().equals(relation.getRelationType())
                    && AdjustMode.IN.getCode().equals(adjustMode)
                    && currentPoolIds.contains(relation.getRelationPoolId())) {
                failures.add("基金命中调入限制池");
            }
            if (RelationType.OUT_RESTRICT.getCode().equals(relation.getRelationType())
                    && AdjustMode.OUT.getCode().equals(adjustMode)
                    && currentPoolIds.contains(relation.getRelationPoolId())) {
                failures.add("基金命中调出限制池");
            }
        }
    }

    /**
     * 解析弹性限制关系警告
     *
     * 执行顺序：
     * 1. 按调入或调出方向选择弹性限制关系类型
     * 2. 遍历匹配本目标池的关系，命中当前所在池时加入警告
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
                InvestmentPoolBo relationPool = poolMap.get(relation.getRelationPoolId());
                warnings.add("基金命中弹性限制池"
                        + (relationPool == null ? "" : "：" + relationPool.getPoolName()));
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
    private void bindAttachments(Long logId, FundPoolAdjustSubmitReq.AdjustItem item,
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
        // 1. 读取处于启用状态的流程定义及其已发布版本
        FlowDefinitionBo definition = flowMapper.queryFlowById(flowId);
        if (definition == null || !FlowStatus.ACTIVE.getCode().equals(definition.getStatus())) {
            return null;
        }
        FlowVersionBo activeVersion = null;
        for (FlowVersionBo version : flowMapper.queryFlowVersionByFlowIdList(flowId, null)) {
            if (FlowStatus.ACTIVE.getCode().equals(version.getStatus())) {
                activeVersion = version;
                break;
            }
        }
        if (activeVersion == null) {
            return null;
        }
        // 2. 固定当前发布版本的节点、连线、审批配置和处理人
        List<FlowNodeBo> nodes = flowMapper.queryFlowNodeListByVersionId(activeVersion.getId());
        List<FlowEdgeBo> edges = flowMapper.queryFlowEdgeListByVersionId(activeVersion.getId());
        Map<Long, NodeApprovalConfigBo> configMap = new HashMap<>();
        for (NodeApprovalConfigBo config : flowMapper.queryApprovalConfigListByVersionId(activeVersion.getId())) {
            configMap.put(config.getNodeId(), config);
        }
        Map<Long, List<NodeApprovalHandlerBo>> handlerMap = new HashMap<>();
        for (NodeApprovalHandlerBo handler : flowMapper.queryApprovalHandlerListByVersionId(activeVersion.getId())) {
            handlerMap.computeIfAbsent(handler.getApprovalConfigId(), key -> new ArrayList<>()).add(handler);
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
     * @return true=初始路由已经结束，false=流程尚未结束
     */
    private boolean createInitialSteps(Long logId, String batchNo, FlowSnapshot snapshot,
                                    String adjusterId, String adjusterName, Consumer<FundAdjustStepBo> saveStep) {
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
            // 根据审批配置解析首个人工节点的处理人
            List<HandlerTarget> handlers = resolveHandlers(config, snapshot);
            if (handlers.isEmpty()) {
                // 未配置处理人时仍创建待办步骤供后续处理
                insertStep(logId, batchNo, current, config, StepStatus.PENDING.getCode(),
                        null, null, null, null, saveStep);
            } else {
                for (HandlerTarget handler : handlers) {
                    // 为每位配置的处理人创建待审批步骤
                    insertStep(logId, batchNo, current, config, StepStatus.PENDING.getCode(),
                            handler.id, handler.name, null, null, saveStep);
                }
            }
            break;
        }
        return false;
    }

    /**
     * 解析审批节点处理人
     *
     * 执行顺序：
     * 1. 审批配置或配置 ID 缺失时返回空列表
     * 2. 读取节点配置的人员，按角色配置展开该角色及其子角色中的用户
     * 3. 按用户 ID 去重并返回候选处理人
     *
     * @param config 当前节点的审批配置
     * @param snapshot 包含处理人配置的流程快照
     * @return 去重后的审批候选人，没有有效配置或候选人时返回空列表
     */
    private List<HandlerTarget> resolveHandlers(NodeApprovalConfigBo config, FlowSnapshot snapshot) {
        // 1. 审批配置或配置 ID 缺失时返回空列表
        if (config == null || config.getId() == null) {
            return Collections.emptyList();
        }
        LinkedHashMap<String, HandlerTarget> targets = new LinkedHashMap<>();
        List<RoleBo> allRoles = null;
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
                }
                List<Long> roleIds = new ArrayList<>();
                // 收集指定角色及其子角色以展开审批用户
                collectDescendantRoleIds(handler.getHandlerId(), roleIds, allRoles, new HashSet<Long>());
                List<UserBo> users = flowMapper.queryUserList(roleIds, null);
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
        // 汇总用户所属角色及池级可调整人员配置
        Set<Long> roleIds = new HashSet<>(investmentPoolMapper.queryUserRoleIdList(userId));
        Set<Long> poolIds = new HashSet<>();
        for (PoolPermissionBo permission : investmentPoolMapper.queryPermissionListByType(
                PermissionType.ADJUSTABLE.getCode())) {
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
     * 保留支持基金和基金市场的池及其祖先
     *
     * 执行顺序：
     * 1. 仅保留支持基金品种及当前市场的启用池，并补齐其祖先节点
     *
     * @param pools 待筛选的投资池列表
     * @param marketCode 当前基金所属市场编码
     * @return 支持基金及其市场的投资池列表
     */
    private List<InvestmentPoolBo> retainFundPoolsAndAncestors(List<InvestmentPoolBo> pools, String marketCode) {
        Map<Long, InvestmentPoolBo> poolMap = pools.stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> retained = new HashSet<>();
        String marketToken = "\"" + marketCode + "\"";
        // 仅保留支持基金品种及当前市场的启用池，并补齐其祖先节点
        for (InvestmentPoolBo pool : pools) {
            if (!ENABLED.equals(pool.getStatus()) || pool.getVarietyCodes() == null
                    || !pool.getVarietyCodes().contains(FUND_VARIETY_TOKEN)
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
        if ("D".equals(fund.getSecurityStatus()) && (requireActive || "temporary".equals(fund.getSourceSystem()))) {
            throw new BizException("已终止或退市基金不能发起调库");
        }
        return fund;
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
