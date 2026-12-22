package com.znty.rrs.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.FlowType;
import com.znty.rrs.common.util.StockQueryFilterHelper;
import com.znty.rrs.common.enums.StockRating;
import com.znty.rrs.common.util.AdminUserIdUtil;
import com.znty.rrs.common.enums.ApprovalStrategy;
import com.znty.rrs.common.enums.AttachmentCategory;
import com.znty.rrs.common.enums.AttachmentPurpose;
import com.znty.rrs.common.enums.AuditStatus;
import com.znty.rrs.common.enums.FlowStatus;
import com.znty.rrs.common.enums.HandlerType;
import com.znty.rrs.common.enums.NodeType;
import com.znty.rrs.common.enums.PermissionType;
import com.znty.rrs.common.enums.PoolCategory;
import com.znty.rrs.common.enums.PoolType;
import com.znty.rrs.common.enums.ProcessAction;
import com.znty.rrs.common.enums.RelationType;
import com.znty.rrs.common.enums.StepStatus;
import com.znty.rrs.common.util.AssetExcelAdjustRules;
import com.znty.rrs.common.util.AssetExcelFlowOptionHelper;
import com.znty.rrs.entity.excelimport.AssetExcelCheckData;
import com.znty.rrs.entity.excelimport.AssetExcelClearReq;
import com.znty.rrs.entity.bo.AdjustStockSnapshotBo;
import com.znty.rrs.entity.bo.FlowDefinitionBo;
import com.znty.rrs.entity.bo.FlowEdgeBo;
import com.znty.rrs.entity.bo.FlowNodeBo;
import com.znty.rrs.entity.bo.FlowVersionBo;
import com.znty.rrs.entity.bo.StockAdjustLogBo;
import com.znty.rrs.entity.bo.StockAdjustStepBo;
import com.znty.rrs.entity.bo.StockInfoBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.NodeApprovalConfigBo;
import com.znty.rrs.entity.bo.NodeApprovalHandlerBo;
import com.znty.rrs.entity.bo.PoolPermissionBo;
import com.znty.rrs.entity.bo.PoolRelationBo;
import com.znty.rrs.entity.bo.RoleBo;
import com.znty.rrs.entity.bo.UserBo;
import com.znty.rrs.entity.common.SecurityTypeOptionDto;
import com.znty.rrs.entity.stockpooladjust.StockAdjustLogDto;
import com.znty.rrs.entity.stockpooladjust.StockAdjustCheckDto;
import com.znty.rrs.entity.stockpooladjust.StockAdjustCheckReq;
import com.znty.rrs.entity.stockpooladjust.StockAdjustSubmitDto;
import com.znty.rrs.entity.stockpooladjust.StockInfoDto;
import com.znty.rrs.entity.stockpooladjusthistory.StockIndustryOptionDto;
import com.znty.rrs.entity.stockpooladjust.StockPoolAdjustReq;
import com.znty.rrs.entity.stockpooladjust.StockPoolAdjustSubmitReq;
import com.znty.rrs.entity.stockpooladjust.StockPoolDto;
import com.znty.rrs.entity.stockpooladjust.StockPoolStatusDto;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.FlowMapper;
import com.znty.rrs.mapper.StockPoolAdjustMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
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
 * 校验和提交股票池调入调出申请
 *
 * 为页面和 Excel 导入检查股票市场、池状态与调库规则，返回可选的审批流程
 * 提交时保存调库日志、审批步骤和材料，直通项及 {@link StockPoolAdjustFlowService} 提交的终审通过项复核后更新池状态
 */
@Service
public class StockPoolAdjustService {

    /** 股票调库附件关联表 */
    private static final String STOCK_ADJUST_LOG_TABLE = "ip_adjust_log_stock";

    /** 股票品种编码 */
    private static final String STOCK_VARIETY_TOKEN = "\"stock\"";

    /** 启用状态 */
    private static final String ENABLED = "enabled";

    /** 手工调整项 */
    private static final String ITEM_MANUAL = "manual";

    /** 联动调整项 */
    private static final String ITEM_LINKAGE = "linkage";

    /** 互斥调整项 */
    private static final String ITEM_MUTEX = "mutex";

    /** 股票终审报告归集服务 */
    @Resource
    private ReportService reportService;

    /** 股票池调整数据访问组件 */
    @Resource
    private StockPoolAdjustMapper stockPoolAdjustMapper;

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

    /**
     * 分页查询有效股票
     *
     * 执行顺序：
     * 1. 按请求的页码和每页条数开启分页，并用筛选条件查询记录
     * 2. 将本页记录和查询总条数一起返回
     *
     * @param req 股票代码、名称、类型及分页条件
     * @return 分页股票信息列表
     */
    public PageResult<StockInfoDto> queryStockPage(StockPoolAdjustReq req) {
        // 在查询股票列表前设置分页条件
        Page<StockInfoDto> page = PageHelper.startPage(req.getPageIndex(), req.getPageSize());
        List<StockInfoDto> records = stockPoolAdjustMapper.queryStockPage(req);
        return new PageResult<>(records, page.getTotal(), req.getPageIndex(), req.getPageSize());
    }

    /**
     * 查询实际股票行业选项
     *
     * 执行顺序：
     * 1. 查询调整历史中出现的股票行业选项
     *
     * @return 股票行业选项列表
     */
    public List<StockIndustryOptionDto> queryIndustryList() {
        return stockPoolAdjustMapper.queryIndustryList();
    }

    /**
     * 查询有效股票产品类型
     *
     * 执行顺序：
     * 1. 读取已启用的股票产品类型，供调库页面查询候选股票
     *
     * @return 证券类型选项列表
     */
    public List<SecurityTypeOptionDto> queryStockTypeList() {
        return stockPoolAdjustMapper.queryStockTypeList();
    }

    /**
     * 查询股票只读基础信息
     *
     * 执行顺序：
     * 1. 校验股票代码
     * 2. 非新发起调库且携带日志 ID 或批次号时，优先回显该笔提交快照
     * 3. 新发起调库或缺少本笔快照（如批量/Excel 调库）时，回退读取当前股票主档及最新两次评级
     *
     * @param req 需携带股票代码的查询条件
     * @return 股票只读基础信息
     */
    public StockInfoDto queryStockDetail(StockPoolAdjustReq req) {
        String stockCode = req.getStockCode();
        if (stockCode == null || stockCode.trim().isEmpty()) {
            throw new BizException("股票代码不能为空");
        }
        String code = stockCode.trim();
        boolean newAdjustment = req.isNewAdjustment() && req.getAdjustLogId() == null;
        // 1. 非新发起调库时优先按日志 ID 或批次号回显提交快照
        if (!newAdjustment) {
            StockInfoDto snapshot = null;
            if (req.getAdjustLogId() != null) {
                snapshot = stockPoolAdjustMapper.queryStockSnapshotDetailByAdjustLogId(req.getAdjustLogId(), code);
            } else if (req.getAdjustBatchNo() != null && !req.getAdjustBatchNo().trim().isEmpty()) {
                snapshot = stockPoolAdjustMapper.queryStockSnapshotDetailByBatchNo(req.getAdjustBatchNo().trim(), code);
            }
            if (snapshot != null) {
                return snapshot;
            }
        }
        // 2. 新发起调库或未生成快照时回退读取股票主档
        return requireStock(code, false);
    }

    /**
     * 查询当前用户可调整的股票池
     *
     * 执行顺序：
     * 1. 校验股票可调整状态并读取股票信息
     * 2. 保留支持该股票市场的投资池及其祖先节点
     * 3. 按调入和调出方向收集投资池互斥关系
     * 4. 组装前端展示所需的池信息、当前数量及互斥池 ID
     *
     * @param req 需携带股票代码和当前用户 ID 的查询条件
     * @return 当前用户可调整的股票池列表
     */
    public List<StockPoolDto> queryAdjustPoolList(StockPoolAdjustReq req) {
        // 1. 校验股票可调整状态并读取股票信息
        StockInfoDto stock = requireStock(req.getStockCode(), true);
        List<InvestmentPoolBo> allPools = investmentPoolMapper.queryPoolList();
        if (!AdminUserIdUtil.isAdminUser(req.getCurrentUserId())) {
            // 解析用户 ID 并按调整权限过滤可见投资池
            allPools = filterPoolsByPermission(allPools, parseUserId(req.getCurrentUserId()));
        }
        // 2. 保留支持该股票市场的投资池及其祖先节点
        allPools = retainStockPoolsAndAncestors(allPools, stock.getMarketCode());
        Map<Long, Integer> countMap = stockPoolAdjustMapper.queryPoolCurrentCountList().stream()
                .collect(Collectors.toMap(StockPoolDto::getId, StockPoolDto::getCurrentCount));
        Map<Long, List<Long>> inMutexMap = new HashMap<>();
        Map<Long, List<Long>> outMutexMap = new HashMap<>();
        // 3. 按调入和调出方向收集投资池互斥关系
        for (PoolRelationBo relation : stockPoolAdjustMapper.queryAllPoolRelationList()) {
            if (RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())) {
                inMutexMap.computeIfAbsent(relation.getPoolId(), key -> new ArrayList<>())
                        .add(relation.getRelationPoolId());
            } else if (RelationType.OUT_MUTEX.getCode().equals(relation.getRelationType())) {
                outMutexMap.computeIfAbsent(relation.getPoolId(), key -> new ArrayList<>())
                        .add(relation.getRelationPoolId());
            }
        }
        List<StockPoolDto> result = new ArrayList<>();
        // 4. 组装前端展示所需的池信息、当前数量及互斥池 ID
        for (InvestmentPoolBo pool : allPools) {
            StockPoolDto dto = new StockPoolDto();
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
     * 查询股票当前所在池，不查询发行主体或债券池
     *
     * 执行顺序：
     * 1. 校验股票代码及股票记录是否存在
     * 2. 用投资池全路径名称补全股票当前池展示信息
     *
     * @param req 需携带股票代码的查询条件
     * @return 股票当前池状态列表
     */
    public List<StockPoolStatusDto> queryStockPoolStatus(StockPoolAdjustReq req) {
        String stockCode = req.getStockCode();
        // 1. 校验股票代码及股票记录是否存在
        requireStock(stockCode, false);
        List<StockPoolStatusDto> statuses = stockPoolAdjustMapper.queryStockPoolStatusList(stockCode.trim());
        Map<Long, String> fullNameMap = investmentPoolService.queryPoolFullNameMap();
        // 2. 用投资池全路径名称补全股票当前池展示信息
        for (StockPoolStatusDto status : statuses) {
            String fullName = fullNameMap.get(status.getTargetPoolId());
            if (fullName != null && !fullName.isEmpty()) {
                status.setPoolName(fullName);
            }
        }
        return statuses;
    }

    /**
     * 查询股票调库记录，详情页按批次展示完整上下文
     *
     * 执行顺序：
     * 1. 检查股票代码不能为空
     * 2. 查询调库记录列表（全量，不分页）
     *
     * @param req 需携带股票代码的查询条件
     * @return 股票调库记录列表
     */
    public List<StockAdjustLogDto> queryAdjustLogList(StockPoolAdjustReq req) {
        if (req.getStockCode() == null || req.getStockCode().trim().isEmpty()) {
            throw new BizException("股票代码不能为空");
        }
        return stockPoolAdjustMapper.queryAdjustLogList(req);
    }

    /**
     * 查询股票调库审批步骤，批次号优先于单条记录 ID
     *
     * 执行顺序：
     * 1. 检查查询请求不能为空
     * 2. 查询指定调库记录或同批次共用流程的步骤列表
     *
     * @param req 需携带批次号或调库记录 ID 的查询条件
     * @return 股票调库审批步骤列表
     */
    public List<StockAdjustStepBo> queryAdjustStepList(StockPoolAdjustReq req) {
        if (req == null) {
            throw new BizException("查询请求不能为空");
        }
        if (req.getAdjustLogId() == null
                && (req.getAdjustBatchNo() == null || req.getAdjustBatchNo().trim().isEmpty())) {
            throw new BizException("调库记录 ID 或批次号不能为空");
        }
        return stockPoolAdjustMapper.queryAdjustStepList(req.getAdjustLogId(), req.getAdjustBatchNo());
    }

    /**
     * 股票调库最终审批落池前，按当前股票状态重新校验批次中的全部调整项
     *
     * 执行顺序：
     * 1. 锁定待落池股票主档，防止同股票并发调整
     * 2. 使用已锁定的当前主档复核股票状态
     * 3. 锁定股票主档后确认整组目标池仍存在
     *
     * @param logs 同一股票调库批次的日志列表
     */
    public void recheckBeforeFinalApproval(List<StockAdjustLogBo> logs) {
        if (logs == null || logs.isEmpty()) {
            throw new BizException("股票调库批次记录不存在");
        }
        StockAdjustLogBo firstLog = logs.get(0);
        // 1. 锁定待落池股票主档，防止同股票并发调整
        Map<String, StockInfoDto> lockedStocks = lockStockList(Collections.singletonList(firstLog.getStockCode()));
        // 2. 同批日志以实际发起流程的主项识别 Excel 来源，再使用已锁定的当前主档复核股票状态
        boolean excelImport = logs.stream().anyMatch(log -> AssetExcelAdjustRules.isExcelType(log.getAdjustType()));
        // 按 Excel 与普通入口要求复核锁定股票主档状态
        StockInfoDto stock = requireLoadedStock(firstLog.getStockCode(), lockedStocks, !excelImport);
        // 3. 锁定股票主档后确认整组目标池仍存在
        checkTargetPoolsExist(logs.stream().map(StockAdjustLogBo::getTargetPoolId).collect(Collectors.toList()));
        Map<Long, InvestmentPoolBo> poolMap = investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> currentPoolIds = new HashSet<>(stockPoolAdjustMapper.queryStockCurrentPoolIdList(stock.getStockCode()));
        List<PoolRelationBo> relations = excelImport ? Collections.emptyList() : stockPoolAdjustMapper.queryAllPoolRelationList();
        Set<Long> sourcePoolIds = new HashSet<>(currentPoolIds);
        Set<Long> batchInPoolIds = new HashSet<>();
        Set<Long> batchOutPoolIds = new HashSet<>();
        for (StockAdjustLogBo log : logs) {
            if (log != null && log.getTargetPoolId() != null) {
                if (AdjustMode.IN.getCode().equals(log.getAdjustMode())) {
                    sourcePoolIds.add(log.getTargetPoolId());
                    batchInPoolIds.add(log.getTargetPoolId());
                } else if (AdjustMode.OUT.getCode().equals(log.getAdjustMode())) {
                    batchOutPoolIds.add(log.getTargetPoolId());
                }
            }
        }
        // 非 Excel 普通用户查询最新可调整池范围，防止审批期间池权限变更
        Set<Long> adjustablePoolIds = excelImport || AdminUserIdUtil.isAdminUser(firstLog.getAdjusterId())
                ? poolMap.keySet()
                : queryAdjustablePoolIds(parseUserId(firstLog.getAdjusterId()));
        for (StockAdjustLogBo log : logs) {
            if (log == null || !stock.getStockCode().equals(log.getStockCode())) {
                throw new BizException("股票调库批次包含无效记录");
            }
            // 确认本条调库记录的目标投资池仍然存在
            InvestmentPoolBo pool = requirePool(poolMap, log.getTargetPoolId());
            // 非 Excel 入口重新核对调整人池权限，防止审批期间权限变化后仍落池
            if (!excelImport && !adjustablePoolIds.contains(pool.getId())) {
                throw new BizException("调整人已无目标投资池调整权限：" + pool.getPoolName());
            }
            // 按当前池状态与顶级根池组在途情况复核本条调整规则，并排除正在审批的批次
            List<String> failures = excelImport
                    ? AssetExcelAdjustRules.validateState("股票", log.getAdjustMode(), currentPoolIds.contains(pool.getId()),
                            () -> hasPendingProcessInPoolGroup(stock.getStockCode(), pool.getId(), poolMap, log.getAdjustBatchNo(), null))
                    : validatePoolAdjust(stock, pool, log.getAdjustMode(), currentPoolIds, poolMap, relations,
                            log.getAdjustBatchNo(), false, sourcePoolIds, null, batchInPoolIds, batchOutPoolIds);
            if (!failures.isEmpty()) {
                throw new BizException(pool.getPoolName() + "：" + String.join("；", failures));
            }
            if (!excelImport) {
                // 非 Excel 入口复核手工及批量主项的报告与其他材料要求，已绑定来源须有效
                boolean isManual = "手工调整".equals(log.getAdjustType()) || "手动批量调整".equals(log.getAdjustType());
                String restriction = isManual
                        ? (AdjustMode.IN.getCode().equals(log.getAdjustMode()) ? pool.getInReportRestriction() : pool.getOutReportRestriction()) : "none";
                sysAttachmentService.validateStockBoundReports(log.getId(), stock.getStockCode(), restriction);
                String materialRestriction = isManual
                        ? (AdjustMode.IN.getCode().equals(log.getAdjustMode()) ? pool.getInMaterialRestriction() : pool.getOutMaterialRestriction()) : "none";
                sysAttachmentService.validateStockBoundMaterials(log.getId(), materialRestriction);
            }
        }
    }

    /**
     * 将股票调库审批通过的整批日志应用到当前股票池状态
     *
     * 执行顺序：
     * 1. 逐项新增股票投资池状态
     * 2. 删除股票投资池状态
     *
     * @param logs 已通过审批的同批次调库日志
     */
    public void applyPoolStatusChanges(List<StockAdjustLogBo> logs) {
        // Excel 调出已不在池的对象时，池状态无需再次删除
        boolean excelImport = logs.stream().anyMatch(log -> AssetExcelAdjustRules.isExcelType(log.getAdjustType()));
        for (StockAdjustLogBo log : logs) {
            if (!AuditStatus.APPROVED.getCode().equals(log.getAuditStatus())) {
                throw new BizException("只有终审通过的股票记录允许落池");
            }
            if (AdjustMode.IN.getCode().equals(log.getAdjustMode())) {
                // 调入时新增股票当前池状态
                if (stockPoolAdjustMapper.addStockPoolStatus(log) == 0) {
                    throw new BizException("股票入池状态写入失败");
                }
            } else if (AdjustMode.OUT.getCode().equals(log.getAdjustMode())) {
                // 调出时移除股票当前池状态
                if (stockPoolAdjustMapper.deleteStockPoolStatus(log.getStockCode(), log.getTargetPoolId()) == 0
                        && !excelImport) {
                    throw new BizException("股票当前池状态已发生变化，请刷新后重试");
                }
            } else {
                throw new BizException("股票调库方向不合法");
            }
        }
    }

    /**
     * 终审成功后原子更新整组记录、成员与内部报告
     *
     * 执行顺序：
     * 1. 落池前复核当前主档、投资池规则与容量，来源只读取已通过状态
     * 2. 仅终审通过记录允许应用到池状态
     *
     * @param batchNo 当前调库批次号
     */
    public void finishApprovedBatch(String batchNo) {
        List<StockAdjustLogBo> logs = stockPoolAdjustMapper.queryAdjustLogListForAudit(batchNo);
        // 1. 落池前复核当前主档、投资池规则与容量，来源只读取已通过状态
        recheckBeforeFinalApproval(logs);
        if (stockPoolAdjustMapper.editAdjustLogAuditStatus(batchNo, AuditStatus.APPROVED.getCode(), new Date()) != logs.size()) {
            throw new BizException("股票调库申请状态已发生变化，请刷新后重试");
        }
        for (StockAdjustLogBo log : logs) {
            log.setAuditStatus(AuditStatus.APPROVED.getCode());
        }
        // 2. 仅终审通过记录允许应用到池状态
        applyPoolStatusChanges(logs);
        reportService.addInternalStockReportsOnFinish(logs);
    }

    /**
     * 查询并确认整组目标池仍存在
     *
     * 执行顺序：
     * 1. 目标投资池不存在或已删除时终止处理
     *
     * @param poolIds 待处理的投资池 ID 列表
     */
    private void checkTargetPoolsExist(List<Long> poolIds) {
        List<Long> ordered = poolIds.stream().filter(id -> id != null).distinct().sorted().collect(Collectors.toList());
        if (ordered.size() == 0 || investmentPoolMapper.queryExistingPoolIdList(ordered).size() != ordered.size()) {
            throw new BizException("目标投资池不存在或已删除");
        }
    }

    /**
     * 校验股票行业及最新评级准入，未知配置显式报错
     *
     * 执行顺序：
     * 1. 先核对股票行业与目标池配置
     * 2. 逐项校验配置的准入评级，再比较股票最新评级是否在许可范围中
     *
     * @param failures 待追加阻断原因的结果列表
     * @param stock 当前股票主档
     * @param pool 目标投资池
     */
    private void validateStockAdmission(List<String> failures, StockInfoDto stock, InvestmentPoolBo pool) {
        if (pool.getIndustryCode() != null && !pool.getIndustryCode().trim().isEmpty()
                && (pool.getIndustryExponent() == null || pool.getIndustryExponent() == 0)
                && !pool.getIndustryCode().trim().equals(stock.getIndustryName())) {
            failures.add("股票行业不符合投资池行业限制");
        }
        if (pool.getGradeAstrict() == null || pool.getGradeAstrict().trim().isEmpty()) {
            return;
        }
        Set<String> allowed = new HashSet<>();
        for (String value : pool.getGradeAstrict().split(",", -1)) {
            String rating = value.trim();
            if (!StockRating.isValid(rating)) {
                throw new BizException("股票池评级准入配置不合法：" + value);
            }
            allowed.add(rating);
        }
        if (stock.getLatestRating() == null || !allowed.contains(stock.getLatestRating())) {
            failures.add("股票最新评级不符合投资池评级准入");
        }
    }

    /**
     * 股票首版支持的市场
     *
     * 执行顺序：
     * 1. 检查是否符合上海、深圳或香港市场的条件
     *
     * @param market 从主档或临时代码记录查询并校验通过的市场编码
     * @return true=上海、深圳或香港市场，false=其他市场或未提供市场
     */
    private boolean isSupportedMarket(String market) {
        return "SSE".equals(market) || "SZSE".equals(market) || "HKEX".equals(market);
    }

    /**
     * 将配置生成显式可选或不可选候选，不对未配置流程自动放行
     *
     * 执行顺序：
     * 1. 写入流程 ID、Key、类型和推荐标志，再根据已发布快照确定候选是否可用
     * 2. 为每个候选记录可选状态及原因，未配置或配置不完整的流程标为不可选
     *
     * @param options 选项列表
     * @param stock 当前股票主档
     * @param id 登记主键
     * @param key 标识
     * @param type 类型
     * @param recommended 是否将此审批流程标为推荐候选
     * @param failures 待追加阻断原因的结果列表
     * @param cache 本轮批量或 Excel 校验预加载的共享缓存，普通单笔入口为空
     */
    private void addFlowOption(List<StockAdjustCheckDto.FlowOption> options, StockInfoDto stock,
                               Long id, String key, String type, boolean recommended, List<String> failures,
                               AssetExcelCheckData cache) {
        StockAdjustCheckDto.FlowOption option = new StockAdjustCheckDto.FlowOption();
        option.setFlowId(id);
        option.setFlowKey(key);
        option.setFlowType(type);
        option.setRecommended(recommended);
        // 固定已发布的流程版本，完整性不满足时保留不可选原因
        FlowSnapshot snapshot = buildFlowSnapshot(id, stock.getStockCode(), cache);
        boolean usable = snapshot != null && key != null && key.equals(snapshot.definition.getFlowKey());
        option.setFlowName(snapshot == null ? (recommended ? "一般流程未配置" : "快速流程未配置") : snapshot.definition.getName());
        option.setMatched(usable);
        option.setSelectable(usable && failures.isEmpty());
        option.setMatchReasons(usable ? Collections.singletonList(recommended ? "默认一般审批流程" : "用户可选择快速审批流程") : Collections.emptyList());
        option.setUnmatchReasons(usable ? failures : Collections.singletonList("流程未配置、未发布或配置不完整"));
        options.add(option);
    }

    /**
     * 复核所有提交项与服务端当前联动和调入互斥关系一致，直接复用已加载池关系，避免重复查库
     *
     * 执行顺序：
     * 1. 按手工主项及当前所在池重算应包含的全部主项、联动和调入互斥调出明细
     * 2. 逐条核对目标池、方向、来源标签与分组标识与重算集合完全一致
     *
     * @param req 股票调库申请及调整明细
     * @param stock 当前股票主档
     * @param poolMap 当前投资池映射
     * @param currentPoolIds 股票当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     */
    private void validateSubmittedRelations(StockPoolAdjustSubmitReq req, StockInfoDto stock,
                                             Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                             List<PoolRelationBo> relations) {
        LinkedHashMap<String, String> expectedTagByPoolMode = new LinkedHashMap<>();
        LinkedHashMap<String, String> expectedGroupByPoolMode = new LinkedHashMap<>();
        // 1. 按手工主项及最新池关系展开期望明细集合（调出互斥对齐债券为阻断校验，不展开调入）
        for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            if (!ITEM_MANUAL.equals(item.getItemTag())) {
                continue;
            }
            // 读取手工主项分组标识
            String group = requireGroupKey(item);
            // 构造手工主项的池与方向唯一键
            String manualKey = itemKey(item.getTargetPoolId(), item.getAdjustMode());
            if (!expectedTagByPoolMode.containsKey(manualKey)) {
                expectedTagByPoolMode.put(manualKey, ITEM_MANUAL);
                expectedGroupByPoolMode.put(manualKey, group);
            }
            for (PoolRelationBo relation : relations) {
                if (!item.getTargetPoolId().equals(relation.getPoolId())) {
                    continue;
                }
                if (AdjustMode.IN.getCode().equals(item.getAdjustMode())) {
                    if (RelationType.IN_LINKED.getCode().equals(relation.getRelationType())) {
                        // 构造调入联动配套项唯一键
                        String key = itemKey(relation.getRelationPoolId(), AdjustMode.IN.getCode());
                        if (!expectedTagByPoolMode.containsKey(key)) {
                            expectedTagByPoolMode.put(key, ITEM_LINKAGE);
                            expectedGroupByPoolMode.put(key, group);
                        }
                    } else if (RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())
                            && currentPoolIds.contains(relation.getRelationPoolId())) {
                        // 构造调入互斥调出配套项唯一键
                        String key = itemKey(relation.getRelationPoolId(), AdjustMode.OUT.getCode());
                        if (!expectedTagByPoolMode.containsKey(key)) {
                            expectedTagByPoolMode.put(key, ITEM_MUTEX);
                            expectedGroupByPoolMode.put(key, group);
                        }
                    }
                } else if (AdjustMode.OUT.getCode().equals(item.getAdjustMode())) {
                    if (RelationType.OUT_LINKED.getCode().equals(relation.getRelationType())) {
                        // 构造调出联动配套项唯一键
                        String key = itemKey(relation.getRelationPoolId(), AdjustMode.OUT.getCode());
                        if (!expectedTagByPoolMode.containsKey(key)) {
                            expectedTagByPoolMode.put(key, ITEM_LINKAGE);
                            expectedGroupByPoolMode.put(key, group);
                        }
                    }
                }
            }
        }
        // 2. 核对提交明细数量、来源标签与分组标识与期望集合一致
        if (expectedTagByPoolMode.size() != req.getItems().size()) {
            throw new BizException("联动或互斥调整项已变化，请重新校验");
        }
        for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            // 构造待核对提交明细的唯一键
            String key = itemKey(item.getTargetPoolId(), item.getAdjustMode());
            String expectedTag = expectedTagByPoolMode.get(key);
            String expectedGroup = expectedGroupByPoolMode.get(key);
            // 核对提交明细的来源标签与分组标识与期望展开结果一致
            if (expectedTag == null || !item.getItemTag().equals(expectedTag)
                    || !requireGroupKey(item).equals(expectedGroup)) {
                throw new BizException("联动或互斥调整项不符合当前配置，请重新校验");
            }
        }
    }

    /**
     * 执行股票调库校验并展开联动、互斥项
     *
     * 执行顺序：
     * 1. 校验股票可调整状态并读取股票信息
     * 2. 普通用户解析真实用户 ID 后查询可调整池，管理员沿用全池范围
     *
     * @param req 股票代码及手工选择的目标池调整项
     * @return 股票调库校验结果及联动、互斥项
     */
    public StockAdjustCheckDto checkAdjust(StockAdjustCheckReq req) {
        // 单笔校验使用当前主档和池状态
        return checkAdjust(req, null, null, false);
    }

    /**
     * 使用批量预加载的数据执行股票调库校验，供批量调库服务避免逐只重复查库
     *
     * 执行顺序：
     * 1. 复用已预加载的主档、投资池配置、关系、权限及状态缓存执行校验与关系展开
     *
     * @param req 股票代码及目标池调整项
     * @param masters 已批量查询并补充评级的股票主档
     * @param batchData 已批量查询的池配置、关系、权限和状态缓存
     * @return 按来源展开的股票校验结果
     */
    StockAdjustCheckDto checkBatchAdjustItem(StockAdjustCheckReq req, Map<String, StockInfoDto> masters,
                                             AssetExcelCheckData batchData) {
        // 复用批次预加载的主档与池缓存执行单只股票调库校验
        return checkAdjust(req, masters, batchData, false);
    }

    /**
     * 使用本次已读取的数据执行股票调库规则
     *
     * 执行顺序：
     * 1. 读取并校验股票主档、池配置和在池状态
     * 2. 按手工目标展开校验与配套项
     * 3. 非 Excel 入口核对调整权限并执行同组双向失败传播
     *
     * @param req 调库校验请求
     * @param masters 批次已读取的主档，单笔时为空
     * @param excel 批次的共用校验数据缓存，单笔时为空
     * @param excelImport 是否由 Excel 入口单独匹配审批流程
     * @return 按来源展开的校验结果
     */
    private StockAdjustCheckDto checkAdjust(StockAdjustCheckReq req, Map<String, StockInfoDto> masters,
                                             AssetExcelCheckData excel, boolean excelImport) {
        if (req == null || req.getItems() == null || req.getItems().isEmpty()) {
            throw new BizException("至少选择一个目标投资池");
        }
        // 1. 取得本轮主档和在池数据，再校验股票状态
        StockInfoDto stock = excel == null ? requireStock(req.getStockCode(), !excelImport)
                : requireLoadedStock(req.getStockCode(), masters, !excelImport);
        Map<Long, InvestmentPoolBo> poolMap = excel == null ? investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool)) : excel.pools;
        Set<Long> currentPoolIds = excel == null ? new HashSet<>(stockPoolAdjustMapper.queryStockCurrentPoolIdList(stock.getStockCode()))
                : excel.currentPools(stock.getStockCode());
        List<PoolRelationBo> relations = excel == null ? stockPoolAdjustMapper.queryAllPoolRelationList() : excel.relations;
        LinkedHashMap<String, StockAdjustCheckDto.CheckResultItem> resultMap = new LinkedHashMap<>();
        Set<Long> requestInPoolIds = new HashSet<>();
        Set<Long> requestOutPoolIds = new HashSet<>();
        Set<Long> sourcePoolIds = new HashSet<>(currentPoolIds);
        for (StockAdjustCheckReq.CheckItem item : req.getItems()) {
            if (item != null && item.getTargetPoolId() != null) {
                if (AdjustMode.IN.getCode().equals(item.getAdjustMode())) {
                    requestInPoolIds.add(item.getTargetPoolId());
                    sourcePoolIds.add(item.getTargetPoolId());
                } else if (AdjustMode.OUT.getCode().equals(item.getAdjustMode())) {
                    requestOutPoolIds.add(item.getTargetPoolId());
                }
            }
        }
        String currentUserId = StockQueryFilterHelper.requireUserId(req.getCurrentUserId());
        int groupIndex = 1;
        // 2. 展开手工主项与联动、调入互斥配套项
        for (StockAdjustCheckReq.CheckItem item : req.getItems()) {
            if (item == null || item.getTargetPoolId() == null) {
                throw new BizException("目标投资池不能为空");
            }
            String groupKey = "stock-group-" + groupIndex++;
            // 校验并记录手工选择的目标池调整项
            addCheckResult(resultMap, stock, item.getTargetPoolId(), item.getAdjustMode(), ITEM_MANUAL,
                    groupKey, poolMap, currentPoolIds, relations, sourcePoolIds, excel, excelImport,
                    requestInPoolIds, requestOutPoolIds);
            // 根据目标池关系补充联动和互斥调整项
            expandRelationItems(resultMap, stock, item, groupKey, poolMap, currentPoolIds, relations,
                    sourcePoolIds, excel, excelImport, requestInPoolIds, requestOutPoolIds);
        }
        // 3. 非 Excel 入口核对调整权限，并执行同组双向失败传播
        if (!excelImport) {
            // 读取当前用户具备调整权限的投资池范围
            Set<Long> allowed = excel != null ? excel.adjustablePools
                    : AdminUserIdUtil.isAdminUser(currentUserId) ? poolMap.keySet()
                    : queryAdjustablePoolIds(parseUserId(currentUserId));
            for (StockAdjustCheckDto.CheckResultItem item : resultMap.values()) {
                if (!allowed.contains(item.getTargetPoolId())) {
                    item.getFailReasons().add("当前用户没有投资池调整权限");
                    item.setCanAdjust(false);
                    // 无池调整权限时禁用该项下全部流程候选
                    disableFlowOptions(item);
                }
            }
            // 前端传入附件状态时，在预校验阶段对手工主项校验研报限制和其他材料限制
            applyAttachmentRestrictionCheckFailures(req, stock.getStockCode(), poolMap, resultMap.values());
            // 同组内手工项与配套联动/互斥项双向传播阻断状态，保持校验页与提交复核一致
            propagateGroupFailures(resultMap.values());
        }
        StockAdjustCheckDto dto = new StockAdjustCheckDto();
        dto.setItems(new ArrayList<>(resultMap.values()));
        return dto;
    }

    /**
     * 在股票调库预校验阶段对手工主项补充研报限制和其他材料限制的失败原因
     *
     * 执行顺序：
     * 1. 检查请求中是否携带附件状态，未携带时保持旧口径直接跳过
     * 2. 对手工主项按目标池方向校验研报限制（含股票归属）与其他材料限制并写入 failReasons
     *
     * @param req 股票调库校验请求
     * @param stockCode 股票代码
     * @param poolMap 投资池配置映射
     * @param items 预校验结果集合
     */
    private void applyAttachmentRestrictionCheckFailures(StockAdjustCheckReq req, String stockCode,
                                                         Map<Long, InvestmentPoolBo> poolMap,
                                                         Collection<StockAdjustCheckDto.CheckResultItem> items) {
        if (sysAttachmentService == null || req.getItems() == null || items == null || items.isEmpty()) {
            return;
        }
        // 1. 按目标池和方向索引请求中的附件状态，未携带附件状态时直接跳过
        boolean hasAttachmentPayload = false;
        Map<String, StockAdjustCheckReq.CheckItem> reqItemMap = new HashMap<>();
        for (StockAdjustCheckReq.CheckItem ci : req.getItems()) {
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
        // 2. 对手工主项按目标池方向校验研报限制（含股票归属）与其他材料限制，写入失败原因
        for (StockAdjustCheckDto.CheckResultItem ri : items) {
            // 仅手工主项受研报与其他材料限制约束，联动和互斥配套项跳过
            if (!ITEM_MANUAL.equals(ri.getItemTag())) {
                continue;
            }
            InvestmentPoolBo pool = poolMap.get(ri.getTargetPoolId());
            if (pool == null) {
                continue;
            }
            // 按目标池和方向匹配前端传入的附件状态并读取对应限制配置
            StockAdjustCheckReq.CheckItem ci = reqItemMap.get(ri.getTargetPoolId() + "_" + ri.getAdjustMode());
            boolean inbound = AdjustMode.IN.getCode().equals(ri.getAdjustMode());
            String reportRestriction = inbound ? pool.getInReportRestriction() : pool.getOutReportRestriction();
            String materialRestriction = inbound ? pool.getInMaterialRestriction() : pool.getOutMaterialRestriction();
            // 汇总研报（含股票归属）与其他材料必填及报告库来源校验的未通过原因
            List<String> failures = sysAttachmentService.collectRestrictionCheckFailures(
                    pool,
                    reportRestriction,
                    false,
                    ci != null ? ci.getHasReportFile() : Boolean.FALSE,
                    ci != null ? ci.getReportSourceAttachmentIds() : null,
                    stockCode,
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
     * 在非 Excel 股票调库分组内双向传播校验失败状态
     *
     * 执行顺序：
     * 1. 按分组归集手工主项与联动、互斥配套项
     * 2. 配套项失败时反向阻断同组手工主项并记录具体原因
     * 3. 手工主项失败时同步阻断同组全部配套项并禁用审批流程候选
     *
     * @param items 当前股票展开后的全部校验结果项
     */
    private void propagateGroupFailures(Collection<StockAdjustCheckDto.CheckResultItem> items) {
        Map<String, List<StockAdjustCheckDto.CheckResultItem>> byGroup = new LinkedHashMap<>();
        for (StockAdjustCheckDto.CheckResultItem item : items) {
            byGroup.computeIfAbsent(item.getAdjustGroupKey(), key -> new ArrayList<>()).add(item);
        }
        for (List<StockAdjustCheckDto.CheckResultItem> groupItems : byGroup.values()) {
            StockAdjustCheckDto.CheckResultItem manual = null;
            List<StockAdjustCheckDto.CheckResultItem> autoItems = new ArrayList<>();
            for (StockAdjustCheckDto.CheckResultItem item : groupItems) {
                if (ITEM_MANUAL.equals(item.getItemTag())) {
                    manual = item;
                } else {
                    autoItems.add(item);
                }
            }
            if (manual == null) {
                continue;
            }
            for (StockAdjustCheckDto.CheckResultItem auto : autoItems) {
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
                    // 配套项阻断后同步禁用同组手工主项流程候选
                    disableFlowOptions(manual);
                }
            }
            if (!manual.isCanAdjust()) {
                for (StockAdjustCheckDto.CheckResultItem auto : autoItems) {
                    if (auto.isCanAdjust()) {
                        List<String> reasons = new ArrayList<>(auto.getFailReasons());
                        if (reasons.isEmpty()) {
                            reasons.add("同组手工调整项未通过校验");
                        }
                        auto.setFailReasons(reasons);
                        auto.setCanAdjust(false);
                        // 手工主项阻断后同步禁用同组配套项流程候选
                        disableFlowOptions(auto);
                    }
                }
            }
        }
    }

    /**
     * 禁用单个股票校验结果项下的全部审批流程候选
     *
     * 执行顺序：
     * 1. 将该项下所有流程候选项标记为不可选
     *
     * @param item 待禁用流程的校验结果项
     */
    private void disableFlowOptions(StockAdjustCheckDto.CheckResultItem item) {
        if (item.getFlowOptions() == null) {
            return;
        }
        for (StockAdjustCheckDto.FlowOption option : item.getFlowOptions()) {
            option.setSelectable(false);
        }
    }

    /**
     * 校验 Excel 来源行，核对双权限、报告和可用流程
     *
     * 执行顺序：
     * 1. 复用单笔准入、调整权限及关系展开
     * 2. 读取最新股票信息以固定流程候选
     *
     * @param req 股票代码及手工选择的目标池调整项
     * @param adjusterId 发起人 ID
     * @return 股票调库校验
     */
    public StockAdjustCheckDto checkExcelImportAdjust(StockAdjustCheckReq req, String adjusterId) {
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
    StockAdjustCheckDto checkExcelImportAdjust(StockAdjustCheckReq req, String adjusterId,
            Map<String, StockInfoDto> masters, AssetExcelCheckData excel) {
        if (req == null) {
            throw new BizException("股票导入校验请求不能为空");
        }
        req.setCurrentUserId(adjusterId);
        // 1. 复用单笔准入及关系展开
        StockAdjustCheckDto result = checkAdjust(req, masters, excel, true);
        // 读取本轮主档和池配置，供审批流程校验
        StockInfoDto stock = excel == null ? requireStock(req.getStockCode(), false) : masters.get(req.getStockCode());
        Map<Long, InvestmentPoolBo> pools = excel != null ? excel.pools : investmentPoolMapper.queryPoolList().stream()
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        // 对齐债券 Excel 导入权限口径：复用缓存的 Excel 导入权限，仅校验手工主项目标池，且报告限制不阻断
        Set<Long> importablePools = excel != null ? excel.excelImportablePools
                : AdminUserIdUtil.isAdminUser(adjusterId) ? pools.keySet()
                : queryExcelImportablePoolIds(parseUserId(adjusterId));
        // 2. 核对手工目标池导入权限并匹配一般及批量审批流程
        for (StockAdjustCheckDto.CheckResultItem item : result.getItems()) {
            List<String> failures = new ArrayList<>(item.getFailReasons());
            InvestmentPoolBo pool = pools.get(item.getTargetPoolId());
            if (pool == null) {
                continue;
            }
            if (ITEM_MANUAL.equals(item.getItemTag()) && !importablePools.contains(pool.getId())) {
                failures.add("当前用户无权对投资池[" + pool.getId() + "]进行 Excel 导入");
            }
            List<StockAdjustCheckDto.FlowOption> options = Collections.emptyList();
            if (ITEM_MANUAL.equals(item.getItemTag())) {
                // 主项按对应方向选择流程，配套项沿用本组主项流程
                options = buildExcelFlowOptions(stock, pool, item.getAdjustMode(), failures, excel);
            }
            item.setFailReasons(failures);
            item.setCanAdjust(failures.isEmpty());
            for (StockAdjustCheckDto.FlowOption option : options) {
                option.setSelectable(option.isSelectable() && failures.isEmpty());
                if (!failures.isEmpty()) {
                    option.setUnmatchReasons(new ArrayList<>(failures));
                }
            }
            item.setFlowOptions(options);
        }
        return result;
    }

    /**
     * 按目标池配置提供股票 Excel 的一般和批量审批候选，并复用本轮流程缓存
     *
     * 执行顺序：
     * 1. 保留一般候选，检查流程定义、发布状态和实际审批路径
     * 2. 配置了有效批量流程时将其设为唯一推荐，两种流程都不可用时保留原因
     *
     * @param stock 当前股票主档
     * @param pool 本行目标池
     * @param mode 调入或调出编码
     * @param failures 本行已有的阻断原因，流程都不可用时追加原因
     * @param excel 本轮缓存，可为空
     * @return 已配置的一般和批量流程候选
     */
    private List<StockAdjustCheckDto.FlowOption> buildExcelFlowOptions(StockInfoDto stock, InvestmentPoolBo pool,
            String mode, List<String> failures, AssetExcelCheckData excel) {
        boolean inbound = AdjustMode.IN.getCode().equals(mode);
        Long normalId = inbound ? pool.getInFlowId() : pool.getOutFlowId();
        String normalKey = inbound ? pool.getInFlowKey() : pool.getOutFlowKey();
        String normalType = (inbound ? FlowType.NORMAL_INBOUND : FlowType.NORMAL_OUTBOUND).getCode();
        // 1. 保留一般审批候选及不可选时的说明
        List<StockAdjustCheckDto.FlowOption> options = new ArrayList<>();
        // 追加目标池配置的一般审批流程候选
        addFlowOption(options, stock, normalId, normalKey, normalType, true, failures, excel);
        String normalFailure = null;
        try {
            // Excel 的一般流程需要进入人工审批
            requireExcelFlow(normalId, normalKey, stock.getStockCode(), false, excel);
        } catch (BizException ex) {
            normalFailure = ex.getMessage();
            StockAdjustCheckDto.FlowOption normal = options.get(0);
            normal.setSelectable(false);
            normal.setUnmatchReasons(Collections.singletonList(normalFailure));
        }

        if (!failures.isEmpty()) {
            // 保留不可选的一般候选及业务原因，阻断行无需匹配批量流程
            return options;
        }

        // 2. 批量流程可按配置直通或进入人工审批时优先推荐
        AdjustCheckDto.FlowOption configured = AssetExcelFlowOptionHelper.resolveConfiguredBatchFlow(pool, mode, flowMapper, excel);
        if (configured != null) {
            try {
                // 批量候选同样检查发布状态和实际审批路径
                requireExcelFlow(configured.getFlowId(), configured.getFlowKey(), stock.getStockCode(), true, excel);
                StockAdjustCheckDto.FlowOption batch = new StockAdjustCheckDto.FlowOption();
                BeanUtils.copyProperties(configured, batch);
                batch.setSelectable(failures.isEmpty());
                options.get(0).setRecommended(false);
                options.add(0, batch);
                return options;
            } catch (BizException ex) {
                if (normalFailure != null) {
                    failures.add("目标池批量审批流程不可用：" + ex.getMessage());
                }
            }
        }
        if (normalFailure != null) {
            failures.add(normalFailure);
        }
        return options;
    }

    /**
     * 读取本轮 Excel 或批量校验共用的投资池、关系和操作权限
     *
     * 执行顺序：
     * 1. 读取池配置和关系，普通用户分别查询调整权限与 Excel 导入权限
     *
     * @param userId 当前操作用户 ID
     * @return 本轮用于股票校验的数据缓存
     */
    AssetExcelCheckData loadExcelCheckData(String userId) {
        Map<Long, InvestmentPoolBo> pools = investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        if (AdminUserIdUtil.isAdminUser(userId)) {
            return new AssetExcelCheckData(pools, stockPoolAdjustMapper.queryAllPoolRelationList(),
                    pools.keySet(), pools.keySet());
        }
        // 解析非管理员用户 ID 后分别查询调整权限与 Excel 导入权限
        Long parsedUserId = parseUserId(userId);
        // 查询用户具备调整权限的投资池
        Set<Long> adjustable = queryAdjustablePoolIds(parsedUserId);
        // 查询用户具备 Excel 导入权限的投资池
        Set<Long> importable = queryExcelImportablePoolIds(parsedUserId);
        return new AssetExcelCheckData(pools, stockPoolAdjustMapper.queryAllPoolRelationList(), adjustable, importable);
    }

    /**
     * 补充整批代码的在池、在途和提交时需要核对的近期申请
     *
     * 执行顺序：
     * 1. 每批最多读取 1000 个代码的在池、在途记录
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
            data.addStates(stockPoolAdjustMapper.queryExcelStateList(
                    keys.subList(offset, Math.min(offset + 1000, keys.size())), userId, recentSince));
        }
    }

    /**
     * 原子提交服务器导入来源组，关系开关只由持久化 optionJson 提供
     *
     * 执行顺序：
     * 1. 整批主档按主键统一锁定，不允许边写边校验
     * 2. 统一检查所有来源组的目标池是否存在
     *
     * @param requests 各股票完整的手工及关系项申请
     * @param allowLinkMutex 是否启用联动和互斥调整
     * @return 股票调库提交列表
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public List<StockAdjustSubmitDto> addExcelImportAdjustLogList(List<StockPoolAdjustSubmitReq> requests,
                                                                boolean allowLinkMutex) {
        // 旧接口提交整组关系，只有分页勾选入口携带部分关系项
        return addExcelImportAdjustLogList(requests, allowLinkMutex, false);
    }

    /**
     * 复核并批量提交股票 Excel 的已选来源组
     *
     * 执行顺序：
     * 1. 检查申请内容和跨组冲突，按主键锁定股票主档并检查目标池
     * 2. 按操作人批量读取状态和近期申请，完成所选项和来源流程的复核
     * 3. 分批写入调库日志与初始审批步骤
     *
     * @param requests 服务器根据校验快照构造的请求
     * @param allowLinkMutex 本批允许联动与互斥
     * @param allowPartialRelations 分页提交时允许只勾选部分配套项
     * @return 按来源组返回的审批申请结果
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public List<StockAdjustSubmitDto> addExcelImportAdjustLogList(List<StockPoolAdjustSubmitReq> requests,
            boolean allowLinkMutex, boolean allowPartialRelations) {
        if (requests == null || requests.isEmpty()) {
            throw new BizException("至少提交一个股票 Excel 导入分组");
        }
        // 1. 检查申请与跨组冲突，再锁定主档并核对目标池
        Set<String> targets = new HashSet<>();
        for (StockPoolAdjustSubmitReq req : requests) {
            // 写入前校验专属渠道类型与必填字段
            validateSubmitRequest(req, false, true);
            for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
                if (!targets.add(req.getStockCode() + "|" + item.getTargetPoolId())) {
                    throw new BizException("不同来源组不能调整相同股票和投资池");
                }
                if ((item.getReportFileIndexes() != null && !item.getReportFileIndexes().isEmpty())
                        || (item.getMaterialFileIndexes() != null && !item.getMaterialFileIndexes().isEmpty())
                        || (item.getReportSourceAttachmentIds() != null && !item.getReportSourceAttachmentIds().isEmpty())
                        || (item.getMaterialSourceAttachmentIds() != null && !item.getMaterialSourceAttachmentIds().isEmpty())) {
                    throw new BizException("股票 Excel 导入不支持报告或材料附件");
                }
            }
        }
        // 按主键顺序锁定整批股票并读取当前评级
        Map<String, StockInfoDto> stocks = lockStockList(requests.stream()
                .map(StockPoolAdjustSubmitReq::getStockCode).collect(Collectors.toList()), true);
        // 一次核对所有实际提交的目标池是否存在
        checkTargetPoolsExist(requests.stream().flatMap(req -> req.getItems().stream())
                .map(StockPoolAdjustSubmitReq.AdjustItem::getTargetPoolId).collect(Collectors.toList()));
        // 2. 按操作人批量读取状态，完成各来源组复核
        Map<String, Set<String>> codesByUser = requests.stream().collect(Collectors.groupingBy(
                StockPoolAdjustSubmitReq::getAdjusterId, Collectors.mapping(StockPoolAdjustSubmitReq::getStockCode, Collectors.toSet())));
        Map<String, AssetExcelCheckData> excelByUser = new HashMap<>();
        Date recentSince = new Date(System.currentTimeMillis() - 30000L);
        for (Map.Entry<String, Set<String>> entry : codesByUser.entrySet()) {
            AssetExcelCheckData excel = loadExcelCheckData(entry.getKey());
            loadExcelStates(excel, entry.getValue(), entry.getKey(), recentSince);
            excelByUser.put(entry.getKey(), excel);
        }
        List<PreparedSubmit> prepared = new ArrayList<>();
        for (StockPoolAdjustSubmitReq req : requests) {
            AssetExcelCheckData excel = excelByUser.get(req.getAdjusterId());
            // 按本轮规则核对勾选的配套项仍在有效关系中
            validateExcelRelations(req, allowLinkMutex, allowPartialRelations, stocks, excel);
            // 全部请求复核完成前不写日志、步骤或池状态
            prepared.add(prepareSubmit(req, stocks, false, true, excel));
        }
        // 3. 批量写入已复核的股票申请和初始审批步骤
        return saveExcelPrepared(prepared, false, excelByUser);
    }

    /**
     * 复核本来源的已选流程和有效关系集合
     *
     * 执行顺序：
     * 1. 取得已勾选的主项，只有配套项被选中时使用快照中的原主项
     * 2. 重新展开来源组并检查双权限、报告和一般流程
     * 3. 核对实际勾选的关系项仍在有效集合中，再核对选用的流程
     *
     * @param req 股票调库申请及调整明细
     * @param allowRelations 上传时是否允许联动和互斥
     * @param allowPartialRelations 是否按分页勾选范围提交部分关系项
     * @param stocks 本轮已经锁定并补充评级的股票主档
     * @param excel 本轮已经读取的池和审批状态
     */
    private void validateExcelRelations(StockPoolAdjustSubmitReq req, boolean allowRelations, boolean allowPartialRelations,
                                        Map<String, StockInfoDto> stocks, AssetExcelCheckData excel) {
        // 1. 从实际勾选和来源快照确定本组主项
        List<StockPoolAdjustSubmitReq.AdjustItem> manual = req.getItems().stream()
                .filter(item -> ITEM_MANUAL.equals(item.getItemTag())).collect(Collectors.toList());
        StockPoolAdjustSubmitReq.AdjustItem primary = allowPartialRelations && manual.isEmpty()
                ? req.getExcelSourcePrimary() : manual.size() == 1 ? manual.get(0) : null;
        if (primary == null) {
            throw new BizException("股票 Excel 缺少有效的来源主项");
        }
        StockAdjustCheckReq check = new StockAdjustCheckReq();
        check.setStockCode(req.getStockCode());
        StockAdjustCheckReq.CheckItem source = new StockAdjustCheckReq.CheckItem();
        source.setTargetPoolId(primary.getTargetPoolId());
        source.setAdjustMode(primary.getAdjustMode());
        check.setItems(Collections.singletonList(source));
        // 2. 主档锁内重新复核双权限、报告和可用审批流程
        StockAdjustCheckDto result = checkExcelImportAdjust(check, req.getAdjusterId(), stocks, excel);
        StockAdjustCheckDto.CheckResultItem main = result.getItems().stream()
                .filter(item -> ITEM_MANUAL.equals(item.getItemTag())).findFirst()
                .orElseThrow(() -> new BizException("股票导入复核缺少主项"));
        if (!main.isCanAdjust()) {
            throw new BizException(String.join("；", main.getFailReasons()));
        }
        Map<String, StockAdjustCheckDto.CheckResultItem> expected = result.getItems().stream()
                .filter(item -> item.isCanAdjust() && (allowRelations || ITEM_MANUAL.equals(item.getItemTag())))
                .collect(Collectors.toMap(item -> item.getTargetPoolId() + "|" + item.getAdjustMode() + "|" + item.getItemTag(), item -> item));
        Set<String> actual = new HashSet<>();
        // 3. 按服务端来源组核对已选关系项和主项流程
        String group = requireGroupKey(primary);
        for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            String key = item.getTargetPoolId() + "|" + item.getAdjustMode() + "|" + item.getItemTag();
            if (!group.equals(item.getAdjustGroupKey()) || !expected.containsKey(key) || !actual.add(key)) {
                throw new BizException("股票导入关系项已变化或来源不符，请重新校验");
            }
        }
        if (!allowPartialRelations && actual.size() != expected.size()) {
            throw new BizException("股票导入有效关系项已变化，请重新校验");
        }
        boolean allowed = main.getFlowOptions().stream().anyMatch(option -> option.isSelectable()
                && Objects.equals(option.getFlowId(), primary.getFlowId())
                && Objects.equals(option.getFlowKey(), primary.getFlowKey())
                && Objects.equals(option.getFlowType(), primary.getFlowType()));
        if (!allowed) {
            throw new BizException("股票 Excel 所选的一般或批量审批流程已失效，请重新校验");
        }
    }

    /**
     * 统一校验 Excel 人员或角色权限，管理员沿用既有口径
     *
     * 执行顺序：
     * 1. 校验操作人并读取实际角色
     * 2. 查询用户角色ID列表
     * 3. 按类型查询权限列表
     *
     * @param userId 当前用户 ID 字符串
     * @param poolId 目标投资池 ID
     */
    void validateExcelImportPermission(String userId, Long poolId) {
        if (AdminUserIdUtil.isAdminUser(userId)) {
            return;
        }
        // 校验操作人并读取实际角色
        Long id = parseUserId(userId);
        Set<Long> roles = new HashSet<>(investmentPoolMapper.queryUserRoleIdList(id));
        for (PoolPermissionBo permission : investmentPoolMapper.queryPermissionListByType(PermissionType.EXCEL_IMPORTABLE.getCode())) {
            if (poolId.equals(permission.getPoolId()) && permission.getHandlerId() != null
                    && ((HandlerType.USER.getCode().equals(permission.getHandlerType()) && id.equals(permission.getHandlerId()))
                    || (HandlerType.ROLE.getCode().equals(permission.getHandlerType()) && roles.contains(permission.getHandlerId())))) {
                return;
            }
        }
        throw new BizException("当前用户无权对投资池[" + poolId + "]进行 Excel 导入");
    }

    /**
     * 检查股票 Excel 已发布流程的初始路由
     *
     * 执行顺序：
     * 1. 读取已发布版本并核对流程 Key
     * 2. 沿初始路由查找人工审批节点或批量流程的结束节点
     *
     * @param id 流程定义主键
     * @param key 流程配置中的 Key
     * @param stockCode 当前股票代码，用于定位当前股票
     * @param allowDirect 是否允许批量流程按初始路由直接结束
     * @param cache 本轮批量或 Excel 提交预加载的共享缓存，为空时实时查库
     * @return 已加载的审批流程快照
     */
    private FlowSnapshot requireExcelFlow(Long id, String key, String stockCode, boolean allowDirect,
                                          AssetExcelCheckData cache) {
        // 1. 读取已发布版本并核对流程 Key
        FlowSnapshot snapshot = buildFlowSnapshot(id, stockCode, cache);
        if (snapshot == null || key == null || !key.equals(snapshot.definition.getFlowKey())) {
            throw new BizException("目标池审批流程未配置、未发布或配置不完整");
        }
        // 2. 沿初始路由查找人工审批节点或批量流程的结束节点
        FlowNodeBo node = findNode(snapshot.nodes, NodeType.START.getCode());
        Set<Long> visited = new HashSet<>();
        while (node != null && node.getId() != null && visited.add(node.getId())) {
            // 沿实际提交路由查找人工待办，孤立或仅驳回可达节点不算初始审批
            node = findNextNode(snapshot, node);
            if (node == null) {
                break;
            }
            if (NodeType.END.getCode().equals(node.getNodeType())) {
                if (allowDirect) {
                    return snapshot;
                }
                break;
            }
            if (!NodeType.APPROVAL.getCode().equals(node.getNodeType())) {
                continue;
            }
            NodeApprovalConfigBo config = snapshot.configMap.get(node.getId());
            // 自动和 O32 节点不算人工待办
            boolean auto = isSystemAutoApproval(config);
            // 发起人提交节点不算实际审批
            boolean submit = config != null && ApprovalStrategy.INITIATOR.getCode().equals(config.getApprovalStrategy())
                    // 判断流程节点是否存在指定动作的后续连线
                    && hasOutgoingRouteAction(snapshot, node, ProcessAction.SUBMIT.getCode());
            if (!auto && !submit) {
                return snapshot;
            }
        }
        throw new BizException(allowDirect ? "股票 Excel 批量流程无法进入人工审批或直接结束"
                : "股票 Excel 一般流程必须包含实际人工审批节点");
    }

    /**
     * 提交不含本地文件的股票调库申请
     *
     * 执行顺序：
     * 1. 提交股票调库日志与初始步骤
     *
     * @param req 股票调库申请及调整明细
     * @return 股票调库申请提交结果
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public StockAdjustSubmitDto addAdjustLog(StockPoolAdjustSubmitReq req) {
        // 按无本地上传文件的方式保存股票调库申请
        return addAdjustLogInternal(req, null);
    }

    /**
     * 提交含 multipart 文件的股票调库申请
     *
     * 执行顺序：
     * 1. 解析前端 FormData 字段 {@code originalFileNameListJson}（JSON 数组字符串）
     * 2. 创建本次提交的文件上下文（无前端原始文件名列表）
     * 3. 将上传文件随股票调库申请一并提交
     *
     * @param req 股票调库申请及调整明细
     * @param files 本次上传的附件文件
     * @param originalFileNameListJson 前端提供的原始文件名列表
     * @return 股票调库申请提交结果
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public StockAdjustSubmitDto addAdjustLog(StockPoolAdjustSubmitReq req, List<MultipartFile> files,
                                             String originalFileNameListJson) {
        List<String> names = sysAttachmentService.parseOriginalFileNameListJson(originalFileNameListJson);
        SysAttachmentService.SubmissionFiles submissionFiles = sysAttachmentService.createSubmissionFiles(
                files, req.getAdjusterId(), names);
        // 将上传文件随股票调库申请一并提交
        return addAdjustLogInternal(req, submissionFiles);
    }

    /**
     * 原子提交股票批量申请，锁定股票主档并完成目标池和业务复核后才写入
     *
     * 执行顺序：
     * 1. 保证整批本地文件和其他材料共享，同股票研究来源覆盖完整关系组
     * 2. 一次按主档主键顺序锁定整批股票
     * 3. 逐组复核前统一检查全批目标池是否存在
     *
     * @param requests 各股票完整的手工及关系项申请
     * @param submissionFiles 整批共用的物理上传文件上下文
     * @return 各股票独立的批次及调库日志 ID
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public List<StockAdjustSubmitDto> addBatchAdjustLogList(List<StockPoolAdjustSubmitReq> requests,
                                                           SysAttachmentService.SubmissionFiles submissionFiles) {
        if (requests == null || requests.isEmpty()) {
            throw new BizException("至少提交一组股票批量调整申请");
        }
        Set<String> codes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (StockPoolAdjustSubmitReq req : requests) {
            if (req == null || req.getStockCode() == null || req.getStockCode().trim().isEmpty()) {
                throw new BizException("股票批量调整的股票代码不能为空");
            }
            if (!codes.add(req.getStockCode().trim())) {
                throw new BizException("股票批量调整存在重复股票：" + req.getStockCode());
            }
            // 批量渠道由服务端赋值，单笔公开入口仍只接收手工调整
            req.setAdjustType("手动批量调整");
            // 在取得主档锁前确认每只股票提交字段合法
            validateSubmitRequest(req, true);
            int manualCount = 0;
            for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
                if (ITEM_MANUAL.equals(item.getItemTag())) {
                    manualCount++;
                    String expectedType = AdjustMode.IN.getCode().equals(item.getAdjustMode())
                            ? FlowType.NORMAL_INBOUND.getCode() : FlowType.NORMAL_OUTBOUND.getCode();
                    if (!expectedType.equals(item.getFlowType())) {
                        throw new BizException("股票批量调整只能使用一般审批流程：" + req.getStockCode());
                    }
                } else if (item.getFlowType() != null
                        && !FlowType.NORMAL_INBOUND.getCode().equals(item.getFlowType())
                        && !FlowType.NORMAL_OUTBOUND.getCode().equals(item.getFlowType())) {
                    throw new BizException("股票批量关系项不能使用快速或批量审批流程：" + req.getStockCode());
                }
                if (submissionFiles == null && ((item.getReportFileIndexes() != null && !item.getReportFileIndexes().isEmpty())
                        || (item.getMaterialFileIndexes() != null && !item.getMaterialFileIndexes().isEmpty()))) {
                    throw new BizException("股票批量申请包含本地文件索引，请通过 multipart 同时上传对应文件");
                }
                // 在任何日志写入前复核上传索引与材料来源，保持全批预检无副作用
                sysAttachmentService.validateSubmissionFileIndexes(submissionFiles, item.getReportFileIndexes());
                sysAttachmentService.validateSubmissionFileIndexes(submissionFiles, item.getMaterialFileIndexes());
                sysAttachmentService.validateCreditReportSources(item.getMaterialSourceAttachmentIds(), false);
            }
            if (manualCount != 1) {
                throw new BizException("股票批量每组必须包含且仅包含一条手工调整项：" + req.getStockCode());
            }
        }
        // 1. 保证整批本地文件和其他材料共享，同股票研究来源覆盖完整关系组
        validateBatchSharedMaterials(requests);
        // 2. 一次按主档主键顺序锁定整批股票
        Map<String, StockInfoDto> lockedStocks = lockStockList(new ArrayList<>(codes));
        // 3. 逐组复核前统一检查全批目标池是否存在，并按操作人批量预加载配置与状态缓存
        checkTargetPoolsExist(requests.stream().flatMap(req -> req.getItems().stream())
                .map(StockPoolAdjustSubmitReq.AdjustItem::getTargetPoolId).collect(Collectors.toList()));
        Map<String, Set<String>> codesByUser = requests.stream().collect(Collectors.groupingBy(
                StockPoolAdjustSubmitReq::getAdjusterId, Collectors.mapping(StockPoolAdjustSubmitReq::getStockCode, Collectors.toSet())));
        Map<String, AssetExcelCheckData> dataByUser = new HashMap<>();
        Date recentSince = new Date(System.currentTimeMillis() - 30000L);
        for (Map.Entry<String, Set<String>> entry : codesByUser.entrySet()) {
            AssetExcelCheckData data = loadExcelCheckData(entry.getKey());
            loadExcelStates(data, entry.getValue(), entry.getKey(), recentSince);
            dataByUser.put(entry.getKey(), data);
        }
        List<PreparedSubmit> preparedRequests = new ArrayList<>();
        for (StockPoolAdjustSubmitReq req : requests) {
            // 先完成所有分组的股票、关系、权限、报告和一般流程复核
            preparedRequests.add(prepareSubmit(req, lockedStocks, true, false, dataByUser.get(req.getAdjusterId())));
        }
        // 4. 分批批量写入日志与初始步骤，再绑定共享附件并处理直通终审
        return saveBatchPrepared(preparedRequests, submissionFiles, dataByUser);
    }

    /**
     * 批量写入股票手动批量调库的日志、初始审批步骤并绑定共享附件
     *
     * 执行顺序：
     * 1. 为每组生成批次号、日志并批量插入日志回填主键
     * 2. 为各日志绑定共享上传文件及个股研究报告来源
     * 3. 生成并批量写入初始审批步骤，如有直通批次则触发原子终审落池
     *
     * @param requests 已完成复核的批量股票申请
     * @param submissionFiles 整批共用的物理上传文件上下文，可为空
     * @param dataByUser 按操作人缓存的本轮数据，供处理人解析复用角色缓存
     * @return 与请求顺序一致的批量提交结果
     */
    private List<StockAdjustSubmitDto> saveBatchPrepared(List<PreparedSubmit> requests,
                                                         SysAttachmentService.SubmissionFiles submissionFiles,
                                                         Map<String, AssetExcelCheckData> dataByUser) {
        List<List<StockAdjustLogBo>> logsByRequest = new ArrayList<>();
        List<StockAdjustLogBo> logs = new ArrayList<>();
        List<StockPoolAdjustSubmitReq.AdjustItem> itemsByLog = new ArrayList<>();
        List<String> adjustersByLog = new ArrayList<>();
        List<StockAdjustStepBo> steps = new ArrayList<>();
        Map<String, StockAdjustLogBo> mainByBatch = new HashMap<>();
        List<String> directBatches = new ArrayList<>();
        // 1. 组装全部日志和初始审批步骤
        for (PreparedSubmit prepared : requests) {
            StockPoolAdjustSubmitReq req = prepared.req;
            AssetExcelCheckData cache = dataByUser == null ? null : dataByUser.get(req.getAdjusterId());
            List<StockAdjustLogBo> requestLogs = new ArrayList<>();
            logsByRequest.add(requestLogs);
            Map<String, String> batchByGroup = new LinkedHashMap<>();
            for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
                // 读取当前明细所属手工调整分组标识
                String groupKey = requireGroupKey(item);
                // 按分组复用或生成唯一调库批次号
                String batchNo = batchByGroup.computeIfAbsent(groupKey, key -> generateBatchNo());
                FlowSnapshot snapshot = prepared.snapshotByGroup.get(groupKey);
                // 按股票主档与目标池配置构造待落库的调库日志
                StockAdjustLogBo log = buildAdjustLog(req, prepared.stock, item, prepared.manualByGroup.get(groupKey),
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
                        directBatches.add(batchNo);
                    }
                }
            }
        }
        // 2. 分批批量写入调库日志并回填主键 ID
        for (int offset = 0; offset < logs.size(); offset += 1000) {
            List<StockAdjustLogBo> chunk = logs.subList(offset, Math.min(offset + 1000, logs.size()));
            if (stockPoolAdjustMapper.addExcelAdjustLogList(chunk) != chunk.size()
                    || chunk.stream().anyMatch(log -> log.getId() == null)) {
                throw new BizException("股票批量调库记录写入失败");
            }
        }
        // 3. 绑定每条日志的上传附件及个股研究报告来源
        for (int index = 0; index < logs.size(); index++) {
            bindAttachments(logs.get(index).getId(), itemsByLog.get(index), submissionFiles, adjustersByLog.get(index));
        }
        // 4. 回填主项日志 ID 并分批批量写入初始审批步骤
        for (StockAdjustStepBo step : steps) {
            step.setAdjustLogId(mainByBatch.get(step.getAdjustBatchNo()).getId());
        }
        for (int offset = 0; offset < steps.size(); offset += 1000) {
            List<StockAdjustStepBo> chunk = steps.subList(offset, Math.min(offset + 1000, steps.size()));
            if (stockPoolAdjustMapper.addExcelAdjustStepList(chunk) != chunk.size()) {
                throw new BizException("股票批量调库审批步骤写入失败");
            }
        }
        // 5. 若存在初始即结束的直通批次，逐批原子终审并落池
        for (String batchNo : directBatches) {
            finishApprovedBatch(batchNo);
        }
        List<StockAdjustSubmitDto> results = new ArrayList<>();
        for (List<StockAdjustLogBo> requestLogs : logsByRequest) {
            StockAdjustSubmitDto result = new StockAdjustSubmitDto();
            result.setAdjustLogIds(requestLogs.stream().map(StockAdjustLogBo::getId).collect(Collectors.toList()));
            result.setAdjustBatchNos(requestLogs.stream().map(StockAdjustLogBo::getAdjustBatchNo).distinct().collect(Collectors.toList()));
            results.add(result);
        }
        return results;
    }

    /**
     * 校验批量共享材料和股票分组引用一致，避免关系项材料缺失或串组
     *
     * 执行顺序：
     * 1. 以第一条明细为整批共享材料的基准，以每组第一条明细为个股材料的基准
     * 2. 逐条核对共享和个股材料的附件索引，发现不一致时拒绝提交
     *
     * @param requests 各股票完整的手工及关系项申请
     */
    private void validateBatchSharedMaterials(List<StockPoolAdjustSubmitReq> requests) {
        StockPoolAdjustSubmitReq.AdjustItem shared = requests.get(0).getItems().get(0);
        for (StockPoolAdjustSubmitReq req : requests) {
            StockPoolAdjustSubmitReq.AdjustItem stockMaterial = req.getItems().get(0);
            for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
                // 按集合比较整批本地上传和其他材料，允许引用顺序不同
                if (!sameAttachmentSelections(shared.getReportFileIndexes(), item.getReportFileIndexes())
                        // 空列表与未选择同义，附件来源及索引继续沿用公共服务的去重口径
                        || !sameAttachmentSelections(shared.getMaterialFileIndexes(), item.getMaterialFileIndexes())
                        // 空列表与未选择同义，附件来源及索引继续沿用公共服务的去重口径
                        || !sameAttachmentSelections(shared.getMaterialSourceAttachmentIds(), item.getMaterialSourceAttachmentIds())) {
                    throw new BizException("股票批量申请的本地文件和其他材料必须整批共享：" + req.getStockCode());
                }
                // 研究报告来源只在对应股票内共享，不允许遗漏同组关系项
                if (!sameAttachmentSelections(stockMaterial.getReportSourceAttachmentIds(), item.getReportSourceAttachmentIds())) {
                    throw new BizException("同一股票完整调库分组的研究报告引用必须一致：" + req.getStockCode());
                }
            }
        }
    }

    /**
     * 空列表与未选择同义，附件来源及索引继续沿用公共服务的去重口径
     *
     * 执行顺序：
     * 1. 把两组附件选择分别去重，空值转换为空集合
     * 2. 比较两组选择是否相同
     *
     * @param <T> 参与比较的附件选择项类型
     * @param left 第一组附件选择
     * @param right 第二组附件选择
     * @return true=两组按来源及索引去重后的附件选择相同，false=两组附件选择不同
     */
    private <T> boolean sameAttachmentSelections(List<T> left, List<T> right) {
        Set<T> leftSet = left == null ? Collections.emptySet() : new HashSet<>(left);
        Set<T> rightSet = right == null ? Collections.emptySet() : new HashSet<>(right);
        return leftSet.equals(rightSet);
    }

    /**
     * 提交股票调库日志与初始步骤
     *
     * 执行顺序：
     * 1. 先校验提交级必填字段，避免无效请求获取主档锁
     * 2. 取得股票主档锁，在任何股票日志或步骤写入前取得
     * 3. 完成全部股票、权限、目标池、报告及流程复核并固定写入上下文
     * 4. 将已通过复核的单笔申请写入股票专属运行表
     *
     * @param req 股票调库申请及调整明细
     * @param submissionFiles 已校验的上传文件上下文，可为空
     * @return 股票调库申请提交结果
     */
    private StockAdjustSubmitDto addAdjustLogInternal(StockPoolAdjustSubmitReq req,
                                                      SysAttachmentService.SubmissionFiles submissionFiles) {
        // 1. 先校验提交级必填字段，避免无效请求获取主档锁
        validateSubmitRequest(req);
        // 2. 取得股票主档锁，在任何股票日志或步骤写入前取得
        Map<String, StockInfoDto> lockedStocks = lockStockList(Collections.singletonList(req.getStockCode()));
        // 3. 完成全部股票、权限、目标池、报告及流程复核并固定写入上下文
        PreparedSubmit prepared = prepareSubmit(req, lockedStocks);
        if (submissionFiles == null && req.getItems().stream().anyMatch(item ->
                (item.getReportFileIndexes() != null && !item.getReportFileIndexes().isEmpty())
                || (item.getMaterialFileIndexes() != null && !item.getMaterialFileIndexes().isEmpty()))) {
            throw new BizException("本地文件必须通过 multipart 提交");
        }
        // 4. 将已通过复核的单笔申请写入股票专属运行表
        return submitPrepared(prepared, submissionFiles);
    }

    /**
     * 复核股票申请并固定主档、投资池与一般流程快照，不写运行表
     *
     * 执行顺序：
     * 1. 按普通股票调库入口复核申请和锁定的主档，准备投资池与流程快照
     *
     * @param req 待提交股票申请
     * @param lockedStocks 按主档主键顺序取得锁后的当前股票信息
     * @return 全部复核通过的提交上下文
     */
    private PreparedSubmit prepareSubmit(StockPoolAdjustSubmitReq req, Map<String, StockInfoDto> lockedStocks) {
        // 单笔仍沿用仅手工申请的字段约束
        return prepareSubmit(req, lockedStocks, false);
    }

    /**
     * 按单笔或服务端批量渠道完成相同业务复核，不写运行表
     *
     * 执行顺序：
     * 1. 复用传入的批量数据复核股票申请，沿用普通调库的处理规则
     *
     * @param req 股票调库申请及调整明细
     * @param lockedStocks 按主档主键顺序取得锁后的当前股票信息
     * @param batch 是否批次
     * @return 全部复核通过的提交上下文
     */
    private PreparedSubmit prepareSubmit(StockPoolAdjustSubmitReq req, Map<String, StockInfoDto> lockedStocks,
                                         boolean batch) {
        // 单笔与手选批量保留完整关系规则
        return prepareSubmit(req, lockedStocks, batch, false, null);
    }

    /**
     * Excel 按服务器有效关系集合复核，其余渠道保留原约束
     *
     * 执行顺序：
     * 1. 检查申请参数及已锁定的股票主档
     * 2. 检查目标池和准入条件，其他入口沿用原有的完整关系校验
     * 3. 按同组实际选用的一般流程构建快照，单独提交配套项时使用原主项流程
     *
     * @param req 股票调库申请及调整明细
     * @param lockedStocks 按主档主键顺序取得锁后的当前股票信息
     * @param batch 是否批次
     * @param excelImport 是否Excel 导入
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     * @return 全部复核通过的提交上下文
     */
    private PreparedSubmit prepareSubmit(StockPoolAdjustSubmitReq req, Map<String, StockInfoDto> lockedStocks,
                                         boolean batch, boolean excelImport, AssetExcelCheckData excel) {
        // 1. 校验调库申请的提交级必填字段
        validateSubmitRequest(req, batch, excelImport);
        // 核对已锁定的股票当前仍可调库
        StockInfoDto stock = requireLoadedStock(req.getStockCode(), lockedStocks, !excelImport);
        // 2. 核对实际提交池和准入条件
        if (!excelImport && excel == null) {
            // 常规单笔入口在提交主档锁内确认目标投资池仍有效（批量入口已整批核对一次）
            checkTargetPoolsExist(req.getItems().stream()
                    .map(StockPoolAdjustSubmitReq.AdjustItem::getTargetPoolId).collect(Collectors.toList()));
        }
        Map<Long, InvestmentPoolBo> poolMap = excel != null ? excel.pools : investmentPoolMapper.queryPoolList().stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> currentPoolIds = excel != null ? excel.currentPools(stock.getStockCode())
                : new HashSet<>(stockPoolAdjustMapper.queryStockCurrentPoolIdList(stock.getStockCode()));
        List<PoolRelationBo> relations = excel != null ? excel.relations : stockPoolAdjustMapper.queryAllPoolRelationList();
        // 用最新业务数据复核实际提交项
        validateSubmitItems(req, stock, poolMap, currentPoolIds, relations, excel, excelImport);
        if (!excelImport) {
            // Excel 已按固定关系选项复核，其他渠道必须提交完整展开项
            validateSubmittedRelations(req, stock, poolMap, currentPoolIds, relations);
        }

        // 3. 确认各来源组使用的主项及审批流程
        Map<String, StockPoolAdjustSubmitReq.AdjustItem> manualByGroup = new HashMap<>();
        for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            if (ITEM_MANUAL.equals(item.getItemTag())) {
                // 校验手工调整项的分组标识并建立分组索引
                manualByGroup.put(requireGroupKey(item), item);
            }
        }
        StockPoolAdjustSubmitReq.AdjustItem sourcePrimary = req.getExcelSourcePrimary();
        if (excelImport && sourcePrimary != null) {
            // 按分组登记只提供流程的原主项
            manualByGroup.put(requireGroupKey(sourcePrimary), sourcePrimary);
        }
        Map<String, FlowSnapshot> snapshotByGroup = new HashMap<>();
        for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            // 以分组标识匹配选中的主项或提供默认流程的原主项
            String groupKey = requireGroupKey(item);
            StockPoolAdjustSubmitReq.AdjustItem manual = manualByGroup.get(groupKey);
            if (manual == null) {
                throw new BizException("每个调库分组必须包含一条手工调整项");
            }
            if (!snapshotByGroup.containsKey(groupKey)) {
                // 在写入前固定来源组使用的已发布流程快照
                FlowSnapshot snapshot = excelImport
                        // 核对 Excel 所选流程的初始路由
                        ? requireExcelFlow(manual.getFlowId(), manual.getFlowKey(), stock.getStockCode(),
                                AssetExcelFlowOptionHelper.isBatchFlow(manual.getFlowType()), excel)
                        // 构建已发布流程快照
                        : buildFlowSnapshot(manual.getFlowId(), stock.getStockCode(), excel);
                if (snapshot == null) {
                    // 读取主项目标池以定位流程不可用的业务错误
                    InvestmentPoolBo pool = requirePool(poolMap, manual.getTargetPoolId());
                    throw new BizException("目标投资池的一般审批流程未发布或不可用：" + pool.getPoolName());
                }
                // 确认流程具备起始节点，避免后续写入阶段才发现配置残缺
                if (findNode(snapshot.nodes, NodeType.START.getCode()) == null) {
                    throw new BizException("一般审批流程缺少开始节点");
                }
                snapshotByGroup.put(groupKey, snapshot);
            }
        }
        return new PreparedSubmit(req, stock, poolMap, manualByGroup, snapshotByGroup);
    }

    /**
     * 使用已复核上下文保存股票日志、审批快照、初始步骤和附件
     *
     * 执行顺序：
     * 1. 按普通调库入口写入复核后的股票申请及附件
     *
     * @param prepared 已完成全部复核的股票申请
     * @param submissionFiles 已校验的上传文件上下文，可为空
     * @return 股票调库提交结果
     */
    private StockAdjustSubmitDto submitPrepared(PreparedSubmit prepared,
                                               SysAttachmentService.SubmissionFiles submissionFiles) {
        StockPoolAdjustSubmitReq req = prepared.req;
        Map<String, String> batchByGroup = new LinkedHashMap<>();
        Map<String, StockAdjustLogBo> primaryByGroup = new LinkedHashMap<>();
        List<Long> logIds = new ArrayList<>();
        for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            // 先保存整组日志与附件，避免快速流程终审漏掉后续关系项
            String groupKey = requireGroupKey(item);
            // 同组首次保存时生成独立股票调库批次号，后续关系项共用
            String batchNo = batchByGroup.computeIfAbsent(groupKey, key -> generateBatchNo());
            // 汇总股票主档、主项及流程快照，构建当前调库日志
            StockAdjustLogBo log = buildAdjustLog(req, prepared.stock, item, prepared.manualByGroup.get(groupKey),
                    prepared.poolMap.get(item.getTargetPoolId()), prepared.poolMap, batchNo,
                    prepared.snapshotByGroup.get(groupKey));
            if (stockPoolAdjustMapper.addAdjustLog(log) != 1 || log.getId() == null) {
                throw new BizException("股票调库记录写入失败");
            }
            logIds.add(log.getId());
            // 单笔股票调库提交时写入股票信息与评级快照，批量及 Excel 导入不写快照
            stockPoolAdjustMapper.addAdjustStockSnapshot(
                    buildAdjustStockSnapshot(prepared.stock, log.getId(), req.getAdjusterId(), log.getSubmitTime()));
            // 上传附件与报告引用均绑定到具体调整记录
            bindAttachments(log.getId(), item, submissionFiles, req.getAdjusterId());
            if (ITEM_MANUAL.equals(item.getItemTag())) {
                primaryByGroup.put(groupKey, log);
            }
        }
        for (Map.Entry<String, StockAdjustLogBo> entry : primaryByGroup.entrySet()) {
            StockAdjustLogBo log = entry.getValue();
            // 只有手工主项创建流程步骤，整组共享其审批结果
            boolean finished = createInitialSteps(log.getId(), log.getAdjustBatchNo(),
                    prepared.snapshotByGroup.get(entry.getKey()), req.getAdjusterId(), req.getAdjusterName(),
                    stockPoolAdjustMapper::addAdjustStep, null);
            if (finished) {
                // 无待办快速流程已到结束节点，原子终审并落整组投资池
                finishApprovedBatch(log.getAdjustBatchNo());
            }
        }
        StockAdjustSubmitDto dto = new StockAdjustSubmitDto();
        dto.setAdjustLogIds(logIds);
        dto.setAdjustBatchNos(new ArrayList<>(batchByGroup.values()));
        return dto;
    }

    /**
     * 根据本次单笔调库锁定的股票主档与评级构建股票信息快照
     *
     * 执行顺序：
     * 1. 复制股票主档与最近两次评级字段至快照实体
     * 2. 回填调库日志 ID、提交人、提交时间与有效删除标记
     *
     * @param stock 本次锁定的股票主档及最新两次评级
     * @param adjustLogId 关联股票调库日志 ID
     * @param submitterId 提交人 ID
     * @param submitTime 提交时间
     * @return 待落库的股票信息快照
     */
    static AdjustStockSnapshotBo buildAdjustStockSnapshot(StockInfoDto stock, Long adjustLogId,
                                                          String submitterId, Date submitTime) {
        AdjustStockSnapshotBo snapshot = new AdjustStockSnapshotBo();
        if (stock != null) {
            BeanUtils.copyProperties(stock, snapshot);
        }
        snapshot.setId(null);
        snapshot.setAdjustLogId(adjustLogId);
        snapshot.setSubmitterId(submitterId);
        snapshot.setSubmitTime(submitTime);
        snapshot.setIsDeleted(0);
        return snapshot;
    }

    /**
     * 按单笔调库规则核对独立清空的全部成员，再通过专用流程批量直通
     *
     * 执行顺序：
     * 1. 待清空成员为空时直接返回空列表，否则按顺序锁定股票主档并预加载在池、在途及池配置
     * 2. 加载独立清空专用免审批流程
     * 3. 勾选跳过校验时直接组装所选池出库项，否则逐只展开并严格校验主项、配套项及报告和其他材料要求
     * 4. 批量写入调库日志与自动步骤，并直接落库更新股票当前池状态
     *
     * @param clear 操作人及清空参数
     * @param members 按股票代码归集的当前在池成员
     * @param allowedPools 具备 Excel 导入权限的池
     * @return 直通生效的调库日志 ID
     */
    List<Long> clearExcelPools(AssetExcelClearReq clear, Map<String, Set<Long>> members, Set<Long> allowedPools) {
        if (members.isEmpty()) {
            return Collections.emptyList();
        }
        // 1. 按主键顺序锁定主档并集中读取在池、在途和池配置
        Set<String> codes = members.keySet();
        // 按股票代码顺序加锁读取待清空股票主档
        Map<String, StockInfoDto> lockedStocks = lockStockList(new ArrayList<>(codes), true);
        String userId = clear.getCurrentUserId().trim();
        AssetExcelCheckData excel = loadExcelCheckData(userId);
        loadExcelStates(excel, codes, null, null);
        // 2. 读取专用已发布流程，后续各组共享快照
        FlowDefinitionBo flow = flowMapper.queryActiveFlowByKey("stock:no-approval");
        if (flow == null) {
            throw new BizException("股票清空直通流程未发布，请检查流程定义");
        }
        // 构造清空直通流程节点快照供全部股票分组共享
        FlowSnapshot snapshot = buildFlowSnapshot(flow.getId(), codes.iterator().next(), excel);
        if (snapshot == null) {
            throw new BizException("股票清空直通流程配置无效");
        }
        // 3. 勾选跳过校验时直接组装所选池出库项，否则对主项及联动/互斥项执行严格校验
        boolean skipValidation = Boolean.TRUE.equals(clear.getSkipValidation());
        List<PreparedSubmit> prepared = new ArrayList<>();
        for (Map.Entry<String, Set<Long>> entry : members.entrySet()) {
            StockInfoDto stock = lockedStocks.get(entry.getKey().trim());
            if (stock == null) {
                // 清空出库去掉股票不存在校验，用池内代码兜底（如需恢复取消注释即可）
                // throw new BizException("股票不存在或已删除");
                stock = new StockInfoDto();
                stock.setStockCode(entry.getKey().trim());
                stock.setStockName(entry.getKey().trim());
                stock.setStockShortName(entry.getKey().trim());
                stock.setSecurityStatus("L");
            } else {
                // 未跳过校验时必须使用仍可正常调库的主档，跳过校验时允许直接清空退市股票
                stock = requireLoadedStock(entry.getKey(), lockedStocks, !skipValidation);
            }
            Set<Long> current = excel.currentPools(stock.getStockCode());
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
            Set<Long> sources = new HashSet<>(current);
            targets.forEach((id, target) -> {
                if (AdjustMode.IN.getCode().equals(target.mode)) {
                    sources.add(id);
                }
            });
            StockPoolAdjustSubmitReq req = new StockPoolAdjustSubmitReq();
            req.setStockCode(stock.getStockCode());
            req.setAdjustType(AssetExcelClearService.CLEAR_TYPE);
            req.setAdjusterId(userId);
            req.setAdjusterName(clear.getCurrentUserName());

            List<StockPoolAdjustSubmitReq.AdjustItem> items = new ArrayList<>();
            Map<String, StockPoolAdjustSubmitReq.AdjustItem> mains = new HashMap<>();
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
                    List<String> failures = validatePoolAdjust(stock, pool, target.mode, current, excel.pools, excel.relations,
                            null, false, sources, excel, Collections.emptySet(), targets.keySet());
                    if (!failures.isEmpty()) {
                        throw new BizException("清空目标池失败，" + pool.getPoolName() + " / " + entry.getKey()
                                + "：" + String.join("；", failures));
                    }
                }
                String group = "clear:" + target.sourcePoolId;
                StockPoolAdjustSubmitReq.AdjustItem item = new StockPoolAdjustSubmitReq.AdjustItem();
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
                    validateReportRestriction(item, pool, stock.getStockCode());
                }
                items.add(item);
                if (ITEM_MANUAL.equals(target.tag)) {
                    mains.put(group, item);
                    snapshots.put(group, snapshot);
                }
            }
            req.setItems(items);
            prepared.add(new PreparedSubmit(req, stock, excel.pools, mains, snapshots));
        }
        // 4. 仅在全部流程均可直通后一次写日志、步骤和池状态
        return saveExcelPrepared(prepared, true, Collections.singletonMap(userId, excel)).stream()
                .flatMap(result -> result.getAdjustLogIds().stream())
                .collect(Collectors.toList());
    }

    /**
     * 按批写入股票 Excel 的待审批申请、直通日志与池状态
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
    private List<StockAdjustSubmitDto> saveExcelPrepared(List<PreparedSubmit> requests, boolean requireDirect,
                                                         Map<String, AssetExcelCheckData> dataByUser) {
        List<List<StockAdjustLogBo>> logsByRequest = new ArrayList<>();
        List<StockAdjustLogBo> logs = new ArrayList<>();
        List<StockAdjustStepBo> steps = new ArrayList<>();
        Map<String, StockAdjustLogBo> mainByBatch = new HashMap<>();
        Set<String> directBatches = new HashSet<>();
        // 1. 按来源组生成日志和审批步骤
        for (PreparedSubmit prepared : requests) {
            StockPoolAdjustSubmitReq req = prepared.req;
            AssetExcelCheckData cache = dataByUser == null ? null : dataByUser.get(req.getAdjusterId());
            List<StockAdjustLogBo> requestLogs = new ArrayList<>();
            logsByRequest.add(requestLogs);
            Map<String, String> batchByGroup = new HashMap<>();
            for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
                // 取来源分组标识，用于关联本组流程
                String group = requireGroupKey(item);
                // 只在首次遇到该来源组时生成新的股票批次号
                String batchNo = batchByGroup.computeIfAbsent(group, key -> generateBatchNo());
                FlowSnapshot snapshot = prepared.snapshotByGroup.get(group);
                // 用股票主档和该组所选流程生成实际勾选项的日志
                StockAdjustLogBo log = buildAdjustLog(req, prepared.stock, item, prepared.manualByGroup.get(group),
                        prepared.poolMap.get(item.getTargetPoolId()), prepared.poolMap, batchNo, snapshot);
                logs.add(log);
                requestLogs.add(log);
                if (ITEM_MANUAL.equals(item.getItemTag())
                        || req.getExcelSourcePrimary() != null && !mainByBatch.containsKey(batchNo)) {
                    // 只勾选配套项时，由实际发起流程的记录保留 Excel 来源
                    log.setAdjustType(req.getAdjustType());
                    mainByBatch.put(batchNo, log);
                    // 用原审批规则生成步骤，只勾选配套项时由首条已选日志承接
                    boolean finished = createInitialSteps(null, batchNo, snapshot,
                            req.getAdjusterId(), req.getAdjusterName(), steps::add, cache);
                    if (finished) {
                        if (!AssetExcelFlowOptionHelper.isBatchFlow(log.getFlowType())) {
                            throw new BizException("股票 Excel 仅允许配置的批量流程直通");
                        }
                        directBatches.add(batchNo);
                    }
                }
            }
        }
        // 只有初始路由已结束的批量流程写入审批通过状态
        List<StockAdjustLogBo> directLogs = logs.stream().filter(log -> directBatches.contains(log.getAdjustBatchNo()))
                .collect(Collectors.toList());
        if (requireDirect && directLogs.size() != logs.size()) {
            throw new BizException("股票清空流程必须在发起后直接结束");
        }
        directLogs.forEach(log -> {
            Date now = new Date();
            log.setAuditStatus(AuditStatus.APPROVED.getCode());
            log.setAuditTime(now);
            log.setEntryTime(now);
        });
        // 2. 批量插入日志并取得数据库回填的 ID
        for (int offset = 0; offset < logs.size(); offset += 1000) {
            List<StockAdjustLogBo> chunk = logs.subList(offset, Math.min(offset + 1000, logs.size()));
            if (stockPoolAdjustMapper.addExcelAdjustLogList(chunk) != chunk.size()
                    || chunk.stream().anyMatch(log -> log.getId() == null)) {
                throw new BizException("股票 Excel 调库日志写入失败");
            }
        }
        // 3. 将步骤关联到本组承接流程的日志，再批量写入
        for (StockAdjustStepBo step : steps) {
            step.setAdjustLogId(mainByBatch.get(step.getAdjustBatchNo()).getId());
        }
        for (int offset = 0; offset < steps.size(); offset += 1000) {
            List<StockAdjustStepBo> chunk = steps.subList(offset, Math.min(offset + 1000, steps.size()));
            if (stockPoolAdjustMapper.addExcelAdjustStepList(chunk) != chunk.size()) {
                throw new BizException("股票 Excel 调库审批步骤写入失败");
            }
        }
        // 4. 同一事务内按实际调入调出更新直通组池状态，再整理返回结果
        writeExcelDirectPoolStates(directLogs);
        List<StockAdjustSubmitDto> results = new ArrayList<>();
        for (List<StockAdjustLogBo> requestLogs : logsByRequest) {
            StockAdjustSubmitDto result = new StockAdjustSubmitDto();
            result.setAdjustLogIds(requestLogs.stream().map(StockAdjustLogBo::getId).collect(Collectors.toList()));
            result.setAdjustBatchNos(requestLogs.stream().map(StockAdjustLogBo::getAdjustBatchNo).distinct().collect(Collectors.toList()));
            results.add(result);
        }
        return results;
    }

    /**
     * 批量写入直通组的股票池状态
     *
     * 执行顺序：
     * 1. 按调库方向归集已直通日志，分批结束调出项的在池状态
     * 2. 按已回填的日志 ID 分批新增调入项的在池状态
     *
     * @param logs 已直通且日志主键已回填的调库记录
     */
    private void writeExcelDirectPoolStates(List<StockAdjustLogBo> logs) {
        // 1. 批量结束已经生效的调出项
        List<StockAdjustLogBo> outbound = logs.stream()
                .filter(log -> AdjustMode.OUT.getCode().equals(log.getAdjustMode())).collect(Collectors.toList());
        for (int offset = 0; offset < outbound.size(); offset += 1000) {
            List<StockAdjustLogBo> chunk = outbound.subList(offset, Math.min(offset + 1000, outbound.size()));
            // 已不在池的调出项保留通过日志，无需更新池状态
            stockPoolAdjustMapper.deleteExcelPoolStatusList(chunk);
        }
        // 2. 批量写入已经生效的调入项
        List<StockAdjustLogBo> inbound = logs.stream()
                .filter(log -> AdjustMode.IN.getCode().equals(log.getAdjustMode())).collect(Collectors.toList());
        for (int offset = 0; offset < inbound.size(); offset += 1000) {
            List<StockAdjustLogBo> chunk = inbound.subList(offset, Math.min(offset + 1000, inbound.size()));
            if (stockPoolAdjustMapper.addExcelPoolStatusList(chunk) != chunk.size()) {
                throw new BizException("股票 Excel 直通调入的池状态写入失败");
            }
        }
    }

    /**
     * 校验提交级字段
     *
     * 执行顺序：
     * 1. 单笔公开入口不接受客户端伪造的批量渠道
     *
     * @param req 待提交的股票调库申请
     */
    private void validateSubmitRequest(StockPoolAdjustSubmitReq req) {
        // 单笔公开入口不接受客户端伪造的批量渠道
        validateSubmitRequest(req, false);
    }

    /**
     * 校验单笔字段，批量渠道仅由多单编排入口授予
     *
     * 执行顺序：
     * 1. 原渠道不接纳 Excel 专属类型
     *
     * @param req 股票调库申请及调整明细
     * @param batch 是否批次
     */
    private void validateSubmitRequest(StockPoolAdjustSubmitReq req, boolean batch) {
        // 原渠道不接纳 Excel 专属类型
        validateSubmitRequest(req, batch, false);
    }

    /**
     * 校验服务端渠道授予的类型与来源，不能由公开单笔请求改变渠道
     *
     * 执行顺序：
     * 1. 检查股票代码、调整人 ID 和调库明细，缺少任意一项时终止处理
     * 2. 检查调库原因和意见的长度，并校验调整人 ID
     * 3. 按 Excel 或手工申请入口校验主项类型
     * 4. 逐项核对目标池、调整来源和分组，拒绝同组重复的手工项
     *
     * @param req 股票调库申请及调整明细
     * @param batch 是否批次
     * @param excelImport 是否Excel 导入
     */
    private void validateSubmitRequest(StockPoolAdjustSubmitReq req, boolean batch, boolean excelImport) {
        if (req == null || req.getStockCode() == null || req.getStockCode().trim().isEmpty()) {
            throw new BizException("股票代码不能为空");
        }
        if (req.getAdjusterId() == null || req.getAdjusterId().trim().isEmpty()) {
            throw new BizException("调整人 ID 不能为空");
        }
        if (req.getItems() == null || req.getItems().isEmpty()) {
            throw new BizException("至少提交一条股票调库明细");
        }
        if ((req.getAdjustReason() != null && req.getAdjustReason().length() > 1000)
                || (req.getAdjustAdvice() != null && req.getAdjustAdvice().length() > 1000)) {
            throw new BizException("调整原因和意见均不能超过1000字");
        }
        StockQueryFilterHelper.requireUserId(req.getAdjusterId());
        if (excelImport && !"Excel导入".equals(req.getAdjustType()) && !"Excel清空".equals(req.getAdjustType())) {
            throw new BizException("股票 Excel 主项类型必须为 Excel导入 或 Excel清空");
        }
        if (!excelImport && req.getAdjustType() != null && !req.getAdjustType().trim().isEmpty()
                && !"手工调整".equals(req.getAdjustType()) && !(batch && "手动批量调整".equals(req.getAdjustType()))) {
            throw new BizException("股票首版只支持手工申请，联动与互斥类型由系统生成");
        }
        Set<String> manualGroups = new HashSet<>();
        for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            if (item == null || item.getTargetPoolId() == null) {
                throw new BizException("目标投资池不能为空");
            }
            if (!ITEM_MANUAL.equals(item.getItemTag()) && !ITEM_LINKAGE.equals(item.getItemTag())
                    && !ITEM_MUTEX.equals(item.getItemTag())) {
                throw new BizException("调整来源不合法");
            }
            // 确认每组恰好一条主项，防止关系项覆盖流程来源
            String group = requireGroupKey(item);
            if (ITEM_MANUAL.equals(item.getItemTag()) && !manualGroups.add(group)) {
                throw new BizException("每个调库分组只能包含一条手工调整项");
            }
        }
    }

    /**
     * 校验提交明细与重新读取后的股票、投资池和一般流程一致
     *
     * 执行顺序：
     * 1. 非管理员需解析用户 ID 并查询可调整的投资池
     * 2. 逐项使用当前成员与本次同组调入项组成来源 OR 条件，其余校验仍使用真实成员状态
     * 3. 校验一般流程快照，禁止快速和批量流程替代
     *
     * @param req 待提交的股票调库申请
     * @param stock 最新股票主档
     * @param poolMap 当前投资池映射
     * @param currentPoolIds 股票当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     * @param cache 本轮批量或 Excel 校验预加载的共享缓存，普通单笔入口为空
     * @param excelImport 是否为 Excel 导入提交入口
     */
    private void validateSubmitItems(StockPoolAdjustSubmitReq req, StockInfoDto stock,
                                     Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                     List<PoolRelationBo> relations, AssetExcelCheckData cache, boolean excelImport) {
        Set<Long> sourcePoolIds = new HashSet<>(currentPoolIds);
        Set<Long> requestInPoolIds = new HashSet<>();
        Set<Long> requestOutPoolIds = new HashSet<>();
        for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            if (item != null && item.getTargetPoolId() != null) {
                if (AdjustMode.IN.getCode().equals(item.getAdjustMode())) {
                    sourcePoolIds.add(item.getTargetPoolId());
                    requestInPoolIds.add(item.getTargetPoolId());
                } else if (AdjustMode.OUT.getCode().equals(item.getAdjustMode())) {
                    requestOutPoolIds.add(item.getTargetPoolId());
                }
            }
        }
        // 按入口核对权限：Excel 仅校验 Excel 导入权限，常规与批量校验调整权限
        Set<Long> allowedPoolIds;
        if (excelImport) {
            // 读取用户具备 Excel 导入权限的投资池 ID 集合
            allowedPoolIds = cache != null ? cache.excelImportablePools
                    : AdminUserIdUtil.isAdminUser(req.getAdjusterId())
                    ? poolMap.keySet() : queryExcelImportablePoolIds(parseUserId(req.getAdjusterId()));
        } else {
            // 读取用户具备常规调整权限的投资池 ID 集合
            allowedPoolIds = cache != null ? cache.adjustablePools
                    : AdminUserIdUtil.isAdminUser(req.getAdjusterId())
                    ? poolMap.keySet() : queryAdjustablePoolIds(parseUserId(req.getAdjusterId()));
        }
        Set<Long> keys = new HashSet<>();
        for (StockPoolAdjustSubmitReq.AdjustItem item : req.getItems()) {
            // 确认提交明细的目标投资池仍然存在
            InvestmentPoolBo pool = requirePool(poolMap, item.getTargetPoolId());
            if ((!excelImport || ITEM_MANUAL.equals(item.getItemTag())) && !allowedPoolIds.contains(pool.getId())) {
                throw new BizException((excelImport ? "当前用户无权对投资池进行 Excel 导入：" : "当前用户没有投资池调整权限：")
                        + pool.getPoolName());
            }
            // 按最新池状态和关系配置复核当前调整项
            List<String> failures = !excelImport
                    ? validatePoolAdjust(stock, pool, item.getAdjustMode(), currentPoolIds, poolMap, relations,
                            null, true, sourcePoolIds, cache, requestInPoolIds, requestOutPoolIds)
                    : AssetExcelAdjustRules.validateState("股票", item.getAdjustMode(), currentPoolIds.contains(pool.getId()),
                            () -> hasPendingProcessInPoolGroup(stock.getStockCode(), pool.getId(), poolMap, null, cache));
            if (!failures.isEmpty()) {
                throw new BizException(pool.getPoolName() + "：" + String.join("；", failures));
            }
            // 生成目标池与调整方向的唯一键以检查重复明细
            if (!keys.add(item.getTargetPoolId())) {
                throw new BizException("提交明细存在重复投资池及方向：" + pool.getPoolName());
            }
            // 阻止当前用户短时间内对同一股票和目标池重复提交（排除无效与已撤回）
            if (cache == null ? stockPoolAdjustMapper.queryRecentDuplicate(stock.getStockCode(), pool.getId(),
                    item.getAdjustMode(), req.getAdjusterId(), new Date(System.currentTimeMillis() - 30000L))
                    : cache.hasRecent(stock.getStockCode(), pool.getId(), item.getAdjustMode())) {
                throw new BizException("请勿在短时间内重复提交股票调库申请：" + pool.getPoolName());
            }
            StockPoolAdjustSubmitReq.AdjustItem manual = ITEM_MANUAL.equals(item.getItemTag()) ? item : null;
            if (!excelImport && manual != null) {
                // 确认手工调整项使用目标池配置的一般或快速流程
                validateNormalFlow(manual, pool, stock.getStockCode(), cache);
            }
            if (!excelImport) {
                // 对齐债券：Excel 导入不因报告限制阻断；常规与批量校验目标池报告限制
                validateReportRestriction(item, pool, stock.getStockCode());
            }
        }
    }

    /**
     * 校验一般或快速流程快照，禁止批量流程替代
     *
     * 执行顺序：
     * 1. 校验所选配置确实指向已发布的完整流程
     *
     * @param item 手工调整项及其选择的流程
     * @param pool 目标投资池的流程配置
     * @param stockCode 当前股票代码，用于定位当前股票
     * @param cache 本轮缓存，可为空
     */
    private void validateNormalFlow(StockPoolAdjustSubmitReq.AdjustItem item, InvestmentPoolBo pool,
                                    String stockCode, AssetExcelCheckData cache) {
        boolean inbound = AdjustMode.IN.getCode().equals(item.getAdjustMode());
        boolean fast = (inbound ? FlowType.FAST_INBOUND.getCode() : FlowType.FAST_OUTBOUND.getCode()).equals(item.getFlowType());
        String expectedType = inbound ? (fast ? FlowType.FAST_INBOUND.getCode() : FlowType.NORMAL_INBOUND.getCode())
                : (fast ? FlowType.FAST_OUTBOUND.getCode() : FlowType.NORMAL_OUTBOUND.getCode());
        Long expectedId = inbound ? (fast ? pool.getSimpleInFlowId() : pool.getInFlowId())
                : (fast ? pool.getSimpleOutFlowId() : pool.getOutFlowId());
        String expectedKey = inbound ? (fast ? pool.getSimpleInFlowKey() : pool.getInFlowKey())
                : (fast ? pool.getSimpleOutFlowKey() : pool.getOutFlowKey());
        if (!expectedType.equals(item.getFlowType()) || expectedId == null || !expectedId.equals(item.getFlowId())
                || expectedKey == null || !expectedKey.equals(item.getFlowKey())) {
            throw new BizException("只能选择目标投资池配置的一般或快速审批流程：" + pool.getPoolName());
        }
        // 校验所选配置确实指向已发布的完整流程
        FlowSnapshot snapshot = buildFlowSnapshot(expectedId, stockCode, cache);
        if (snapshot == null || !expectedKey.equals(snapshot.definition.getFlowKey())) {
            throw new BizException("所选审批流程未发布或不可用：" + pool.getPoolName());
        }
    }

    /**
     * 校验投资池报告限制和其他材料限制
     *
     * 执行顺序：
     * 1. 按调入或调出方向校验股票研究报告限制与报告股票归属
     * 2. 按调入或调出方向校验其他材料限制与报告库来源
     *
     * @param item 待提交调整项及其报告和其他材料附件
     * @param pool 目标投资池的限制配置
     * @param stockCode 当前股票代码，用于定位当前股票
     */
    private void validateReportRestriction(StockPoolAdjustSubmitReq.AdjustItem item, InvestmentPoolBo pool, String stockCode) {
        // 1. 按调入或调出方向校验股票研究报告限制与报告股票归属
        String restriction = AdjustMode.IN.getCode().equals(item.getAdjustMode())
                ? pool.getInReportRestriction() : pool.getOutReportRestriction();
        if (restriction != null && !restriction.isEmpty()
                && !"none".equals(restriction) && !"any".equals(restriction) && !"internal".equals(restriction)) {
            throw new BizException("股票池报告限制配置无效：" + restriction);
        }
        // 即使目标池不要求报告，已选择的研究报告也必须属于当前股票
        sysAttachmentService.validateStockReportSources(item.getReportSourceAttachmentIds(), stockCode, "internal".equals(restriction));
        if (ITEM_MANUAL.equals(item.getItemTag()) && restriction != null && !restriction.isEmpty() && !"none".equals(restriction)) {
            boolean hasManual = item.getReportFileIndexes() != null && !item.getReportFileIndexes().isEmpty();
            boolean hasSource = item.getReportSourceAttachmentIds() != null && !item.getReportSourceAttachmentIds().isEmpty();
            if ("internal".equals(restriction)) {
                if (!hasSource) {
                    throw new BizException("目标池[" + pool.getPoolName() + "]要求内部研究报告，请在研究报告处从内部报告库选择");
                }
            } else if (!hasManual && !hasSource) {
                throw new BizException("目标池[" + pool.getPoolName() + "]要求研究报告，请在研究报告处上传附件或选择报告");
            }
        }
        // 2. 按调入或调出方向校验其他材料限制与报告库来源
        String materialRestriction = AdjustMode.IN.getCode().equals(item.getAdjustMode())
                ? pool.getInMaterialRestriction() : pool.getOutMaterialRestriction();
        if (materialRestriction != null && !materialRestriction.isEmpty()
                && !"none".equals(materialRestriction) && !"any".equals(materialRestriction) && !"internal".equals(materialRestriction)) {
            throw new BizException("股票池其他材料限制配置无效：" + materialRestriction);
        }
        boolean hasMaterialSource = item.getMaterialSourceAttachmentIds() != null && !item.getMaterialSourceAttachmentIds().isEmpty();
        if (hasMaterialSource) {
            sysAttachmentService.validateCreditReportSources(item.getMaterialSourceAttachmentIds(),
                    ITEM_MANUAL.equals(item.getItemTag()) && "internal".equals(materialRestriction));
        }
        if (ITEM_MANUAL.equals(item.getItemTag()) && materialRestriction != null && !materialRestriction.isEmpty() && !"none".equals(materialRestriction)) {
            boolean hasMaterialManual = item.getMaterialFileIndexes() != null && !item.getMaterialFileIndexes().isEmpty();
            if ("internal".equals(materialRestriction)) {
                if (!hasMaterialSource) {
                    throw new BizException("目标池[" + pool.getPoolName() + "]要求其他材料必须为内部研究报告，请在其他材料处从内部报告库选择");
                }
            } else if (!hasMaterialManual && !hasMaterialSource) {
                throw new BizException("目标池[" + pool.getPoolName() + "]要求其他材料，请在其他材料处上传附件或选择报告");
            }
        }
    }

    /**
     * 生成单条校验结果
     *
     * 执行顺序：
     * 1. 用目标池和调整方向定位唯一校验结果
     * 2. 构建目标池的完整层级名称供校验结果展示
     * 3. 对存在的目标池执行股票调库规则校验
     * 4. 汇总弹性限制池提示，Excel 导入另将普通业务限制转成提示
     * 5. 为可选择的目标池生成一般流程候选项
     *
     * @param resultMap 按目标池与方向去重的校验结果
     * @param stock 当前股票主档
     * @param poolId 目标投资池 ID
     * @param adjustMode 调入或调出方向
     * @param itemTag 手工、联动或互斥来源
     * @param groupKey 手工调整项的分组标识
     * @param poolMap 当前投资池映射
     * @param currentPoolIds 股票当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     * @param sourcePoolIds 来源投资池 ID 列表
     * @param excel 本轮 Excel 校验已读取的数据，其他入口为空
     * @param excelImport 是否为 Excel 导入校验入口
     * @param requestInPoolIds 本次申请计划调入的投资池 ID 集合
     * @param requestOutPoolIds 本次申请计划调出的投资池 ID 集合
     */
    private void addCheckResult(Map<String, StockAdjustCheckDto.CheckResultItem> resultMap, StockInfoDto stock,
                                Long poolId, String adjustMode, String itemTag, String groupKey,
                                Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                List<PoolRelationBo> relations, Set<Long> sourcePoolIds,
                                AssetExcelCheckData excel, boolean excelImport,
                                Set<Long> requestInPoolIds, Set<Long> requestOutPoolIds) {
        // 1. 用目标池和调整方向定位唯一校验结果
        String key = itemKey(poolId, adjustMode);
        if (resultMap.containsKey(key)) {
            return;
        }
        InvestmentPoolBo pool = poolMap.get(poolId);
        StockAdjustCheckDto.CheckResultItem result = new StockAdjustCheckDto.CheckResultItem();
        result.setStockCode(stock.getStockCode());
        result.setStockShortName(stock.getStockShortName());
        result.setSecurityType(stock.getSecurityType());
        result.setTargetPoolId(poolId);
        // 2. 构建目标池的完整层级名称供校验结果展示
        result.setPoolName(pool == null ? null : buildPoolPath(poolId, poolMap));
        result.setPoolType(pool == null ? null : pool.getPoolType());
        result.setAdjustMode(adjustMode);
        result.setItemTag(itemTag);
        result.setAdjustGroupKey(groupKey);
        // 3. 对存在的目标池执行股票调库规则校验
        List<String> failures = pool == null
                ? new ArrayList<>(Collections.singletonList("投资池不存在或已删除"))
                // 使用当前成员与本次同组调入项组成来源 OR 条件，其余校验仍使用真实成员状态
                : validatePoolAdjust(stock, pool, adjustMode, currentPoolIds, poolMap, relations, null, !excelImport,
                        sourcePoolIds, excel, requestInPoolIds, requestOutPoolIds);
        result.setFailReasons(failures);
        // 4. 保留弹性限制，并将 Excel 普通业务限制移到调整提示
        List<String> warnings = resolveSoftRelationWarnings(poolId, adjustMode, currentPoolIds, poolMap, relations);
        if (excelImport) {
            if (!"L".equals(stock.getSecurityStatus())) {
                warnings.add("已终止或退市股票不能发起调库");
            }
            // 核对股票所属市场是否在系统支持范围内
            if (!isSupportedMarket(stock.getMarketCode())) {
                warnings.add("股票市场仅支持 SSE、SZSE、HKEX");
            }
            if (pool != null) {
                // 缺失的池无法提交，已有池的普通规则原因仅作提示
                AssetExcelAdjustRules.moveWarnings("股票", failures, warnings);
            }
        }
        result.setWarnings(warnings);
        result.setCanAdjust(failures.isEmpty());
        // 5. 普通调库在此生成候选，Excel 按目标池配置另行匹配一般和批量流程
        result.setFlowOptions(excelImport ? Collections.emptyList() : buildNormalFlowOptions(stock, pool, adjustMode, failures, excel));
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
     * @param stock 当前股票主档
     * @param manual 手工选择的调整项
     * @param groupKey 手工调整项的分组标识
     * @param poolMap 当前投资池映射
     * @param currentPoolIds 股票当前所在的投资池 ID
     * @param relations 当前投资池关系配置
     * @param sourcePoolIds 来源投资池 ID 列表
     * @param excel 本轮批次预加载的数据缓存，单笔时为空
     * @param excelImport 是否由 Excel 入口单独匹配审批流程
     * @param requestInPoolIds 本次请求中同时调入的目标池 ID 集合
     * @param requestOutPoolIds 本次请求中同时调出的目标池 ID 集合
     */
    private void expandRelationItems(Map<String, StockAdjustCheckDto.CheckResultItem> resultMap, StockInfoDto stock,
                                     StockAdjustCheckReq.CheckItem manual, String groupKey,
                                     Map<Long, InvestmentPoolBo> poolMap, Set<Long> currentPoolIds,
                                     List<PoolRelationBo> relations, Set<Long> sourcePoolIds,
                                     AssetExcelCheckData excel, boolean excelImport,
                                     Set<Long> requestInPoolIds, Set<Long> requestOutPoolIds) {
        for (PoolRelationBo relation : relations) {
            if (!manual.getTargetPoolId().equals(relation.getPoolId())) {
                continue;
            }
            if (AdjustMode.IN.getCode().equals(manual.getAdjustMode())) {
                if (RelationType.IN_LINKED.getCode().equals(relation.getRelationType())) {
                    // 为调入联动池补充同方向调整项
                    addCheckResult(resultMap, stock, relation.getRelationPoolId(), AdjustMode.IN.getCode(),
                            ITEM_LINKAGE, groupKey, poolMap, currentPoolIds, relations, sourcePoolIds,
                            excel, excelImport, requestInPoolIds, requestOutPoolIds);
                } else if (RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())
                        && currentPoolIds.contains(relation.getRelationPoolId())) {
                    // 为已入池的调入互斥池补充调出项
                    addCheckResult(resultMap, stock, relation.getRelationPoolId(), AdjustMode.OUT.getCode(),
                            ITEM_MUTEX, groupKey, poolMap, currentPoolIds, relations, sourcePoolIds,
                            excel, excelImport, requestInPoolIds, requestOutPoolIds);
                }
            } else if (AdjustMode.OUT.getCode().equals(manual.getAdjustMode())) {
                if (RelationType.OUT_LINKED.getCode().equals(relation.getRelationType())) {
                    // 为调出联动池补充同方向调整项
                    addCheckResult(resultMap, stock, relation.getRelationPoolId(), AdjustMode.OUT.getCode(),
                            ITEM_LINKAGE, groupKey, poolMap, currentPoolIds, relations, sourcePoolIds,
                            excel, excelImport, requestInPoolIds, requestOutPoolIds);
                }
            }
        }
    }

    /**
     * 使用当前或整批已读取的股票状态执行单池调库规则，对齐债券全局禁止池、顶级池组在途及调出互斥阻断
     *
     * 执行顺序：
     * 1. 核对池配置、股票大类、行业评级准入、在池状态及全局禁止池
     * 2. 核对容量、顶级根池组在途、来源池、限制池、调出互斥与同批互斥冲突
     * 3. 核对开放日、冻结期及发布流程
     *
     * @param stock 当前股票主档
     * @param pool 目标投资池
     * @param adjustMode 调整方向
     * @param currentPoolIds 当前在池集合
     * @param poolMap 投资池配置映射
     * @param relations 当前池关系
     * @param excludedBatchNo 终审时需要排除的批次号
     * @param validateFlow 是否复核发布流程
     * @param sourcePoolIds 参与来源校验的池
     * @param excel 批次数据缓存，单笔和终审时为空
     * @param requestInPoolIds 本次请求中同时调入的目标池 ID
     * @param requestOutPoolIds 本次请求中同时调出的目标池 ID
     * @return 校验失败原因
     */
    private List<String> validatePoolAdjust(StockInfoDto stock, InvestmentPoolBo pool, String adjustMode,
                                            Set<Long> currentPoolIds, Map<Long, InvestmentPoolBo> poolMap,
                                            List<PoolRelationBo> relations, String excludedBatchNo,
                                            boolean validateFlow, Set<Long> sourcePoolIds, AssetExcelCheckData excel,
                                            Set<Long> requestInPoolIds, Set<Long> requestOutPoolIds) {
        List<String> failures = new ArrayList<>();
        if (!AdjustMode.IN.getCode().equals(adjustMode) && !AdjustMode.OUT.getCode().equals(adjustMode)) {
            failures.add("调整方向不合法");
            return failures;
        }
        // 1. 校验目标池状态、股票大类及对股票品种、股票市场的准入配置
        if (!ENABLED.equals(pool.getStatus())) {
            failures.add("投资池未启用");
        }
        if (Integer.valueOf(1).equals(pool.getLockFlag())) {
            failures.add("投资池已锁定");
        }
        if (!PoolCategory.STOCK.getCode().equals(pool.getPoolCategory())) {
            failures.add("目标投资池不属于股票大类");
        }
        if (pool.getVarietyCodes() == null || !pool.getVarietyCodes().contains(STOCK_VARIETY_TOKEN)) {
            failures.add("投资池不支持股票品种");
        }
        String marketToken = "\"" + stock.getMarketCode() + "\"";
        if (pool.getMarketCodes() == null || !pool.getMarketCodes().contains(marketToken)) {
            failures.add("股票市场不在投资池允许范围内");
        }
        if (AdjustMode.IN.getCode().equals(adjustMode)) {
            // 按目标池配置校验股票行业和最新有效评级
            validateStockAdmission(failures, stock, pool);
        }
        // 2. 对照当前池状态判断调入或调出方向是否仍然有效，并拦截全局禁止池调入
        boolean currentlyIn = currentPoolIds.contains(pool.getId());
        if (AdjustMode.IN.getCode().equals(adjustMode) && currentlyIn) {
            failures.add("股票已在目标投资池中");
        }
        if (AdjustMode.OUT.getCode().equals(adjustMode) && !currentlyIn) {
            failures.add("股票当前不在目标投资池中");
        }
        // 股票处于全局禁止池时禁止调入普通投资池
        if (AdjustMode.IN.getCode().equals(adjustMode)
                && !PoolType.FORBIDDEN.getCode().equals(pool.getPoolType())
                && isInForbiddenPool(currentPoolIds, poolMap)) {
            failures.add("股票当前在禁止池中");
        }
        // 3. 按顶级根池组阻止同一股票在同池组存在未完成调库流程时再次申请
        if (hasPendingProcessInPoolGroup(stock.getStockCode(), pool.getId(), poolMap, excludedBatchNo, excel)) {
            failures.add("该股票在目标投资池存在待处理流程");
        }
        // 5. 校验目标池配置的来源池、限制池、调出互斥池及同批互斥冲突
        validateRelationRestrictions(failures, pool.getId(), adjustMode, currentPoolIds, poolMap, relations,
                sourcePoolIds, requestInPoolIds, requestOutPoolIds);
        // 6. 配置开放日限制的投资池仅在开放区间内允许调整
        if (Integer.valueOf(1).equals(pool.getOpenDayAdjust())) {
            String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
            boolean open = excel == null ? stockPoolAdjustMapper.queryPoolInOpenDay(pool.getId(), today)
                    : excel.openPools.computeIfAbsent(pool.getId(), id -> stockPoolAdjustMapper.queryPoolInOpenDay(id, today));
            if (!open) {
                failures.add("当前日期不在投资池开放日区间内");
            }
        }
        // 7. 调出前核对股票入池时间是否满足冻结期要求
        if (AdjustMode.OUT.getCode().equals(adjustMode) && pool.getFrozenPeriodIn() != null
                && pool.getFrozenPeriodIn() > 0) {
            Date entryTime = excel == null ? stockPoolAdjustMapper.queryStockPoolEntryTime(stock.getStockCode(), pool.getId())
                    : excel.entryTime(stock.getStockCode(), pool.getId());
            if (entryTime == null) {
                failures.add("股票入池时间缺失，无法复核冻结期");
            } else {
                LocalDate entryDate = entryTime.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
                long days = ChronoUnit.DAYS.between(entryDate, LocalDate.now());
                if (days < pool.getFrozenPeriodIn()) {
                    failures.add("股票仍在调出冻结期内");
                }
            }
        }
        if (validateFlow) {
            Long flowId = AdjustMode.IN.getCode().equals(adjustMode) ? pool.getInFlowId() : pool.getOutFlowId();
            Long fastId = AdjustMode.IN.getCode().equals(adjustMode) ? pool.getSimpleInFlowId() : pool.getSimpleOutFlowId();
            // 分别读取一般和快速流程快照，至少一个已发布且可用才允许调整
            if (buildFlowSnapshot(flowId, stock.getStockCode(), excel) == null
                    && buildFlowSnapshot(fastId, stock.getStockCode(), excel) == null) {
                failures.add("目标投资池未配置已发布的一般或快速审批流程");
            }
        }
        return failures;
    }

    /**
     * 判断股票当前是否处于任意全局禁止池中
     *
     * 执行顺序：
     * 1. 遍历股票当前在池 ID，检查对应池配置是否为 forbidden 类型
     *
     * @param currentPoolIds 股票当前所在的投资池 ID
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
     * 按顶级根池组判断股票是否存在未完结的调库流程
     *
     * 执行顺序：
     * 1. 存在批次缓存时直接复用缓存的根池组在途判定
     * 2. 无缓存时查询全部在途目标池并归并至顶级根池比对，同时兼容单池查询兜底
     *
     * @param stockCode 股票代码
     * @param targetPoolId 目标投资池 ID
     * @param poolMap 当前投资池映射
     * @param excludedBatchNo 需排除的当前审批批次号
     * @param excel 批次缓存，可为空
     * @return true=同顶级池组存在待处理流程，false=不存在
     */
    private boolean hasPendingProcessInPoolGroup(String stockCode, Long targetPoolId,
                                                 Map<Long, InvestmentPoolBo> poolMap,
                                                 String excludedBatchNo, AssetExcelCheckData excel) {
        if (excel != null) {
            return excel.hasPending(stockCode, targetPoolId);
        }
        List<Long> pendingPools = stockPoolAdjustMapper.queryStockPendingPoolIdList(stockCode, excludedBatchNo);
        if (pendingPools != null && !pendingPools.isEmpty()) {
            Long targetRoot = AssetExcelCheckData.resolveRootPoolId(targetPoolId, poolMap);
            for (Long pendingPoolId : pendingPools) {
                if (Objects.equals(targetPoolId, pendingPoolId)
                        || (targetRoot != null && targetRoot.equals(AssetExcelCheckData.resolveRootPoolId(pendingPoolId, poolMap)))) {
                    return true;
                }
            }
        }
        return stockPoolAdjustMapper.queryStockHasPendingProcess(stockCode, targetPoolId, excludedBatchNo);
    }

    /**
     * 校验来源池（OR 语义）、限制池、调出互斥池及同批互斥冲突关系
     *
     * 执行顺序：
     * 1. 只检查当前目标池配置的关系，核对在池与同批申请是否触发方向对应的限制或互斥
     * 2. 调入有来源配置时还须命中至少一个来源池
     *
     * @param failures 待追加阻断原因的结果列表
     * @param poolId 目标投资池 ID
     * @param adjustMode 调入或调出方向
     * @param currentPoolIds 股票当前所在的投资池 ID
     * @param poolMap 当前投资池映射
     * @param relations 当前投资池关系配置
     * @param sourcePoolIds 来源投资池 ID 列表
     * @param requestInPoolIds 本次请求中同时调入的目标池 ID
     * @param requestOutPoolIds 本次请求中同时调出的目标池 ID
     */
    private void validateRelationRestrictions(List<String> failures, Long poolId, String adjustMode,
                                              Set<Long> currentPoolIds, Map<Long, InvestmentPoolBo> poolMap,
                                              List<PoolRelationBo> relations, Set<Long> sourcePoolIds,
                                              Set<Long> requestInPoolIds, Set<Long> requestOutPoolIds) {
        boolean hasSource = false;
        boolean matchesSource = false;
        List<String> sourceNames = new ArrayList<>();
        for (PoolRelationBo relation : relations) {
            if (!poolId.equals(relation.getPoolId())) {
                continue;
            }
            Long relPoolId = relation.getRelationPoolId();
            // 拼接关联投资池全路径名称用于失败原因展示
            String relPoolName = safePoolPath(relPoolId, poolMap);
            String nameSuffix = relPoolName.isEmpty() ? "" : "：" + relPoolName;
            if (RelationType.SOURCE.getCode().equals(relation.getRelationType())) {
                hasSource = true;
                matchesSource |= sourcePoolIds != null && sourcePoolIds.contains(relPoolId);
                if (!relPoolName.isEmpty()) {
                    sourceNames.add(relPoolName);
                }
            }
            if (RelationType.IN_RESTRICT.getCode().equals(relation.getRelationType())
                    && AdjustMode.IN.getCode().equals(adjustMode)
                    && currentPoolIds.contains(relPoolId)) {
                failures.add("股票命中调入限制池" + nameSuffix);
            }
            if (RelationType.OUT_RESTRICT.getCode().equals(relation.getRelationType())
                    && AdjustMode.OUT.getCode().equals(adjustMode)
                    && currentPoolIds.contains(relPoolId)) {
                failures.add("股票命中调出限制池" + nameSuffix);
            }
            if (RelationType.OUT_MUTEX.getCode().equals(relation.getRelationType())
                    && AdjustMode.OUT.getCode().equals(adjustMode)
                    && currentPoolIds.contains(relPoolId)) {
                failures.add("股票命中调出互斥池" + nameSuffix);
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
            failures.add("股票不在任一配置的来源池中" + (sourceNames.isEmpty() ? "" : "：" + String.join("、", sourceNames)));
        }
    }

    /**
     * 安全拼接投资池全路径名称，池缺失时返回空字符串
     *
     * 执行顺序：
     * 1. 检查池存在后调用路径构建，不存在时返回空字符串
     *
     * @param poolId 投资池 ID
     * @param poolMap 投资池映射
     * @return 投资池全路径名称
     */
    private String safePoolPath(Long poolId, Map<Long, InvestmentPoolBo> poolMap) {
        if (poolId == null || poolMap == null || !poolMap.containsKey(poolId)) {
            return "";
        }
        try {
            // 沿父子层级递归构建投资池全路径名称
            return buildPoolPath(poolId, poolMap);
        } catch (BizException e) {
            InvestmentPoolBo pool = poolMap.get(poolId);
            return pool == null || pool.getPoolName() == null ? "" : pool.getPoolName();
        }
    }

    /**
     * 解析弹性限制关系警告
     *
     * 执行顺序：
     * 1. 按调整方向选择调入或调出的弹性限制关系
     * 2. 与当前在池记录对照，收集命中的警告（展示全路径池名）
     *
     * @param poolId 目标投资池 ID
     * @param adjustMode 调入或调出方向
     * @param currentPoolIds 股票当前所在的投资池 ID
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
                // 拼接命中的弹性限制池全路径名称
                String poolPath = safePoolPath(relation.getRelationPoolId(), poolMap);
                warnings.add("股票命中弹性限制池"
                        + (poolPath.isEmpty() ? "" : "：" + poolPath));
            }
        }
        return warnings;
    }

    /**
     * 构建目标池一般及快速审批流程候选
     *
     * 执行顺序：
     * 1. 一般流程置于首位且默认推荐，快速流程由用户显式选择
     * 2. 追加快速流程候选，保留用户显式选择且不默认推荐
     *
     * @param stock 当前股票主档
     * @param pool 目标投资池
     * @param adjustMode 调入或调出方向
     * @param failures 已发现的调库阻断原因
     * @param cache 本轮缓存，可为空
     * @return 审批流程候选项列表，目标池为空时返回空列表
     */
    private List<StockAdjustCheckDto.FlowOption> buildNormalFlowOptions(StockInfoDto stock, InvestmentPoolBo pool,
                                                                       String adjustMode, List<String> failures,
                                                                       AssetExcelCheckData cache) {
        if (pool == null) {
            return Collections.emptyList();
        }
        boolean inbound = AdjustMode.IN.getCode().equals(adjustMode);
        List<StockAdjustCheckDto.FlowOption> options = new ArrayList<>();
        // 1. 一般流程置于首位且默认推荐，快速流程由用户显式选择
        addFlowOption(options, stock, inbound ? pool.getInFlowId() : pool.getOutFlowId(),
                inbound ? pool.getInFlowKey() : pool.getOutFlowKey(), inbound ? FlowType.NORMAL_INBOUND.getCode() : FlowType.NORMAL_OUTBOUND.getCode(),
                true, failures, cache);
        // 2. 追加快速流程候选，保留用户显式选择且不默认推荐
        addFlowOption(options, stock, inbound ? pool.getSimpleInFlowId() : pool.getSimpleOutFlowId(),
                inbound ? pool.getSimpleInFlowKey() : pool.getSimpleOutFlowKey(), inbound ? FlowType.FAST_INBOUND.getCode() : FlowType.FAST_OUTBOUND.getCode(),
                false, failures, cache);
        return options;
    }

    /**
     * 构建股票调库日志，不信任前端股票名称和产品类型
     *
     * 执行顺序：
     * 1. 按手工、联动或互斥来源确定日志调整类型
     * 2. 将目标投资池全路径写入调库日志快照
     *
     * @param req 股票调库申请
     * @param stock 最新股票主档
     * @param item 当前调整项
     * @param manual 同组手工调整项，用于取得流程类型
     * @param pool 目标投资池
     * @param poolMap 当前投资池映射，用于生成完整池名
     * @param batchNo 当前调库分组的批次号
     * @param snapshot 已发布的一般流程快照
     * @return 股票调库日志记录
     */
    private StockAdjustLogBo buildAdjustLog(StockPoolAdjustSubmitReq req, StockInfoDto stock,
                                           StockPoolAdjustSubmitReq.AdjustItem item,
                                           StockPoolAdjustSubmitReq.AdjustItem manual,
                                           InvestmentPoolBo pool, Map<Long, InvestmentPoolBo> poolMap,
                                           String batchNo, FlowSnapshot snapshot) {
        StockAdjustLogBo log = new StockAdjustLogBo();
        log.setStockCode(stock.getStockCode());
        log.setStockName(stock.getStockName());
        log.setStockShortName(stock.getStockShortName());
        log.setSecurityType(stock.getSecurityType());
        log.setIndustryCode(stock.getIndustryCode());
        log.setIndustryName(stock.getIndustryName());
        log.setLatestRating(stock.getLatestRating());
        log.setPreviousRating(stock.getPreviousRating());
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
     * 1. 从目标池沿父池逐级取得名称，遇到关系环时报错
     * 2. 将名称调整为从根池到目标池的顺序，用斜线拼接
     *
     * @param poolId 当前投资池 ID
     * @param poolMap 当前投资池及其祖先节点映射
     * @return 投资池全路径名称
     */
    private String buildPoolPath(Long poolId, Map<Long, InvestmentPoolBo> poolMap) {
        List<String> names = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        while (poolId != null) {
            if (!visited.add(poolId)) {
                throw new BizException("投资池层级存在循环");
            }
            InvestmentPoolBo pool = poolMap.get(poolId);
            if (pool == null) {
                throw new BizException("投资池父级配置不存在");
            }
            names.add(pool.getPoolName() == null ? "" : pool.getPoolName());
            poolId = pool.getParentId();
        }
        Collections.reverse(names);
        return String.join("/", names);
    }

    /**
     * 绑定股票专属分类附件
     *
     * 执行顺序：
     * 1. 将本次上传的报告和材料按股票附件分类绑定
     * 2. 将已选择的来源报告和材料复制到当前调库记录
     *
     * @param logId 当前股票调库日志 ID
     * @param item 当前调整项及其附件索引
     * @param submissionFiles 已上传的附件文件上下文，可为空
     * @param uploaderId 附件上传人 ID
     */
    void bindAttachments(Long logId, StockPoolAdjustSubmitReq.AdjustItem item,
                                 SysAttachmentService.SubmissionFiles submissionFiles, String uploaderId) {
        // 1. 将本次上传的报告和材料按股票附件分类绑定
        if (submissionFiles != null) {
            sysAttachmentService.bindAttachments(STOCK_ADJUST_LOG_TABLE, logId, item.getReportFileIndexes(),
                    AttachmentCategory.STOCK_REPORT_HAND.getCode(), submissionFiles);
            sysAttachmentService.bindAttachments(STOCK_ADJUST_LOG_TABLE, logId, item.getMaterialFileIndexes(),
                    AttachmentCategory.STOCK_MATERIAL_HAND.getCode(), submissionFiles);
        }
        // 2. 将已选择的来源报告和材料复制到当前调库记录
        sysAttachmentService.copyReportAttachments(STOCK_ADJUST_LOG_TABLE, logId,
                item.getReportSourceAttachmentIds(), AttachmentPurpose.CREDIT_REPORT.getCode(), uploaderId);
        sysAttachmentService.copyReportAttachments(STOCK_ADJUST_LOG_TABLE, logId,
                item.getMaterialSourceAttachmentIds(), AttachmentPurpose.MATERIAL.getCode(), uploaderId);
    }

    /**
     * 构建已发布流程快照
     *
     * 执行顺序：
     * 1. 读取处于启用状态的流程定义及其已发布版本
     * 2. 固定当前发布版本的节点、连线、审批配置和处理人
     * 3. 确认开始、结束及审批配置完整后返回快照
     *
     * @param flowId 一般审批流程定义 ID
     * @param stockCode 当前股票代码，用于定位当前股票
     * @param cache 本轮批量或 Excel 预加载的共享缓存，为空时实时查库
     * @return 已发布流程的快照，流程 ID 缺失、流程未启用或没有启用版本时返回 null
     */
    private FlowSnapshot buildFlowSnapshot(Long flowId, String stockCode, AssetExcelCheckData cache) {
        if (flowId == null) {
            return null;
        }
        // 1. 读取处于启用状态的流程定义及其已发布版本（存在缓存时复用，消除批量与 Excel 重复查询）
        FlowDefinitionBo definition;
        if (cache != null) {
            if (cache.cachedFlowIds.add(flowId)) {
                FlowDefinitionBo loaded = flowMapper.queryFlowById(flowId);
                if (loaded != null) {
                    cache.flowDefinitions.put(flowId, loaded);
                }
            }
            definition = cache.flowDefinitions.get(flowId);
        } else {
            definition = flowMapper.queryFlowById(flowId);
        }
        if (definition == null || !FlowStatus.ACTIVE.getCode().equals(definition.getStatus())) {
            return null;
        }
        FlowVersionBo activeVersion = null;
        if (cache != null) {
            if (cache.cachedFlowVersionIds.add(flowId)) {
                for (FlowVersionBo version : flowMapper.queryFlowVersionByFlowIdList(flowId, null)) {
                    if (FlowStatus.ACTIVE.getCode().equals(version.getStatus())) {
                        cache.activeFlowVersions.put(flowId, version);
                        break;
                    }
                }
            }
            activeVersion = cache.activeFlowVersions.get(flowId);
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
        if (cache != null) {
            nodes = cache.flowNodes.computeIfAbsent(versionId, flowMapper::queryFlowNodeListByVersionId);
            edges = cache.flowEdges.computeIfAbsent(versionId, flowMapper::queryFlowEdgeListByVersionId);
            configMap = cache.flowApprovalConfigs.computeIfAbsent(versionId, id -> {
                Map<Long, NodeApprovalConfigBo> map = new HashMap<>();
                for (NodeApprovalConfigBo config : flowMapper.queryApprovalConfigListByVersionId(id)) {
                    map.put(config.getNodeId(), config);
                }
                return map;
            });
            handlerMap = cache.flowApprovalHandlers.computeIfAbsent(versionId, id -> {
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
        // 3. 确认开始、结束及审批配置完整后返回快照
        if (findNode(nodes, NodeType.START.getCode()) == null || findNode(nodes, NodeType.END.getCode()) == null) {
            return null;
        }
        for (FlowNodeBo node : nodes) {
            if (NodeType.APPROVAL.getCode().equals(node.getNodeType()) && !configMap.containsKey(node.getId())) {
                return null;
            }
        }
        return snapshot;
    }

    /**
     * 判断股票调库审批节点是否由系统自动通过
     *
     * 执行顺序：
     * 1. 审批策略配置为自动通过或 O32 时判为系统自动通过
     *
     * @param config 当前节点的审批配置
     * @return true=此节点满足系统自动通过条件，false=此节点不满足系统自动通过条件
     */
    private boolean isSystemAutoApproval(NodeApprovalConfigBo config) {
        return config != null && (ApprovalStrategy.AUTO.getCode().equals(config.getApprovalStrategy())
                || (ApprovalStrategy.O32.getCode().equals(config.getApprovalStrategy())));
    }

    /**
     * 创建开始、发起人和首个人工审批步骤
     *
     * 执行顺序：
     * 1. 创建开始步骤，并沿所选流程推进至第一个人工待办或结束
     * 2. 保存开始节点的自动处理记录，作为本次流程的起点
     *
     * @param logId 当前股票调库日志 ID
     * @param batchNo 当前调库批次号
     * @param snapshot 已发布流程快照
     * @param adjusterId 发起人 ID
     * @param adjusterName 发起人姓名
     * @param saveStep 保存当前步骤，Excel 提交时先收集再统一写入
     * @param cache 本轮批量或 Excel 提交预加载的共享缓存，普通单笔入口为空
     * @return true=流程初始化时已经到达结束节点，false=流程初始化后尚未到达结束节点
     */
    private boolean createInitialSteps(Long logId, String batchNo, FlowSnapshot snapshot,
                                    String adjusterId, String adjusterName, Consumer<StockAdjustStepBo> saveStep,
                                    AssetExcelCheckData cache) {
        // 1. 创建开始步骤，并沿所选流程推进至第一个人工待办或结束
        FlowNodeBo current = findNode(snapshot.nodes, NodeType.START.getCode());
        if (current == null) {
            throw new BizException("审批流程缺少开始节点");
        }
        // 2. 保存开始节点的自动处理记录，作为本次流程的起点
        insertStep(logId, batchNo, current, null, StepStatus.AUTO_PROCESS.getCode(),
                null, null, ProcessAction.AUTO_PROCESS.getCode(), new Date(), saveStep);
        Set<Long> visited = new HashSet<>();
        while (current != null && current.getId() != null && visited.add(current.getId())) {
            // 根据发起人提交或普通通过动作选取确定的前向连线
            current = findNextNode(snapshot, current);
            if (current == null) {
                throw new BizException("审批流程无法到达后续节点");
            }
            NodeApprovalConfigBo config = snapshot.configMap.get(current.getId());
            if (NodeType.END.getCode().equals(current.getNodeType())) {
                // 保存结束节点记录，并通知调用方本流程已结束
                insertStep(logId, batchNo, current, config, StepStatus.AUTO_PROCESS.getCode(),
                        null, null, ProcessAction.AUTO_PROCESS.getCode(), new Date(), saveStep);
                return true;
            }
            // 识别无需人工处理的节点和系统自动审批配置
            if (!NodeType.APPROVAL.getCode().equals(current.getNodeType()) || isSystemAutoApproval(config)) {
                // 保存自动处理记录后继续寻找下一个待办节点
                insertStep(logId, batchNo, current, config, StepStatus.AUTO_PROCESS.getCode(),
                        null, null, ProcessAction.AUTO_PROCESS.getCode(), new Date(), saveStep);
                continue;
            }
            // 根据发起人策略与提交连线识别初次申请的提交节点
            if (config != null && ApprovalStrategy.INITIATOR.getCode().equals(config.getApprovalStrategy())
                    // 判断流程节点是否存在指定动作的后续连线
                    && hasOutgoingRouteAction(snapshot, current, ProcessAction.SUBMIT.getCode())) {
                // 记录发起人已提交，避免把初次提交创建为人工待办
                insertStep(logId, batchNo, current, config, StepStatus.SUBMIT.getCode(),
                        adjusterId, adjusterName, ProcessAction.SUBMIT.getCode(), new Date(), saveStep);
                continue;
            }
            // 排除发起人，与债券链路口径保持一致（不豁免管理员）
            List<HandlerTarget> handlers = resolveHandlers(config, snapshot, cache).stream()
                    .filter(handler -> adjusterId == null || !adjusterId.equals(handler.id))
                    .collect(Collectors.toList());
            if (handlers.isEmpty()) {
                throw new BizException("审批节点无可用处理人：" + current.getLabel());
            }
            for (HandlerTarget handler : handlers) {
                // 为每位有效处理人创建首个人工审批待办
                insertStep(logId, batchNo, current, config, StepStatus.PENDING.getCode(), handler.id, handler.name, null, null, saveStep);
            }
            return false;
        }
        throw new BizException("审批流程存在循环或缺少结束节点");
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
     * 1. 空角色或已访问角色直接跳过，从有效角色开始递归
     * 2. 收集父 ID 指向当前角色的所有子角色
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
     * 新增股票调库步骤
     *
     * 执行顺序：
     * 1. 新增调库审批步骤
     *
     * @param logId 当前股票调库日志 ID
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
                            String status, String handlerId, String handlerName, String action, Date processTime, Consumer<StockAdjustStepBo> saveStep) {
        StockAdjustStepBo step = new StockAdjustStepBo();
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
     * 1. 连线为空时返回空值
     *
     * @param snapshot 当前流程快照
     * @param current 当前流程节点
     * @return 后续流程节点，不存在时返回 null
     */
    private FlowNodeBo findNextNode(FlowSnapshot snapshot, FlowNodeBo current) {
        NodeApprovalConfigBo config = snapshot.configMap.get(current.getId());
        String action = config != null && ApprovalStrategy.INITIATOR.getCode().equals(config.getApprovalStrategy())
                ? ProcessAction.SUBMIT.getCode() : ProcessAction.APPROVE.getCode();
        List<FlowEdgeBo> outgoing = snapshot.edges.stream()
                .filter(edge -> current.getId().equals(edge.getFromNodeId()))
                .filter(edge -> !ProcessAction.REJECT.getCode().equals(edge.getRouteAction()))
                .collect(Collectors.toList());
        List<FlowEdgeBo> matched = outgoing.stream().filter(edge -> action.equals(edge.getRouteAction())).collect(Collectors.toList());
        if (matched.size() > 1 || (matched.isEmpty() && outgoing.size() > 1)) {
            throw new BizException("审批流程连线路由不唯一：" + current.getLabel());
        }
        FlowEdgeBo edge = matched.isEmpty() ? (outgoing.isEmpty() ? null : outgoing.get(0)) : matched.get(0);
        if (edge == null) {
            return null;
        }
        for (FlowNodeBo node : snapshot.nodes) {
            if (node.getId().equals(edge.getToNodeId())) {
                return node;
            }
        }
        throw new BizException("审批流程连线目标节点不存在");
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
        // 按调整权限类型查询用户可调整的投资池 ID
        return queryPoolIdsByPermission(userId, PermissionType.ADJUSTABLE);
    }

    /**
     * 查询用户直接或通过角色拥有 Excel 导入权限的池
     *
     * 执行顺序：
     * 1. 汇总用户所属角色及池级 Excel 导入权限配置
     *
     * @param userId 当前用户 ID
     * @return 用户具备 Excel 导入权限的池 ID 集合
     */
    private Set<Long> queryExcelImportablePoolIds(Long userId) {
        // 按 Excel 导入权限类型查询用户可导入的投资池 ID
        return queryPoolIdsByPermission(userId, PermissionType.EXCEL_IMPORTABLE);
    }

    /**
     * 按权限类型查询用户本人及所属角色对应的投资池 ID
     *
     * 执行顺序：
     * 1. 查询用户所属角色 ID 集合
     * 2. 按权限类型筛选匹配该用户或角色的投资池 ID
     *
     * @param userId 当前用户 ID
     * @param type 权限类型
     * @return 符合条件的投资池 ID 集合
     */
    private Set<Long> queryPoolIdsByPermission(Long userId, PermissionType type) {
        Set<Long> roleIds = new HashSet<>(investmentPoolMapper.queryUserRoleIdList(userId));
        Set<Long> poolIds = new HashSet<>();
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
     * 保留归属股票大类且支持当前市场的池及其祖先
     *
     * 执行顺序：
     * 1. 仅保留归属股票大类且支持当前市场的启用池，并补齐其祖先节点
     *
     * @param pools 待筛选的投资池列表
     * @param marketCode 当前股票所属市场编码
     * @return 归属股票大类且支持当前市场的投资池列表
     */
    private List<InvestmentPoolBo> retainStockPoolsAndAncestors(List<InvestmentPoolBo> pools, String marketCode) {
        Map<Long, InvestmentPoolBo> poolMap = pools.stream()
                .filter(pool -> pool.getId() != null)
                .collect(Collectors.toMap(InvestmentPoolBo::getId, pool -> pool));
        Set<Long> retained = new HashSet<>();
        String marketToken = "\"" + marketCode + "\"";
        // 仅保留归属股票大类且支持当前市场的启用池，并补齐其祖先节点
        for (InvestmentPoolBo pool : pools) {
            if (!ENABLED.equals(pool.getStatus())
                    || !PoolCategory.STOCK.getCode().equals(pool.getPoolCategory())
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
     * 按主档主键顺序取得整批股票锁，并保持代码大小写与数据库匹配口径一致
     *
     * 执行顺序：
     * 1. 通过主档行锁串行处理业务变更，并清除锁前的 MyBatis 查询缓存
     * 2. 按代码查询股票
     *
     * @param stockCodes 本次写入涉及的股票代码
     * @return 以代码索引的已锁定当前股票主档
     */
    private Map<String, StockInfoDto> lockStockList(List<String> stockCodes) {
        // 保留单笔和终审的读取方式
        return lockStockList(stockCodes, false);
    }

    /**
     * 锁定股票后读取当前主档和评级
     *
     * 执行顺序：
     * 1. 按主键顺序锁定主档，Excel 申请集中读取当前评级
     *
     * @param stockCodes 待锁定代码
     * @param excelImport 是否为 Excel 批量提交
     * @return 当前事务锁定且已补充评级的股票主档
     */
    private Map<String, StockInfoDto> lockStockList(List<String> stockCodes, boolean excelImport) {
        Set<String> distinctCodes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String stockCode : stockCodes) {
            if (stockCode == null || stockCode.trim().isEmpty()) {
                throw new BizException("股票代码不能为空");
            }
            distinctCodes.add(stockCode.trim());
        }
        // 通过主档行锁串行处理业务变更，并清除锁前的 MyBatis 查询缓存
        List<StockInfoBo> stocks = stockPoolAdjustMapper.queryStockListForUpdate(new ArrayList<>(distinctCodes));
        Map<String, StockInfoDto> masters = excelImport ? AssetExcelCheckData.queryMasters(
                stocks.stream().map(StockInfoBo::getStockCode).collect(Collectors.toList()),
                stockPoolAdjustMapper::queryExcelMasterList, StockInfoDto::getStockCode) : Collections.emptyMap();
        Map<String, StockInfoDto> lockedStocks = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (StockInfoBo stock : stocks) {
            StockInfoDto latest = excelImport ? masters.get(stock.getStockCode())
                    : stockPoolAdjustMapper.queryStockByCode(stock.getStockCode());
            if (latest == null) {
                throw new BizException("股票主档不存在或已删除");
            }
            if (lockedStocks.put(stock.getStockCode(), latest) != null) {
                throw new BizException("股票主档代码存在重复，请先处理数据，股票代码：" + stock.getStockCode());
            }
        }
        return lockedStocks;
    }

    /**
     * 使用已锁定的当前主档校验股票可调整状态
     *
     * 执行顺序：
     * 1. 股票不存在或已删除时终止处理
     * 2. 通过统一市场白名单检查锁定主档是否仍支持股票调库
     *
     * @param stockCode 待提交或终审的股票代码
     * @param masters 已批量读取或锁定的股票主档
     * @param requireActive 是否按普通调库要求校验主档状态
     * @return 可继续调库的当前股票主档
     */
    private StockInfoDto requireLoadedStock(String stockCode, Map<String, StockInfoDto> masters, boolean requireActive) {
        StockInfoDto stock = masters.get(stockCode.trim());
        if (stock == null) {
            throw new BizException("股票不存在或已删除");
        }
        if (requireActive && !"L".equals(stock.getSecurityStatus())) {
            throw new BizException("已终止或退市股票不能发起调库");
        }
        // 通过统一市场白名单检查锁定主档是否仍支持股票调库
        if (requireActive && !isSupportedMarket(stock.getMarketCode())) {
            throw new BizException("股票市场仅支持 SSE、SZSE、HKEX");
        }
        return stock;
    }

    /**
     * 读取并校验股票
     *
     * 执行顺序：
     * 1. 检查股票代码不能为空
     * 2. 按代码查询股票
     * 3. 股票不存在或已删除时终止处理
     * 4. 发起调库时限制市场范围，详情查询仍可读取非活动股票
     *
     * @param stockCode 股票代码
     * @param requireActive 是否要求股票仍可发起调库
     * @return 校验通过的股票主档
     */
    private StockInfoDto requireStock(String stockCode, boolean requireActive) {
        if (stockCode == null || stockCode.trim().isEmpty()) {
            throw new BizException("股票代码不能为空");
        }
        StockInfoDto stock = stockPoolAdjustMapper.queryStockByCode(stockCode.trim());
        if (stock == null) {
            throw new BizException("股票不存在或已删除");
        }
        if (requireActive && !"L".equals(stock.getSecurityStatus())) {
            throw new BizException("已终止或退市股票不能发起调库");
        }
        // 发起调库时限制市场范围，详情查询仍可读取非活动股票
        if (requireActive && !isSupportedMarket(stock.getMarketCode())) {
            throw new BizException("股票市场仅支持 SSE、SZSE、HKEX");
        }
        return stock;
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
     * 生成股票调库批次号
     *
     * 执行顺序：
     * 1. 取当前时间和 UUID 的前 8 位大写字符，拼成以 STOCK 开头的批次号
     *
     * @return 股票调库批次号
     */
    private String generateBatchNo() {
        String time = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());
        return "STOCK-" + time + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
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
    private String requireGroupKey(StockPoolAdjustSubmitReq.AdjustItem item) {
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
     * 1. 按标签设置联动或互斥调整类型
     * 2. 一般项优先使用请求类型，空值按手工调整处理
     *
     * @param requested 请求中填写的调整类型
     * @param itemTag 手工、联动或互斥来源
     * @return 股票调库调整类型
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
     * 保存已通过复核的股票调库提交数据
     *
     * 在写入前保留当前股票主档和投资池配置，以及各来源组手工主项所用的流程快照
     */
    private static class PreparedSubmit {

        /** 来源分组的申请字段与明细 */
        private final StockPoolAdjustSubmitReq req;

        /** 当前股票主档 */
        private final StockInfoDto stock;

        /** 当前投资池映射 */
        private final Map<Long, InvestmentPoolBo> poolMap;

        /** 来源组手工主项 */
        private final Map<String, StockPoolAdjustSubmitReq.AdjustItem> manualByGroup;

        /** 来源组已发布流程快照 */
        private final Map<String, FlowSnapshot> snapshotByGroup;

        /**
         * 保存已复核的主档、目标池与一般流程快照
         *
         * 执行顺序：
         * 1. 保存来源分组申请、股票主档、池配置，以及各组的手工主项和一般流程快照
         *
         * @param req 来源分组申请
         * @param stock 当前股票主档
         * @param poolMap 当前投资池映射
         * @param manualByGroup 各来源组的手工主项
         * @param snapshotByGroup 各来源组的一般流程快照
         */
        PreparedSubmit(StockPoolAdjustSubmitReq req, StockInfoDto stock, Map<Long, InvestmentPoolBo> poolMap,
                       Map<String, StockPoolAdjustSubmitReq.AdjustItem> manualByGroup,
                       Map<String, FlowSnapshot> snapshotByGroup) {
            this.req = req;
            this.stock = stock;
            this.poolMap = poolMap;
            this.manualByGroup = manualByGroup;
            this.snapshotByGroup = snapshotByGroup;
        }
    }

    /**
     * 保存股票调库发起审批所用的已发布流程快照
     *
     * 在创建初始步骤时复用流程定义、节点、连线、审批配置和已解析的处理人配置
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

        /**
         * 保存流程定义、节点、连线及审批配置快照
         *
         * 执行顺序：
         * 1. 记录股票调库的流程定义、节点、连线和审批索引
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
     * 保存股票调库申请的候选审批处理人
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
