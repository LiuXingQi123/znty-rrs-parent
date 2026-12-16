package com.znty.rrs.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.pagehelper.PageHelper;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.FlowType;
import com.znty.rrs.common.enums.HandlerType;
import com.znty.rrs.common.enums.ItemType;
import com.znty.rrs.common.enums.PermissionType;
import com.znty.rrs.common.enums.PoolType;
import com.znty.rrs.common.util.CreditBondSpecialInboundRule;
import com.znty.rrs.common.util.ExcelImportHelper;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.PoolPermissionBo;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.bo.SysImpTmpBo;
import com.znty.rrs.entity.bo.SysImpTmpDetlBo;
import com.znty.rrs.entity.crmwpooladjust.AdjustCheckDto;
import com.znty.rrs.entity.crmwpooladjust.AdjustCheckReq;
import com.znty.rrs.entity.crmwpooladjust.AdjustSubmitDto;
import com.znty.rrs.entity.crmwpooladjust.CrmwPoolAdjustSubmitReq;
import com.znty.rrs.entity.crmwpooladjust.SecurityInfoDetailDto;
import com.znty.rrs.entity.crmwpoolexcelimport.CrmwPoolExcelImportCheckItemDto;
import com.znty.rrs.entity.crmwpoolexcelimport.CrmwPoolExcelImportDto;
import com.znty.rrs.entity.crmwpoolexcelimport.CrmwPoolExcelImportItemDto;
import com.znty.rrs.entity.crmwpoolexcelimport.CrmwPoolExcelImportPoolDto;
import com.znty.rrs.entity.crmwpoolexcelimport.CrmwPoolExcelImportReq;
import com.znty.rrs.entity.excelimport.ExcelImportItemPage;
import com.znty.rrs.entity.excelimport.ExcelImportItemPage.FilterCounts;
import com.znty.rrs.entity.securitypooladjust.BatchSecurityCheckData;
import com.znty.rrs.entity.securitypooladjust.RatingCompanySelectionReq;
import com.znty.rrs.entity.securitypooladjust.RelatedRatingCompanyDto;
import com.znty.rrs.entity.securitypooladjust.SelfSelectedRightsHolderDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.service.ExcelImportCheckSnapshotService.SnapshotSummary;
import com.znty.rrs.mapper.CrmwPoolExcelImportMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.Resource;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 处理 CRMW 池 Excel 导入任务
 *
 * 1. 检查目标池的 Excel 导入权限（excel_importable），读取工作表并将批次和明细写入导入临时表
 * 2. 逐行检查凭证和标的主数据、ABS 主体身份及调库规则，将可放行的业务失败作为提示保留
 * 3. 为可调整的组合提供单笔及批量流程候选，按用户所选流程提交并回写导入结果
 *
 * 调库校验和提交由 {@link CrmwPoolAdjustService} 处理，本服务负责导入任务和行明细的状态
 */
@Service
public class CrmwPoolExcelImportService {

    /** 同一目标池内重复导入同一凭证和标的组合的提示 */
    private static final String DUPLICATE_COMBINATION = "Excel 内相同 CRMW 代码、证券代码与子池重复";

    /** 统一证券市场查询组件 */
    @Resource
    private SecurityMarketService securityMarketService;

    /** 导入批次业务类型 */
    private static final String BIZ_TYPE = "crmw_pool_excel";

    /** 模板编码 */
    private static final String TEMPLATE_CODE = "crmw_pool_import";

    /** 调库记录调整类型 */
    private static final String ADJUST_TYPE_EXCEL = "Excel导入";

    /** CRMW 凭证类型 */
    private static final String CRMW_SECURITY_TYPE = "crmw";

    /** 管理员用户 ID（放行 excel_importable） */
    private static final String ADMIN_USER_ID = "1";

    /** 上传文件大小上限（字节） */
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;

    /** 单次导入最大数据行数 */
    private static final int MAX_ROWS = 400000;

    /** 导入明细一次批量写入的行数（单行 42 列，控制在 1000 条以内避免超过 MySQL 参数上限） */
    private static final int DETAIL_BATCH_SIZE = 1000;

    /** 按主键 IN 分片查询或重置状态的最大条数 */
    private static final int QUERY_BATCH_SIZE = 2000;

    /** 批次 fld007 标记评级主体已修改，重新校验前忽略明细表的旧结果 */
    private static final String RATING_EDITED = "ratingEdited";

    /** 导入批次号序号生成器 */
    private static final AtomicInteger IMP_SEQ = new AtomicInteger(0);

    /** JSON 序列化/反序列化（option_json、result_json） */
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 导入校验结果明细存储 */
    @Resource
    private ExcelImportCheckSnapshotService excelImportCheckSnapshotService;

    /** CRMW 池 Excel 导入数据访问组件 */
    @Resource
    private CrmwPoolExcelImportMapper crmwPoolExcelImportMapper;

    /** 投资池数据访问组件（权限） */
    @Resource
    private InvestmentPoolMapper investmentPoolMapper;

    /** CRMW 单笔调库校验/提交 */
    @Resource
    private CrmwPoolAdjustService crmwPoolAdjustService;

    /** 附件服务（解析前端原始文件名） */
    @Resource
    private SysAttachmentService sysAttachmentService;

    /** 证券及评级主体查询 */
    @Resource
    private SecurityPoolAdjustMapper securityPoolAdjustMapper;

    /** 批量读取导入标的主档和关联主体候选 */
    @Resource
    private BatchSecurityCheckService batchSecurityCheckService;

    /** ABS 主体身份校验 */
    @Resource
    private AbsIdentityService absIdentityService;

    /**
     * 查询当前用户可用于 Excel 导入的 CRMW 池
     *
     * 执行顺序：
     * 1. 查找启用的叶子 CRMW 池
     * 2. 管理员可使用全部结果，其他用户逐池按导入权限筛选
     *
     * @param req 含当前用户 ID 的导入池查询请求
     * @return 允许当前用户导入的 CRMW 池列表
     */
    public List<CrmwPoolExcelImportPoolDto> queryPoolList(CrmwPoolExcelImportReq req) {
        List<CrmwPoolExcelImportPoolDto> all = crmwPoolExcelImportMapper.queryEnabledLeafCrmwPoolList();
        if (all == null || all.isEmpty()) {
            return new ArrayList<>();
        }
        // 统一未填或纯空白的值，保留非空文本
        String userId = req == null ? null : trimToNull(req.getCurrentUserId());
        if (ADMIN_USER_ID.equals(userId)) {
            return all;
        }
        List<CrmwPoolExcelImportPoolDto> allowed = new ArrayList<>();
        for (CrmwPoolExcelImportPoolDto pool : all) {
            if (pool == null || pool.getId() == null) {
                continue;
            }
            try {
                // 校验当前用户对该 CRMW 池是否具备 Excel 导入权限
                validateExcelImportPermission(userId, pool.getId(), pool.getPoolName());
                allowed.add(pool);
            } catch (BizException ignored) {
                // 无权限的池不进入下拉
            }
        }
        return allowed;
    }

    /**
     * 上传 CRMW 导入 Excel
     *
     * 执行顺序：
     * 1. 将请求和文件交给支持原文件名的上传入口处理
     *
     * @param req 含目标池、方向和操作人的导入请求
     * @param file 上传的 Excel 文件
     * @return 上传后的导入任务
     */
    @Transactional(rollbackFor = Exception.class)
    public CrmwPoolExcelImportDto uploadExcel(CrmwPoolExcelImportReq req, MultipartFile file) {
        return uploadExcel(req, file, null);
    }

    /**
     * 读取 CRMW Excel 并保存待处理任务
     *
     * 执行顺序：
     * 1. 检查上传参数、目标池及用户导入权限，并读取第一张工作表
     * 2. 创建导入批次并逐行读取组合代码，检查空值和重复组合，补充展示字段并验证证券主数据
     * 3. 保存批次和分批写入明细，再查询任务详情
     *
     * @param req 含目标池、方向和操作人的导入请求
     * @param file 上传的 Excel 文件
     * @param originalFileNameListJson 上传文件原始名称列表的 JSON
     * @return 上传后的导入任务
     */
    @Transactional(rollbackFor = Exception.class)
    public CrmwPoolExcelImportDto uploadExcel(CrmwPoolExcelImportReq req, MultipartFile file,
                                              String originalFileNameListJson) {
        // 1. 检查文件、目标池和导入权限
        validateUploadReq(req, file);
        // 取得导入使用的目标 CRMW 池
        InvestmentPoolBo pool = requireTargetPool(req.getTargetPoolId());
        // 校验 Excel 导入权限
        validateExcelImportPermission(req.getCurrentUserId().trim(), pool.getId(), pool.getPoolName());

        List<String> originalFileNameList =
                sysAttachmentService.parseOriginalFileNameListJson(originalFileNameListJson);
        String uploadFileName = sysAttachmentService.resolveUploadOriginalFileName(file, originalFileNameList);

        // 2. 读取第一张工作表
        List<Map<String, String>> excelRows = ExcelImportHelper.parseFirstSheet(file, MAX_ROWS);
        Date now = new Date();
        // 生成 Excel 导入批次号
        String impId = nextImpId(now);

        // 3. 生成导入批次并记录文件、池和操作人信息
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId(impId);
        batch.setBizType(BIZ_TYPE);
        batch.setTemplateCode(TEMPLATE_CODE);
        batch.setFileName(uploadFileName);
        batch.setFileSize(file.getSize());
        // 检查 Excel 导入方向
        batch.setFld001(normalizeDirection(req.getDirection()));
        // 统一未填或纯空白的值，保留非空文本
        batch.setFld002(trimToNull(req.getAdjustReason()));
        // 统一未填或纯空白的值，保留非空文本
        batch.setFld003(trimToNull(req.getAdjustAdvice()));
        batch.setFld004(String.valueOf(pool.getId()));
        batch.setFld005(pool.getPoolName());
        batch.setFld006(PoolType.CRMW.getCode());
        // 生成导入批次保存的目标池选项
        batch.setOptionJson(buildOptionJson(pool));
        batch.setTotalCount(0);
        batch.setPassCount(0);
        batch.setFailCount(0);
        batch.setChkRslt("0");
        batch.setSaveRslt("0");
        batch.setImpTime(now);
        batch.setOpterId(req.getCurrentUserId().trim());
        // 取得导入日志使用的操作人名称
        batch.setOpterName(resolveUserName(req));
        batch.setIsDeleted(0);
        batch.setCrteTime(now);
        batch.setUpdtTime(now);

        Map<String, SecurityInfoDetailDto> infoCache = new HashMap<>();
        List<SysImpTmpDetlBo> items = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        // 4. 逐行读取组合代码，检查重复和主数据错误
        for (Map<String, String> row : excelRows) {
            SysImpTmpDetlBo item = new SysImpTmpDetlBo();
            // 生成 Excel 导入明细号
            item.setImpDetlId(nextDetlId(now));
            item.setImpId(impId);
            // 解析导入明细的 Excel 行号
            item.setRowNo(parseRowNo(row.get("__rowNo")));
            item.setChkRslt("0");
            item.setSaveRslt("0");
            item.setImpTime(now);
            item.setOpterId(batch.getOpterId());
            item.setIsDeleted(0);
            item.setCrteTime(now);
            item.setUpdtTime(now);
            // 按 Excel 表头读取一格文本
            item.setFld001(cell(row, "CRMW代码"));
            // 按 Excel 表头读取一格文本
            item.setFld004(cell(row, "证券代码"));
            item.setFld009(String.valueOf(pool.getId()));
            item.setFld010(PoolType.CRMW.getCode());

            List<String> preFail = new ArrayList<>();
            // 清理首尾空白，未填写时使用空字符串
            String crmwScode = trimToEmpty(item.getFld001());
            // 清理首尾空白，未填写时使用空字符串
            String securityCode = trimToEmpty(item.getFld004());
            if (crmwScode.isEmpty()) {
                preFail.add("CRMW代码为空");
            }
            if (securityCode.isEmpty()) {
                preFail.add("证券代码为空");
            }
            String uniq = (crmwScode + "|" + securityCode).toUpperCase(Locale.ROOT);
            if (!crmwScode.isEmpty() && !securityCode.isEmpty() && !seenKeys.add(uniq)) {
                preFail.add(DUPLICATE_COMBINATION);
            }
            // 回填凭证与标的主数据展示字段
            fillSecurityDisplay(item, infoCache);
            if (preFail.isEmpty()) {
                // 检查导入行的凭证和标的主数据
                preFail.addAll(validateComboMasterData(item, infoCache));
            }
            if (!preFail.isEmpty()) {
                item.setChkRslt("3");
                // 整理导入失败原因以便保存
                item.setChkDscr(String.join("；", preFail));
            }
            items.add(item);
        }
        batch.setTotalCount(items.size());
        int preFailCount = 0;
        for (SysImpTmpDetlBo item : items) {
            if ("3".equals(item.getChkRslt())) {
                preFailCount++;
            }
        }
        batch.setFailCount(preFailCount);
        batch.setPassCount(0);

        // 上传时为有效行初始化评级主体，后续分页及校验使用保存的选择
        initializeRatingCompanies(items);

        // 5. 保存批次及明细，再回查任务和第一页明细
        crmwPoolExcelImportMapper.addBatch(batch);
        for (int i = 0; i < items.size(); i += DETAIL_BATCH_SIZE) {
            int end = Math.min(i + DETAIL_BATCH_SIZE, items.size());
            crmwPoolExcelImportMapper.addItemList(items.subList(i, end));
        }

        CrmwPoolExcelImportReq pageReq = new CrmwPoolExcelImportReq();
        pageReq.setImpId(impId);
        pageReq.setPageIndex(1);
        pageReq.setPageSize(req.getPageSize());
        return queryTask(pageReq);
    }

    /**
     * 查询 CRMW Excel 导入任务
     *
     * 执行顺序：
     * 1. 按批次号查询批次状态和校验摘要
     * 2. 请求指定页码时补充导入明细分页
     *
     * @param req 导入批次号和可选的明细分页条件
     * @return 导入任务详情
     */
    public CrmwPoolExcelImportDto queryTask(CrmwPoolExcelImportReq req) {
        // 1. 按批次号加载导入批次
        SysImpTmpBo batch = requireBatch(req == null ? null : req.getImpId());
        // 2. 查询当前页明细，复用整批统计组装任务摘要
        ExcelImportItemPage<CrmwPoolExcelImportItemDto> items = loadItemPage(req, batch);
        // 任务待校验行数按整批计算，不受当前搜索条件影响
        CrmwPoolExcelImportDto dto = toTaskDto(batch, items.getBatchCounts().getPending());
        dto.setItems(items);
        return dto;
    }

    /**
     * 查询当前校验版本的一页结果
     *
     * 执行顺序：
     * 1. 按 CRMW 页面要求将可调整项排在前面
     * 2. 核对批次归属并分页查询，提交确认时补充配套项来源主项的凭证和标的名称及代码
     *
     * @param req 批次号、当前校验版本和分页筛选条件
     * @return 校验结果或提交确认项的本页明细和总条数
     */
    @Transactional(readOnly = true)
    public PageResult<ObjectNode> queryCheckPage(CrmwPoolExcelImportReq req) {
        // 1. 将可调整的 CRMW 校验项排在前面
        req.setPassedFirst(true);
        // 2. 确认批次归属后查询指定版本的结果
        return excelImportCheckSnapshotService.queryCheckPage(requireBatch(req.getImpId()), req, true);
    }

    /**
     * 分页查询 CRMW Excel 导入明细
     *
     * 执行顺序：
     * 1. 核对批次号和CRMW导入批次是否有效
     * 2. 使用已核实的批次查询当前页明细及总条数
     *
     * @param req 批次号、校验状态、关键字和分页条件
     * @return 导入明细分页结果
     */
    public PageResult<CrmwPoolExcelImportItemDto> queryItemPage(CrmwPoolExcelImportReq req) {
        // 1. 校验批次号并确认导入批次存在
        if (req == null || isBlank(req.getImpId())) {
            throw new BizException("导入批次号不能为空");
        }
        // 取得 Excel 导入批次
        SysImpTmpBo batch = requireBatch(req.getImpId());
        // 2. 按已核实的批次查询本页导入明细
        return loadItemPage(req, batch);
    }

    /**
     * 查询已确认批次的原始导入明细
     *
     * 执行顺序：
     * 1. 复用批次数量，有关键字时一次统计各状态的命中行数
     * 2. 当前页有数据时，按校验状态和关键字查询本页原始导入行
     * 3. 补齐本页评级主体候选和自选权益人
     *
     * @param req 批次号、筛选与分页条件
     * @param batch 已加载的导入批次
     * @return 本页原始行、筛选命中数与整批数
     */
    private ExcelImportItemPage<CrmwPoolExcelImportItemDto> loadItemPage(CrmwPoolExcelImportReq req, SysImpTmpBo batch) {
        // 1. 未校验时 failCount 为预检失败数，校验后 passCount 与 failCount 仅统计本次校验批次
        boolean ratingEdited = RATING_EDITED.equals(batch.getFld007());
        boolean checkDone = !ratingEdited && batch.getResultJson() != null && !"0".equals(batch.getChkRslt());
        FilterCounts batchCounts = FilterCounts.forBatch(
                batch.getTotalCount() == null ? 0 : batch.getTotalCount(),
                batch.getPassCount() == null ? 0 : batch.getPassCount(),
                batch.getFailCount() == null ? 0 : batch.getFailCount(),
                checkDone);
        // 统计和明细共用去掉首尾空白后的关键字
        String keyword = trimToNull(req.getKeyword());
        FilterCounts filterCounts = keyword == null ? batchCounts
                : crmwPoolExcelImportMapper.queryItemFilterCounts(batch.getImpId(), keyword);
        if (ratingEdited) {
            filterCounts = new FilterCounts(filterCounts.getAll(), 0, 0);
        }
        // 空状态表示显示全部
        String status = trimToNull(req.getChkRslt());
        List<CrmwPoolExcelImportItemDto> records = new ArrayList<>();
        ExcelImportItemPage<CrmwPoolExcelImportItemDto> page = new ExcelImportItemPage<>(
                records, req.getPageIndex(), req.getPageSize(), status, filterCounts, batchCounts);
        if ((req.getPageIndex() - 1L) * req.getPageSize() >= page.getTotal()) {
            return page;
        }
        // 2. 当前状态总数已确定，分页仅读取本页明细
        PageHelper.startPage(req.getPageIndex(), req.getPageSize(), false);
        // 整批待校验时，按旧状态过滤会漏掉上次通过或失败的行
        List<SysImpTmpDetlBo> list = crmwPoolExcelImportMapper.queryItemPage(
                batch.getImpId(), ratingEdited ? null : status, keyword);
        for (SysImpTmpDetlBo bo : list) {
            if (ratingEdited) {
                // 旧状态只用于恢复跨页勾选
                markRatingItemPending(bo);
            }
            // 将保存的导入明细转换成展示对象
            records.add(toItemDto(bo));
        }
        // 3. 补齐当前页的评级主体候选和自选权益人
        fillRatingCompanyOptions(records);
        return page;
    }

    /**
     * 仅在内存中还原待校验状态，保留旧版已保存的勾选基准
     *
     * @param item 当前读取的导入明细
     */
    private void markRatingItemPending(SysImpTmpDetlBo item) {
        if (item.getFld017() == null) {
            item.setFld017(item.getChkRslt());
        }
        item.setChkRslt("0");
        item.setChkDscr(null);
    }

    /**
     * 初始化标的证券的评级主体
     *
     * 执行顺序：
     * 1. 批量查询有效标的的关系主体和已占用的 ABS 身份
     * 2. 默认选中首个关联主体，已占用的 ABS 优先使用原主体
     *
     * @param items 本次上传的导入行
     */
    private void initializeRatingCompanies(List<SysImpTmpDetlBo> items) {
        List<String> securityCodes = items.stream().filter(item -> !"2".equals(item.getChkRslt()) && !"3".equals(item.getChkRslt()))
                .map(SysImpTmpDetlBo::getFld004)
                // 判断文本是否未填写
                .filter(code -> !isBlank(code)).map(String::trim).distinct().collect(Collectors.toList());
        if (securityCodes.isEmpty()) {
            return;
        }
        BatchSecurityCheckData data = batchSecurityCheckService.loadExcelRatingCandidates(securityCodes, Collections.emptyList());
        List<String> absCodes = data.securities.values().stream().filter(CreditBondSpecialInboundRule::isAbs)
                .map(SecurityInfoBo::getWindCode).collect(Collectors.toList());
        Map<String, SecurityInfoBo> identities = absIdentityService.queryCurrentIdentities(absCodes);
        for (SysImpTmpDetlBo item : items) {
            if ("2".equals(item.getChkRslt())) {
                continue;
            }
            // 清理文本并将空值统一为空字符串
            String code = data.resolveExcelSecurityCode(trimToEmpty(item.getFld004()));
            SecurityInfoBo security = data.securities.get(code);
            if (security == null) {
                continue;
            }
            List<RelatedRatingCompanyDto> candidates = data.ratingCompanies.getOrDefault(code, Collections.emptyList());
            // 担保债按页面顺序初始化担保人，优先回显已有担保人
            RelatedRatingCompanyDto guarantor = SecurityPoolCheckRules.defaultGuarantor(security, candidates);
            if (!CreditBondSpecialInboundRule.isAbs(security)) {
                if (guarantor != null) {
                    item.setFld012(guarantor.getCompanyCode());
                    item.setFld013(guarantor.getCompanyName());
                }
                continue;
            }
            item.setFld020(guarantor == null ? null : guarantor.getCompanyCode());
            if (!candidates.isEmpty()) {
                item.setFld012(candidates.get(0).getCompanyCode());
                item.setFld013(candidates.get(0).getCompanyName());
            }
            // ABS 权益人继续优先使用已确认或占用的身份
            SecurityInfoBo identity = identities.get(code);
            if (identity != null) {
                if (candidates.stream().anyMatch(candidate -> candidate.getCompanyCode().equals(identity.getIssuerCode()))) {
                    item.setFld012(identity.getIssuerCode());
                    item.setFld013(identity.getIssuer());
                } else {
                    item.setFld014(identity.getIssuerCode());
                    item.setFld015(identity.getIssuer());
                }
            }
        }
    }

    /**
     * 为当前页补齐标的证券的主体候选和自选权益人
     *
     * 执行顺序：
     * 1. 按标的代码查询证券主档，查到主档后再查关联评级主体，同一标的复用本页查询结果
     * 2. 回填证券类型、ABS 标识、担保信息和关联评级主体候选
     * 3. 按已保存的自选权益人代码查询并回填主体，同一代码复用本页查询结果
     *
     * @param records 当前页导入明细
     */
    private void fillRatingCompanyOptions(List<CrmwPoolExcelImportItemDto> records) {
        Map<String, SecurityInfoBo> securityInfoMap = new HashMap<>();
        Map<String, List<RelatedRatingCompanyDto>> relatedMap = new HashMap<>();
        Map<String, SelfSelectedRightsHolderDto> selfMap = new HashMap<>();
        for (CrmwPoolExcelImportItemDto dto : records) {
            // 1. 按标的证券代码查主档和关联主体，同一代码复用本页结果
            String code = trimToEmpty(dto.getSecurityCode());
            if (!securityInfoMap.containsKey(code)) {
                SecurityInfoBo info = securityPoolAdjustMapper.querySecurityBoByCode(code);
                securityInfoMap.put(code, info);
                List<RelatedRatingCompanyDto> related = info == null ? Collections.emptyList()
                        : securityPoolAdjustMapper.queryRelatedRatingCompanyList(code);
                relatedMap.put(code, related == null ? Collections.emptyList() : related);
                absIdentityService.rememberRelated(code, related);
            }
            // 2. 回填证券属性、担保信息和关联评级主体候选
            SecurityInfoBo info = securityInfoMap.get(code);
            if (info != null) {
                dto.setSecurityType(info.getSecurityType());
                dto.setAbsFlag(info.getAbsFlag());
                dto.setGuarantFlag(info.getGuarantFlag());
                dto.setGuarantor(info.getGuarantor());
                dto.setInnerGuarantorRating(info.getInnerGuarantorRating());
            }
            List<RelatedRatingCompanyDto> related = relatedMap.get(code);
            dto.setRelatedRatingCompanies(related);
            // 3. 已保存自选权益人代码时回填对应主体，同一代码复用本页结果
            if (!isBlank(dto.getSelfSelectedRightsHolderCode())) {
                String selfCode = dto.getSelfSelectedRightsHolderCode();
                if (!selfMap.containsKey(selfCode)) {
                    // 按主体编码两段式查询自选权益人并补全内外评
                    SelfSelectedRightsHolderDto selfCandidate = AbsIdentityService.querySelfSelectedRightsHolderByCode(
                            securityPoolAdjustMapper, selfCode);
                    selfMap.put(selfCode, selfCandidate);
                    if (selfCandidate != null) absIdentityService.rememberSelf(Collections.singletonList(selfCandidate));
                }
                SelfSelectedRightsHolderDto self = selfMap.get(selfCode);
                if (self != null) {
                    dto.setSelfSelectedRightsHolder(self);
                }
            }
        }
    }

    /**
     * 保存当前导入行的权益人/担保人选择，并使本批旧校验结果失效
     *
     * 执行顺序：
     * 1. 检查请求、导入明细 ID 和当前用户 ID 是否为空
     * 2. 锁定导入批次，确认批次尚未提交，避免与校验、提交等操作交叉执行
     * 3. 按批次号和明细 ID 查询有效导入行，确认该明细属于当前批次
     * 4. 规范化关联主体及自选权益人代码，空字符串转为 null；复核候选资格并由服务端回填名称，编辑时允许暂不选择主体
     * 5. 仅更新当前行的主体选择，其他相同证券代码的导入行保留各自选择
     * 6. 清空本批所有行的旧校验结果及批次校验快照，清除校验结果筛选并补齐有效页码，回查任务和明细
     *
     * @param req 携带批次号、明细 ID、主体选择和分页条件的修改请求
     * @return 保存后的批次任务及当前页明细，主体修改后须重新校验
     */
    @Transactional(rollbackFor = Exception.class)
    public CrmwPoolExcelImportDto editRatingCompany(CrmwPoolExcelImportReq req) {
        // 1. 检查请求中的明细 ID 和当前用户
        if (req == null || req.getItemId() == null || isBlank(req.getCurrentUserId())) {
            throw new BizException("导入明细 ID 和当前用户 ID 不能为空");
        }
        // 锁定批次，避免修改与校验、提交同时执行
        // 2. 锁定批次并确认尚未提交
        SysImpTmpBo batch = requireBatchForUpdate(req.getImpId());
        if ("1".equals(batch.getSaveRslt())) {
            throw new BizException("该批次已提交，不能修改主体选择");
        }
        // 3. 校验目标池权限并确认导入行属于当前批次
        validateExcelImportPermission(req.getCurrentUserId().trim(), parsePoolId(batch.getFld004()), batch.getFld005());
        SysImpTmpDetlBo selection = crmwPoolExcelImportMapper.queryItemById(batch.getImpId(), req.getItemId());
        if (selection == null) {
            throw new BizException("导入明细不存在或不属于当前批次");
        }
        // 4. 规范化本行主体选择并复核候选资格
        selection.setFld012(trimToNull(req.getRelatedCompanyCode()));
        if (req.getGuarantorCode() != null) {
            // 清理文本并将空白统一为 null
            selection.setFld020(trimToNull(req.getGuarantorCode()));
        }
        // 清理文本并将空白统一为 null
        selection.setFld014(trimToNull(req.getSelfSelectedRightsHolderCode()));
        // 复核候选资格并从服务端回填名称，允许编辑时暂不选择主体
        resolveImportedRatingCompany(selection, false);
        // 5. 保存本行选择
        Date now = new Date();
        selection.setUpdtTime(now);
        if (crmwPoolExcelImportMapper.editRatingCompany(selection) == 0) {
            throw new BizException("导入明细不存在或不属于当前批次");
        }
        // 6. 只更新批次标记，避免每选一次主体都重写整批明细
        batch.setFld007(RATING_EDITED);
        batch.setPassCount(0);
        batch.setFailCount(0);
        batch.setChkRslt("0");
        batch.setChkDscr("主体选择已更新，请重新校验");
        SnapshotSummary invalidated = ExcelImportCheckSnapshotService.readSummary(objectMapper, batch);
        if (invalidated != null) {
            // 主体修改使整批校验结果失效
            excelImportCheckSnapshotService.removeSnapshot(batch, invalidated);
        }
        batch.setResultJson(null);
        batch.setUpdtTime(now);
        crmwPoolExcelImportMapper.editBatchCheckResult(batch);
        // 7. 批次标记为待校验后，整批行数就是待校验数
        int totalCount = batch.getTotalCount() == null ? 0 : batch.getTotalCount();
        CrmwPoolExcelImportDto task = toTaskDto(batch, totalCount);
        if (req.isReturnEditedItemOnly()) {
            // 清除本次回显的旧状态并保留勾选
            markRatingItemPending(selection);
            CrmwPoolExcelImportItemDto edited = toItemDto(selection);
            fillRatingCompanyOptions(Collections.singletonList(edited));
            task.setEditedItem(edited);
            return task;
        }
        req.setChkRslt(null);
        if (req.getPageIndex() <= 0) {
            req.setPageIndex(1);
        }
        // 状态筛选范围变化时重新查询当前页，复用本次已加载的批次
        task.setItems(loadItemPage(req, batch));
        return task;
    }

    /**
     * 取消未提交的 CRMW Excel 导入任务
     *
     * 执行顺序：
     * 1. 锁定导入批次，确认尚未提交后才允许取消
     * 2. 清理本批分页校验结果，再将原始明细和批次标记为删除
     *
     * @param req 待取消任务的导入批次号
     */
    @Transactional(rollbackFor = Exception.class)
    public void cancelImport(CrmwPoolExcelImportReq req) {
        // 1. 检查批次号，锁定批次并确认尚未提交
        if (req == null || isBlank(req.getImpId())) {
            throw new BizException("导入批次号不能为空");
        }
        // 取得 Excel 导入批次
        SysImpTmpBo batch = requireBatchForUpdate(req.getImpId());
        if ("1".equals(batch.getSaveRslt())) {
            throw new BizException("该批次已提交，不能取消");
        }
        // 2. 清理本批校验结果，再标记明细和批次已删除
        SnapshotSummary cancelledSnapshot = ExcelImportCheckSnapshotService.readSummary(objectMapper, batch);
        if (cancelledSnapshot != null) {
            // 清除已取消批次的校验明细
            excelImportCheckSnapshotService.removeSnapshot(batch, cancelledSnapshot);
            batch.setResultJson(null);
        }
        crmwPoolExcelImportMapper.deleteItemsByImpIdSoft(batch.getImpId());
        crmwPoolExcelImportMapper.deleteBatchSoft(batch.getImpId());
    }

    /**
     * 校验 CRMW Excel 批次，保存逐行结果和完整调整提示
     *
     * 可调整项保留原校验提示，主档错误和 ABS 主体身份冲突仍阻断调库
     *
     * 执行顺序：
     * 1. 检查批次未提交、明细非空，并校验目标池和当前用户导入权限
     * 2. 检查重复组合和本批 ABS 主体冲突，逐行回填凭证和标的主档
     * 3. 同凭证已展开的关联标的沿用校验结果，其余行执行 Excel 调库校验，保留业务提示
     * 4. 映射主项及联动、互斥、关联项，记录来源明细的校验状态
     * 5. 按实际组合、目标池和方向去重，显式手工项优先，再汇总可提交和失败条数
     * 6. 分页请求批量回写原始明细并保存校验版本，旧请求保存整批结果
     * 7. 按请求的页大小返回本批任务和首屏明细
     *
     * @param req 批次号、当前用户及分页条件
     * @return 包含逐行结果、调整提示和流程候选的导入任务
     */
    @Transactional(rollbackFor = Exception.class)
    public CrmwPoolExcelImportDto checkImport(CrmwPoolExcelImportReq req) {
        // 1. 检查批次状态、明细及目标池导入权限
        if (req == null || isBlank(req.getImpId())) {
            throw new BizException("导入批次号不能为空");
        }
        // 按批次号加载导入批次
        SysImpTmpBo batch = requireBatchForUpdate(req.getImpId());
        if ("1".equals(batch.getSaveRslt())) {
            throw new BizException("该批次已提交，不能再次校验");
        }
        // 优先使用本次请求的经办人，未填写时沿用批次经办人
        String opterId = !isBlank(req.getCurrentUserId()) ? req.getCurrentUserId().trim() : batch.getOpterId();
        // 按勾选范围读取本次参与校验的来源行
        List<SysImpTmpDetlBo> items = selectImportItems(req, batch);
        if (items.isEmpty()) {
            throw new BizException("导入明细为空");
        }
        // 解析目标池 ID，并加载启用叶子 CRMW 池
        InvestmentPoolBo pool = requireTargetPool(parsePoolId(batch.getFld004()));
        // 校验 Excel 导入权限
        validateExcelImportPermission(opterId, pool.getId(), pool.getPoolName());

        boolean inbound = "in".equals(batch.getFld001());
        String adjustMode = inbound ? AdjustMode.IN.getCode() : AdjustMode.OUT.getCode();
        Date now = new Date();
        int total = req.getItemSelectionMode() == null ? items.size()
                : (batch.getTotalCount() == null ? 0 : batch.getTotalCount());
        boolean ratingEdited = RATING_EDITED.equals(batch.getFld007());
        if (items.size() < total) {
            // 保留未勾选的预检失败说明，清除已取消勾选的旧通过和旧校验失败状态
            resetSkippedItems(batch, items, ratingEdited, now);
        }
        if (ratingEdited) {
            // 本次已按原状态还原勾选，校验时不沿用旧结论
            items.forEach(this::markRatingItemPending);
            batch.setFld007(null);
        }
        Map<String, SecurityInfoDetailDto> infoCache = new HashMap<>();
        List<CrmwPoolExcelImportCheckItemDto> checkItems = new ArrayList<>();
        Map<String, CrmwPoolExcelImportCheckItemDto> expandedRelatedItems = new HashMap<>();

        // 2. 先排除重复组合，再检查同批 ABS 主体选择
        Set<String> seenKeys = new HashSet<>();
        Set<Long> duplicateIds = new HashSet<>();
        Map<String, Set<String>> selections = new HashMap<>();
        for (SysImpTmpDetlBo item : items) {
            String crmwScode = trimToEmpty(item.getFld001());
            String securityCode = trimToEmpty(item.getFld004());
            String key = (crmwScode + "|" + securityCode).toUpperCase(Locale.ROOT);
            if (!crmwScode.isEmpty() && !securityCode.isEmpty() && !seenKeys.add(key)) {
                duplicateIds.add(item.getId());
                continue;
            }
            // 判断文本是否未填写，再清理文本并将空值统一为空字符串
            String selected = !isBlank(item.getFld014()) ? trimToEmpty(item.getFld014()) : trimToEmpty(item.getFld012());
            if (!selected.isEmpty()) {
                selections.computeIfAbsent(securityCode, code -> new HashSet<>()).add(selected);
            }
        }
        Map<String, String> identityFailures = selections.values().stream().anyMatch(codes -> codes.size() > 1)
                // 同一标的可搭配不同凭证，校验前检查同批 ABS 主体一致性
                ? absIdentityService.queryBatchIdentityFailures(selections) : Collections.emptyMap();

        // 回填主档并记录凭证或标的的数据错误
        for (SysImpTmpDetlBo item : items) {
            List<String> preReasons = new ArrayList<>();
            // 统一导入代码的空值和首尾空格，供必填检查及主档匹配使用
            String crmwScode = trimToEmpty(item.getFld001());
            // 统一导入代码的空值和首尾空格，供必填检查及主档匹配使用
            String securityCode = trimToEmpty(item.getFld004());
            if (crmwScode.isEmpty()) {
                preReasons.add("CRMW代码为空");
            }
            if (securityCode.isEmpty()) {
                preReasons.add("证券代码为空");
            }
            if (duplicateIds.contains(item.getId())) {
                preReasons.add(DUPLICATE_COMBINATION);
            }
            // 回填凭证与标的主数据展示字段
            fillSecurityDisplay(item, infoCache);
            if (preReasons.isEmpty()) {
                // 校验凭证与标的主数据是否可导入
                preReasons.addAll(validateComboMasterData(item, infoCache));
            }
            item.setFld009(String.valueOf(pool.getId()));
            item.setFld010(PoolType.CRMW.getCode());

            if (!preReasons.isEmpty()) {
                // 记录当前行前置校验失败，按请求类型决定何时回写
                markItemFail(item, preReasons, now, req.isPagedCheckResults());
                // 构建前置失败的手工校验结果项
                checkItems.add(buildFailManualItem(item, pool, adjustMode, preReasons));
                continue;
            }

            // 3. 复用同凭证已展开的关联项，其余行进入调库校验
            String certificateKey = crmwScode + "|";
            CrmwPoolExcelImportCheckItemDto expanded = expandedRelatedItems.get(certificateKey + securityCode);
            if (expanded != null && !identityFailures.containsKey(securityCode)) {
                item.setChkRslt(expanded.isCanAdjust() ? "1" : "2");
                item.setChkDscr("已并入第" + expanded.getSourceRowNo() + "行同券组");
                item.setUpdtTime(now);
                if (!req.isPagedCheckResults()) {
                    crmwPoolExcelImportMapper.editItemCheckResult(item);
                }
                continue;
            }

            AdjustCheckReq checkReq = new AdjustCheckReq();
            checkReq.setSecurityCode(securityCode);
            // 解析标的简称
            checkReq.setSecurityShortName(resolveShortName(item.getFld005(), securityCode, infoCache));
            // 统一主档展示字段的空值，避免把空白文本传入校验
            checkReq.setSecurityType(trimToNull(item.getFld006()));
            // 统一主档展示字段的空值，避免把空白文本传入校验
            checkReq.setCrmwName(trimToNull(item.getFld002()));
            checkReq.setCrmwScode(crmwScode);
            // 空凭证类型回退为 crmw
            checkReq.setCrmwStype(resolveCrmwStype(item.getFld008()));
            AdjustCheckReq.CheckItem checkItem = new AdjustCheckReq.CheckItem();
            checkItem.setTargetPoolId(pool.getId());
            checkItem.setTargetPoolName(pool.getPoolName());
            checkItem.setPoolType(PoolType.CRMW.getCode());
            checkItem.setAdjustMode(adjustMode);
            checkReq.setItems(Collections.singletonList(checkItem));

            AdjustCheckDto checkDto;
            RatingCompany company;
            try {
                // 使用本行已保存的选择执行核心校验
                company = resolveImportedRatingCompany(item, true);
                checkReq.setSecurityInfo(company.securityInfo);
                checkReq.setSelectedRatingCompany(company.selection);
                if (company.abs) {
                    checkReq.setGuarantorCode(item.getFld020());
                    checkReq.setRightsHolderCode(item.getFld012());
                    checkReq.setSelfSelectedRightsHolderCode(item.getFld014());
                } else {
                    checkReq.setGuarantorCode(company.companyCode);
                }
                checkDto = crmwPoolAdjustService.checkExcelAdjust(checkReq);
            } catch (BizException e) {
                List<String> reasons = Collections.singletonList(e.getMessage());
                // 将导入明细标记为校验失败并回写临时表
                markItemFail(item, reasons, now, req.isPagedCheckResults());
                // 构建前置失败的手工校验结果项
                checkItems.add(buildFailManualItem(item, pool, adjustMode, reasons));
                continue;
            }

            List<AdjustCheckDto.CheckResultItem> resultItems =
                    checkDto.getItems() == null ? new ArrayList<>() : checkDto.getItems();
            // 4. 映射展开项，并按手工主项记下来源行的校验状态
            boolean manualPass = false;
            List<String> tips = new ArrayList<>();
            String identityFailure = identityFailures.get(securityCode);
            for (AdjustCheckDto.CheckResultItem ri : resultItems) {
                if (identityFailure != null) {
                    // 保留原校验原因，整组展示但不可提交
                    List<String> reasons = ri.getFailReasons() == null
                            ? new ArrayList<>() : new ArrayList<>(ri.getFailReasons());
                    if (!reasons.contains(identityFailure)) {
                        reasons.add(identityFailure);
                    }
                    ri.setFailReasons(reasons);
                    ri.setCanAdjust(false);
                    ri.setFlowOptions(Collections.emptyList());
                }
                // 映射单笔校验结果为导入校验行
                CrmwPoolExcelImportCheckItemDto mapped = mapCheckResult(item, ri, pool, infoCache);
                mapped.setSelectedRatingCompany(company.selection);
                mapped.setRatingCompanyName(company.selection.getCompanyName());
                mapped.setRatingCompanyCode(company.selection.getCompanyCode());
                // 只用手工主项判断来源导入行是否通过
                if (isManualTag(mapped.getItemTag()) && mapped.isCanAdjust()) {
                    manualPass = true;
                }
                tips.addAll(mapped.getFailReasons());
                checkItems.add(mapped);
                // 后续导入行只复用本批目标池的同券结果
                if (ItemType.RELATED.getCode().equals(mapped.getItemTag()) && pool.getId().equals(mapped.getTargetPoolId())) {
                    expandedRelatedItems.putIfAbsent(certificateKey + mapped.getSecurityCode(), mapped);
                }
            }
            if (manualPass) {
                item.setChkRslt("1");
                String description = tips.isEmpty() ? "校验通过" : "调整提示：" + String.join("；", tips);
                item.setChkDscr(description);
                item.setUpdtTime(now);
                if (!req.isPagedCheckResults()) {
                    crmwPoolExcelImportMapper.editItemCheckResult(item);
                }
            } else {
                List<String> failReasons = new ArrayList<>();
                for (CrmwPoolExcelImportCheckItemDto ci : checkItems) {
                    if (item.getId() != null && item.getId().equals(ci.getSourceItemId())
                            // 只汇总本来源手工主项的失败原因
                            && isManualTag(ci.getItemTag()) && !ci.isCanAdjust()
                            && ci.getFailReasons() != null) {
                        failReasons.addAll(ci.getFailReasons());
                    }
                }
                if (failReasons.isEmpty()) {
                    failReasons.add("校验未通过");
                }
                // 将导入明细标记为校验失败并回写临时表
                markItemFail(item, failReasons, now, req.isPagedCheckResults());
            }
        }

        // 5. 显式手工项优先去重，再统计导入行和展开项的校验结果
        Map<String, CrmwPoolExcelImportCheckItemDto> uniqueItems = new LinkedHashMap<>();
        for (CrmwPoolExcelImportCheckItemDto ci : checkItems) {
            String key = ci.getCrmwScode() + "|" + ci.getSecurityCode() + "|"
                    + ci.getTargetPoolId() + "|" + ci.getAdjustMode();
            CrmwPoolExcelImportCheckItemDto existing = uniqueItems.get(key);
            // 判断当前项是否由 Excel 主行显式发起
            if (existing == null || isManualTag(ci.getItemTag())) {
                uniqueItems.put(key, ci);
            }
        }
        checkItems = new ArrayList<>(uniqueItems.values());
        int pass = 0;
        int fail = 0;
        for (SysImpTmpDetlBo item : items) {
            item.setFld017(null);
            if ("1".equals(item.getChkRslt())) {
                pass++;
            } else if ("2".equals(item.getChkRslt())) {
                fail++;
            }
        }
        int checkPass = 0;
        int checkFail = 0;
        for (CrmwPoolExcelImportCheckItemDto ci : checkItems) {
            if (ci.isCanAdjust()) {
                checkPass++;
            } else {
                checkFail++;
            }
        }
        // 6. 先批量回写原始行，再保存本轮校验结果和批次摘要
        if (req.isPagedCheckResults()) {
            excelImportCheckSnapshotService.saveSourceChecks(batch.getImpId(), items, true);
        }
        batch.setPassCount(pass);
        batch.setFailCount(fail);
        int selectedFail = items.size() - pass;
        boolean allOk = selectedFail == 0 && checkFail == 0;
        batch.setChkRslt(allOk ? "1" : "2");
        if (allOk) {
            long tipCount = checkItems.stream().filter(ci -> ci.getFailReasons() != null
                    && !ci.getFailReasons().isEmpty()).count();
            batch.setChkDscr(tipCount == 0 ? "全部校验通过（含调库展开项 " + checkItems.size() + " 条）"
                    : "全部可提交，其中 " + tipCount + " 条含调整提示");
        } else {
            batch.setChkDscr("本次勾选明细失败 " + selectedFail + " 条，校验结果失败 " + checkFail + " 条");
        }
        // 将调库校验结果序列化写入 result_json
        batch.setResultJson(req.isPagedCheckResults()
                ? excelImportCheckSnapshotService.replaceCrmwSnapshot(batch, checkItems)
                : buildCheckResultJson(checkItems, checkPass, checkFail));
        batch.setUpdtTime(now);
        crmwPoolExcelImportMapper.editBatchCheckResult(batch);

        // 7. 部分勾选且前端延迟加载时只返回任务摘要，否则返回首屏明细
        FilterCounts counts = FilterCounts.forBatch(total, pass, fail, true);
        CrmwPoolExcelImportDto dto = toTaskDto(batch, counts.getUnverified());
        if (items.size() < total) {
            if (!req.isDeferItemPage()) {
                CrmwPoolExcelImportReq first = new CrmwPoolExcelImportReq();
                first.setImpId(batch.getImpId());
                first.setPageIndex(1);
                first.setPageSize(req.getPageSize());
                // 兼容需要直接返回明细首屏的调用方
                dto.setItems(loadItemPage(first, batch));
            }
            return dto;
        }
        int pageSize = req.getPageSize();
        List<CrmwPoolExcelImportItemDto> firstPage = items.stream().limit(pageSize)
                // 将保存的导入明细转换成展示对象
                .map(this::toItemDto).collect(Collectors.toList());
        // 补齐首屏明细的评级主体候选和自选权益人
        fillRatingCompanyOptions(firstPage);
        dto.setItems(new ExcelImportItemPage<>(firstPage, 1, pageSize, null, counts, counts));
        return dto;
    }

    /**
     * 按勾选基准和例外 ID 取得本次校验来源行
     *
     * 执行顺序：
     * 1. 未筛选的整批请求沿用一次读取
     * 2. 按基准查询主键并应用跨页反选，确认勾选非空
     * 3. 分批读取当前批次明细并核对归属
     *
     * @param req 明细勾选范围
     * @param batch 当前批次
     * @return 按 Excel 原始顺序排列的校验行
     */
    private List<SysImpTmpDetlBo> selectImportItems(CrmwPoolExcelImportReq req, SysImpTmpBo batch) {
        String mode = req.getItemSelectionMode();
        List<Long> changes = req.getItemSelectionIds();
        // 1. 全选和首次校验前未出现预检失败行的默认勾选无需查询主键列表
        boolean allEligible = "eligible".equals(mode) && batch.getResultJson() == null
                && Integer.valueOf(0).equals(batch.getFailCount())
                && !RATING_EDITED.equals(batch.getFld007());
        if (mode == null || (("all".equals(mode) || allEligible) && (changes == null || changes.isEmpty()))) {
            return crmwPoolExcelImportMapper.queryAllByImpId(batch.getImpId());
        }
        // 2. 对整批基准应用跨页反选，筛选条件不参与校验
        Set<Long> ids = new LinkedHashSet<>();
        if ("passed".equals(mode) || "eligible".equals(mode) || "all".equals(mode)) {
            ids.addAll(crmwPoolExcelImportMapper.queryItemSelectionIds(batch.getImpId(), mode));
        } else if (!"none".equals(mode)) {
            throw new BizException("明细勾选方式无效");
        }
        if (changes != null) {
            for (Long id : new LinkedHashSet<>(changes)) {
                if (!ids.add(id)) {
                    ids.remove(id);
                }
            }
        }
        if (ids.isEmpty()) {
            throw new BizException("请至少勾选一条导入明细");
        }
        // 3. 查询已按批次和有效标志限定，数量不一致说明含有无效主键
        List<SysImpTmpDetlBo> selected = loadImportItemsByIds(batch, ids);
        if (selected.size() != ids.size()) {
            throw new BizException("勾选的导入明细不属于当前批次");
        }
        return selected;
    }

    /**
     * 按主键分批读取校验或提交来源行
     *
     * 执行顺序：
     * 1. 整批选择只读一次，部分选择每次最多读取 2000 行
     * 2. 跨分片时按原始行号和主键恢复顺序，保证去重和联动顺序一致
     *
     * @param batch 当前批次
     * @param ids 本次来源主键
     * @return 当前批次中匹配的明细
     */
    private List<SysImpTmpDetlBo> loadImportItemsByIds(SysImpTmpBo batch, Set<Long> ids) {
        // 1. 整批操作避免拆成大量主键查询
        if (ids.size() > QUERY_BATCH_SIZE && Integer.valueOf(ids.size()).equals(batch.getTotalCount())) {
            return crmwPoolExcelImportMapper.queryAllByImpId(batch.getImpId()).stream()
                    .filter(row -> ids.contains(row.getId())).collect(Collectors.toList());
        }
        List<Long> keys = new ArrayList<>(ids);
        List<SysImpTmpDetlBo> rows = new ArrayList<>(keys.size());
        for (int i = 0; i < keys.size(); i += QUERY_BATCH_SIZE) {
            int end = Math.min(i + QUERY_BATCH_SIZE, keys.size());
            rows.addAll(crmwPoolExcelImportMapper.queryItemsByIds(batch.getImpId(), keys.subList(i, end)));
        }
        // 2. 单个分片已经在数据库按原始行号排序
        if (keys.size() > QUERY_BATCH_SIZE) {
            rows.sort(Comparator.comparing(SysImpTmpDetlBo::getRowNo).thenComparing(SysImpTmpDetlBo::getId));
        }
        return rows;
    }

    /**
     * 清理已取消勾选的旧通过和旧校验失败状态，未选的预检失败行保持不变
     *
     * 执行顺序：
     * 1. 已完成过校验时，检查是否存在未参与本次校验的旧通过或旧校验失败行
     * 2. 仅在存在旧状态需要清理或编辑过评级主体时，查出主键并分批恢复为待校验
     *
     * @param batch 当前导入批次
     * @param selected 本次校验行
     * @param ratingEdited 是否修改过评级主体
     * @param now 本次操作时间
     */
    private void resetSkippedItems(SysImpTmpBo batch, List<SysImpTmpDetlBo> selected, boolean ratingEdited, Date now) {
        // 1. 未勾选的预检失败行保留原状态和说明，仅清理取消勾选的旧通过和旧校验失败行
        if (!ratingEdited) {
            boolean wasChecked = batch.getResultJson() != null && !"0".equals(batch.getChkRslt());
            if (!wasChecked) {
                return;
            }
            int skippedChecked = (batch.getPassCount() == null ? 0 : batch.getPassCount())
                    + (batch.getFailCount() == null ? 0 : batch.getFailCount());
            for (SysImpTmpDetlBo row : selected) {
                if ("1".equals(row.getChkRslt()) || "2".equals(row.getChkRslt())) {
                    skippedChecked--;
                }
            }
            if (skippedChecked <= 0) {
                return;
            }
        }
        // 2. 只清理取消勾选的旧通过和旧校验失败行，普通待校验和预检失败行无需更新
        Set<Long> stale = new HashSet<>(crmwPoolExcelImportMapper.queryItemSelectionIds(batch.getImpId(), "checked"));
        selected.forEach(row -> stale.remove(row.getId()));
        List<Long> ids = new ArrayList<>(stale);
        for (int i = 0; i < ids.size(); i += QUERY_BATCH_SIZE) {
            int end = Math.min(i + QUERY_BATCH_SIZE, ids.size());
            crmwPoolExcelImportMapper.resetItemStatusByIds(batch.getImpId(), ids.subList(i, end), now);
        }
    }

    /**
     * 按 CRMW Excel 校验结果提交整批组合调库申请
     *
     * 整批提交处于同一事务；业务提示不代表免审批，数据库异常仍整批回滚
     *
     * 执行顺序：
     * 1. 检查批次未提交，并筛选可提交校验项，没有有效项时结束并提示
     * 2. 确定经办人、调整原因和意见，复核批次目标池及当前用户导入权限
     * 3. 检查勾选项实际目标池的导入权限，按来源行分组并复核主体资格
     * 4. 存在直通项时，携带 Excel 来源按最终审批口径提前复核整批
     * 5. 保留实际流程选择，逐组委托核心服务写日志、步骤和申请快照
     * 6. 按手工主项回写来源明细保存结果，并更新批次提交状态和结果快照
     * 7. 返回批次状态和调库日志 ID，旧请求另外返回完整校验结果
     *
     * @param req 批次号、经办人、原因意见及已选择流程的校验项
     * @return 提交后的导入任务及调库日志 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public CrmwPoolExcelImportDto submitImport(CrmwPoolExcelImportReq req) {
        // 1. 检查批次未提交，并筛选本次可提交项
        if (req == null || isBlank(req.getImpId())) {
            throw new BizException("导入批次号不能为空");
        }
        // 按批次号加载导入批次
        SysImpTmpBo batch = requireBatchForUpdate(req.getImpId());
        if ("1".equals(batch.getSaveRslt())) {
            throw new BizException("该批次已提交，请勿重复提交");
        }
        // 从批次快照中筛选可提交项，并把本次所选流程更新到同一份结果列表
        if ("0".equals(batch.getChkRslt()) || isBlank(batch.getResultJson())) {
            throw new BizException("请先完成导入校验");
        }
        // 分页校验先核对版本，再按勾选范围读取服务器保存的校验结果
        SnapshotSummary summary = ExcelImportCheckSnapshotService.readSummary(objectMapper, batch);
        if (summary != null || req.getCheckVersion() != null) {
            excelImportCheckSnapshotService.requireVersion(summary, req.getCheckVersion());
        }
        Map<Long, CrmwPoolExcelImportCheckItemDto> savedManualBySource = new HashMap<>();
        List<CrmwPoolExcelImportCheckItemDto> savedCheckItems = summary == null ? parseCheckItems(batch.getResultJson())
                : excelImportCheckSnapshotService.queryCrmwSubmission(batch, summary, req, savedManualBySource);
        if (savedCheckItems == null) {
            throw new BizException("校验结果数据不完整，请重新校验");
        }
        // 分页模式已由服务端按索引核对勾选并应用流程改选
        if (summary != null) {
            req.setCheckItems(savedCheckItems);
        }
        List<CrmwPoolExcelImportCheckItemDto> checkItems = filterSubmittableCheckItems(req, savedCheckItems);
        // 2. 确定经办人及原因意见，复核目标池导入权限
        String opterId = !isBlank(req.getCurrentUserId()) ? req.getCurrentUserId().trim() : batch.getOpterId();
        // 优先使用本次请求的经办人姓名，未填写时沿用批次姓名
        String opterName = !isBlank(req.getCurrentUserName()) ? req.getCurrentUserName().trim() : batch.getOpterName();
        // 检查经办人 ID 是否已明确，缺失时不能提交
        if (isBlank(opterId)) {
            throw new BizException("经办人 ID 不能为空");
        }
        // 经办人姓名未填写时使用经办人 ID 记录操作人
        if (isBlank(opterName)) {
            opterName = opterId;
        }
        // 本次填写调整原因时更新批次原因
        if (!isBlank(req.getAdjustReason())) {
            batch.setFld002(req.getAdjustReason().trim());
        }
        // 本次填写调整意见时更新批次意见
        if (!isBlank(req.getAdjustAdvice())) {
            batch.setFld003(req.getAdjustAdvice().trim());
        }
        // 解析目标池 ID，并加载启用叶子 CRMW 池
        InvestmentPoolBo pool = requireTargetPool(parsePoolId(batch.getFld004()));
        // 校验 Excel 导入权限
        validateExcelImportPermission(opterId, pool.getId(), pool.getPoolName());

        // 3. 检查各调整项的实际目标池权限，再按来源导入行分组
        Set<Long> permittedPoolIds = new HashSet<>();
        permittedPoolIds.add(pool.getId());
        Map<Long, List<CrmwPoolExcelImportCheckItemDto>> groupMap = new LinkedHashMap<>();
        for (CrmwPoolExcelImportCheckItemDto ci : checkItems) {
            Long targetPoolId = ci.getTargetPoolId();
            if (targetPoolId == null) {
                throw new BizException("校验结果数据不完整，请重新校验");
            }
            if (permittedPoolIds.add(targetPoolId)) {
                // 同一批次内每个实际目标池只复核一次
                validateExcelImportPermission(opterId, targetPoolId, ci.getTargetPoolName());
            }
            groupMap.computeIfAbsent(ci.getSourceItemId(), key -> new ArrayList<>()).add(ci);
        }

        // 只勾选配套项时，使用同一来源行的默认流程
        for (CrmwPoolExcelImportCheckItemDto item : savedCheckItems) {
            if (item.isCanAdjust() && isManualTag(item.getItemTag())) {
                savedManualBySource.put(item.getSourceItemId(), item);
            }
        }
        Map<Long, SysImpTmpDetlBo> sourceMap = new HashMap<>();
        // 仅加载实际提交的来源行
        for (SysImpTmpDetlBo source : loadImportItemsByIds(batch, groupMap.keySet())) {
            sourceMap.put(source.getId(), source);
        }
        List<CrmwPoolAdjustSubmitReq> submitRequests = new ArrayList<>();
        for (List<CrmwPoolExcelImportCheckItemDto> group : groupMap.values()) {
            // 优先使用已勾选的手工项，只有配套项时由首个已勾选项发起
            CrmwPoolExcelImportCheckItemDto primary = resolvePrimaryItem(group);
            SysImpTmpDetlBo source = sourceMap.get(primary.getSourceItemId());
            if (source == null || !"1".equals(source.getChkRslt())) {
                throw new BizException("导入明细未通过校验，请重新校验");
            }
            // 复核导入行保存的关联主体或自选权益人
            RatingCompany company = resolveImportedRatingCompany(source, true);
            CrmwPoolExcelImportCheckItemDto flowSource = savedManualBySource.get(primary.getSourceItemId());
            if (flowSource == null || isBlank(flowSource.getSelectedFlowKey())) {
                throw new BizException("来源主项没有可用的审批流程，请重新校验");
            }
            // 保留已选流程，并用复核后的评级信息准备申请快照
            CrmwPoolAdjustSubmitReq submitReq = buildSubmitReq(group, primary, flowSource, batch, opterId, opterName, pool);
            if (primary.getSecurityCode().equals(company.securityInfo.getWindCode())) {
                submitReq.setSecurityInfo(company.securityInfo);
            }
            submitReq.setSelectedRatingCompany(company.selection);
            if (company.abs) {
                submitReq.setGuarantorCode(source.getFld020());
                submitReq.setRightsHolderCode(source.getFld012());
                submitReq.setSelfSelectedRightsHolderCode(source.getFld014());
            } else {
                submitReq.setGuarantorCode(company.companyCode);
            }
            submitRequests.add(submitReq);
        }

        // 4. 存在直通项时，携带 Excel 来源复核整批
        if (needsWholeBatchDirectRecheck(submitRequests)) {
            // 将 CRMW Excel 校验项转换为直通预检使用的日志
            crmwPoolAdjustService.recheckBeforeFinalApproval(buildDirectRecheckLogList(checkItems));
        }

        // 5. 使用整批共用的附件和批次号上下文提交
        SysAttachmentService.SubmissionFiles submissionFiles =
                sysAttachmentService.createSubmissionFiles(Collections.<MultipartFile>emptyList(), opterId);
        CrmwPoolAdjustService.BatchNoContext batchNoContext = new CrmwPoolAdjustService.BatchNoContext();
        List<Long> logIds = new ArrayList<>();
        for (CrmwPoolAdjustSubmitReq submitReq : submitRequests) {
            AdjustSubmitDto submitDto = crmwPoolAdjustService.submitAdjustLog(
                    submitReq, submissionFiles, batchNoContext);
            if (submitDto != null && submitDto.getLogIds() != null) {
                logIds.addAll(submitDto.getLogIds());
            }
        }

        // 6. 回写来源明细和批次的提交结果及快照
        Date now = new Date();
        if (summary != null) {
            // 按已提交来源批量更新状态
            excelImportCheckSnapshotService.saveSubmittedSources(batch.getImpId(), groupMap.keySet());
        } else {
            for (Long sourceId : groupMap.keySet()) {
                SysImpTmpDetlBo source = sourceMap.get(sourceId);
                source.setSaveRslt("1");
                source.setSaveDscr("提交成功");
                source.setUpdtTime(now);
                crmwPoolExcelImportMapper.editItemSaveResult(source);
            }
        }

        try {
            ObjectNode node = (ObjectNode) objectMapper.readTree(
                    batch.getResultJson() == null ? "{}" : batch.getResultJson());
            node.put("submitted", true);
            node.put("logCount", logIds.size());
            batch.setResultJson(objectMapper.writeValueAsString(node));
        } catch (Exception e) {
            batch.setResultJson("{\"submitted\":true,\"logCount\":" + logIds.size() + "}");
        }
        batch.setSaveRslt("1");
        batch.setSaveDscr("提交成功，共 " + logIds.size() + " 条调库记录");
        batch.setUpdtTime(now);
        crmwPoolExcelImportMapper.editBatchSaveResult(batch);

        // 7. 分页请求用已保存的批次组装结果，旧请求沿用回查和整批回显
        CrmwPoolExcelImportDto dto = summary == null ? toTaskDto(crmwPoolExcelImportMapper.queryByImpId(batch.getImpId())) : toTaskDto(batch);
        if (summary == null) {
            dto.setCheckItems(savedCheckItems);
        }
        dto.setLogIds(logIds);
        return dto;
    }

    /**
     * 把一组 Excel 校验结果转为 CRMW 调库提交请求
     *
     * 组内关联项跟随触发它的手工主项提交，保留每项实际的标的代码
     *
     * 执行顺序：
     * 1. 以本次发起项填写凭证和实际标的，并带入批次说明和操作人
     * 2. 复制已勾选项的目标池、方向和分组，为本次发起项设置审批流程
     *
     * @param group 按来源组合分组的可提交结果
     * @param primary 本次发起流程的调整项
     * @param flowSource 保存所选或默认审批流程的来源手工项
     * @param batch 导入批次记录
     * @param opterId 本次提交的操作人 ID
     * @param opterName 本次提交的操作人姓名
     * @param pool 投资池配置
     * @return 一组 Excel 调整项对应的调库提交请求
     */
    private CrmwPoolAdjustSubmitReq buildSubmitReq(List<CrmwPoolExcelImportCheckItemDto> group,
                                                   CrmwPoolExcelImportCheckItemDto primary,
                                                    CrmwPoolExcelImportCheckItemDto flowSource,
                                                   SysImpTmpBo batch, String opterId, String opterName,
                                                   InvestmentPoolBo pool) {
        // 1. 以本次发起项填写凭证和实际标的
        CrmwPoolAdjustSubmitReq submitReq = new CrmwPoolAdjustSubmitReq();
        submitReq.setSecurityCode(primary.getSecurityCode());
        submitReq.setSecurityShortName(primary.getSecurityShortName());
        submitReq.setSecurityType(primary.getSecurityType());
        submitReq.setCrmwName(primary.getCrmwName());
        submitReq.setCrmwScode(primary.getCrmwScode());
        // 凭证类型缺失时按 crmw 处理
        submitReq.setCrmwStype(resolveCrmwStype(primary.getCrmwStype()));
        submitReq.setAdjustType(ADJUST_TYPE_EXCEL);
        submitReq.setAdjustReason(batch.getFld002());
        submitReq.setAdjustAdvice(batch.getFld003());
        submitReq.setAdjusterId(opterId);
        submitReq.setAdjusterName(opterName);

        List<CrmwPoolAdjustSubmitReq.AdjustItem> submitItems = new ArrayList<>();
        // 2. 只创建已勾选的调整项，配套项单独提交时也能发起流程
        for (CrmwPoolExcelImportCheckItemDto ci : group) {
            CrmwPoolAdjustSubmitReq.AdjustItem si = new CrmwPoolAdjustSubmitReq.AdjustItem();
            si.setSecurityCode(ci.getSecurityCode());
            si.setSecurityShortName(ci.getSecurityShortName());
            si.setSecurityType(ci.getSecurityType());
            si.setTargetPoolId(ci.getTargetPoolId());
            // 检查该值是否已填写
            si.setTargetPoolName(!isBlank(ci.getTargetPoolName()) ? ci.getTargetPoolName() : pool.getPoolName());
            si.setPoolType(PoolType.CRMW.getCode());
            si.setAdjustMode(ci.getAdjustMode());
            si.setAdjustGroupKey(ci.getAdjustGroupKey());
            si.setItemTag(ci == primary ? ItemType.MANUAL.getCode() : ci.getItemTag());
            if (ci == primary) {
                si.setFlowId(flowSource.getFlowId());
                si.setFlowKey(flowSource.getFlowKey());
                si.setFlowType(flowSource.getFlowType());
            }
            si.setAdjustmentNote(ci.getAdjustNote());
            submitItems.add(si);
        }
        submitReq.setItems(submitItems);
        return submitReq;
    }

    /**
     * 判断 Excel 整批提交前是否需要提前复核
     *
     * 执行顺序：
     * 1. 遍历手工调整项，检查是否有流程无需人工审批即可完成
     *
     * @param submitRequests 按来源行整理的调库请求
     * @return true=至少一个手工项可直接生效，需要整批复核，false=没有可直接生效的手工项，无需整批复核
     */
    private boolean needsWholeBatchDirectRecheck(List<CrmwPoolAdjustSubmitReq> submitRequests) {
        return submitRequests.stream().flatMap(req -> req.getItems().stream())
                .filter(item -> ItemType.MANUAL.getCode().equals(item.getItemTag()))
                .anyMatch(item -> crmwPoolAdjustService.isDirectAdjustFlow(item.getFlowId(), item.getFlowKey()));
    }

    /**
     * 将 CRMW Excel 校验项转换为直通预检使用的日志
     *
     * 执行顺序：
     * 1. 逐项复制实际凭证、标的、调整方向和目标池信息
     * 2. 标记 Excel 来源，使直通预检与正式提交采用相同的业务提示口径
     * 3. 返回完整日志列表，不写入数据库
     *
     * @param checkItems 本次可提交的完整校验项
     * @return 直通预检使用的临时日志列表
     */
    private List<IpAdjustLogBo> buildDirectRecheckLogList(List<CrmwPoolExcelImportCheckItemDto> checkItems) {
        // 1. 复制实际凭证、标的、调整方向及目标池
        List<IpAdjustLogBo> logs = new ArrayList<>();
        for (CrmwPoolExcelImportCheckItemDto item : checkItems) {
            IpAdjustLogBo log = new IpAdjustLogBo();
            log.setSecurityCode(item.getSecurityCode());
            log.setSecurityShortName(item.getSecurityShortName());
            log.setSecurityType(item.getSecurityType());
            log.setCrmwName(item.getCrmwName());
            log.setCrmwScode(item.getCrmwScode());
            // 空凭证类型回退为 crmw
            log.setCrmwStype(resolveCrmwStype(item.getCrmwStype()));
            log.setAdjustMode(item.getAdjustMode());
            // 2. 标记 Excel 来源，使预检与正式提交使用相同提示口径
            log.setAdjustType(ADJUST_TYPE_EXCEL);
            log.setTargetPoolId(item.getTargetPoolId());
            log.setTargetPoolName(item.getTargetPoolName());
            logs.add(log);
        }
        // 3. 返回内存日志列表，不写入数据库
        return logs;
    }

    /**
     * 将单笔调库检查结果转换成 Excel 调整项
     *
     * 执行顺序：
     * 1. 复制导入行的来源信息，并用检查结果确定实际凭证和标的
     * 2. 标的代码变化时补齐该证券的展示字段
     * 3. 写入目标池、方向、分组、检查结果和调整来源
     * 4. 转换流程候选并设置默认选中的流程
     *
     * @param sourceItem 原始导入明细
     * @param ri 共用调库校验返回的调整项
     * @param pool 投资池配置
     * @param infoCache 本次操作共用的证券资料缓存
     * @return 供导入页面使用的调整检查结果
     */
    private CrmwPoolExcelImportCheckItemDto mapCheckResult(SysImpTmpDetlBo sourceItem,
                                                           AdjustCheckDto.CheckResultItem ri,
                                                           InvestmentPoolBo pool,
                                                           Map<String, SecurityInfoDetailDto> infoCache) {
        // 1. 复制来源标识并取实际凭证和标的代码
        CrmwPoolExcelImportCheckItemDto dto = new CrmwPoolExcelImportCheckItemDto();
        if (sourceItem != null) {
            dto.setSourceItemId(sourceItem.getId());
            dto.setSourceRowNo(sourceItem.getRowNo());
        }
        // 检查该值是否已填写，并清理首尾空白，未填写时使用空字符串
        String crmwScode = !isBlank(ri.getCrmwScode()) ? ri.getCrmwScode() : trimToEmpty(sourceItem.getFld001());
        // 检查该值是否已填写，并清理首尾空白，未填写时使用空字符串
        String securityCode = !isBlank(ri.getSecurityCode()) ? ri.getSecurityCode() : trimToEmpty(sourceItem.getFld004());
        // 检查该值是否已填写
        String sourceKey = !isBlank(ri.getSourceSecurityCode())
                ? ri.getSourceSecurityCode()
                // 生成导入行的 CRMW 组合去重标识
                : buildCombinationKey(crmwScode, securityCode);
        dto.setCrmwScode(crmwScode);
        dto.setSecurityCode(securityCode);
        dto.setSourceSecurityCode(sourceKey);
        // 凭证类型缺失时按 crmw 处理
        dto.setCrmwStype(resolveCrmwStype(ri.getCrmwStype() != null ? ri.getCrmwStype() : sourceItem.getFld008()));
        dto.setSecurityType(ri.getSecurityType() != null ? ri.getSecurityType() : sourceItem.getFld006());
        dto.setSecurityShortName(ri.getSecurityShortName());
        // 检查该值是否已填写
        dto.setCrmwName(!isBlank(ri.getCrmwName()) ? ri.getCrmwName() : sourceItem.getFld002());
        dto.setSecurityName(sourceItem.getFld005());
        dto.setCrmwMarket(sourceItem.getFld003());
        dto.setSecurityMarket(sourceItem.getFld007());
        dto.setSecurityTypeName(sourceItem.getFld011());
        // 2. 展开项代码变化时按自身主档补齐展示字段，避免沿用源行的市场
        if (!Objects.equals(dto.getSecurityCode(), sourceItem.getFld004())) {
            dto.setSecurityName(null);
            dto.setSecurityMarket(null);
            dto.setSecurityTypeName(null);
        }
        // 补全映射后的 CRMW 组合展示字段
        fillMappedDisplay(dto, infoCache);
        // 3. 回填目标池、方向、分组及检查结果
        dto.setTargetPoolId(ri.getTargetPoolId() != null ? ri.getTargetPoolId() : pool.getId());
        // 检查该值是否已填写
        dto.setTargetPoolName(!isBlank(ri.getPoolName()) ? ri.getPoolName() : pool.getPoolName());
        dto.setPoolType(PoolType.CRMW.getCode());
        dto.setAdjustMode(ri.getAdjustMode());
        // 检查该值是否已填写
        dto.setItemTag(isBlank(ri.getItemTag()) ? ItemType.MANUAL.getCode() : ri.getItemTag());
        String gk = ri.getAdjustGroupKey();
        dto.setAdjustGroupKey(sourceKey + "_" + (gk == null ? "" : gk));
        dto.setCanAdjust(ri.isCanAdjust());
        dto.setFailReasons(ri.getFailReasons() == null ? new ArrayList<>() : new ArrayList<>(ri.getFailReasons()));
        // 取得 Excel 结果中的调整来源
        dto.setAdjustType(resolveAdjustTypeLabel(dto.getItemTag()));
        if (dto.isCanAdjust()) {
            dto.setAdjustNote(dto.getAdjustType() + (dto.getAdjustMode() == null ? "" : dto.getAdjustMode()));
            if (ri.getWarnings() != null) {
                // 合并原校验原因和其他提示，去重后在 Excel 调整说明中展示
                Set<String> tips = new LinkedHashSet<>(dto.getFailReasons());
                tips.addAll(ri.getWarnings());
                dto.setFailReasons(new ArrayList<>(tips));
            }
        }
        // 4. 转换流程候选并设置默认选择
        List<CrmwPoolExcelImportCheckItemDto.FlowOptionDto> flowOptions = new ArrayList<>();
        if (ri.getFlowOptions() != null) {
            for (AdjustCheckDto.FlowOption fo : ri.getFlowOptions()) {
                // 转换 Excel 导入使用的流程候选
                flowOptions.add(toFlowOptionDto(fo));
            }
        }
        dto.setFlowOptions(flowOptions);
        // 为 Excel 调整项设置默认流程
        applyDefaultSelectedFlow(dto);
        return dto;
    }

    /**
     * 补全映射后的 CRMW 组合展示字段
     *
     * 执行顺序：
     * 1. 查询凭证并补齐缺少的名称和市场
     * 2. 查询标的并补齐缺少的名称、类型和市场
     *
     * @param dto 待补充信息的导入校验结果
     * @param infoCache 本次操作共用的证券资料缓存
     */
    private void fillMappedDisplay(CrmwPoolExcelImportCheckItemDto dto,
                                   Map<String, SecurityInfoDetailDto> infoCache) {
        // 1. 查询凭证主数据并补齐缺少的名称和市场
        SecurityInfoDetailDto crmw = lookupSecurity(dto.getCrmwScode(), infoCache);
        if (crmw != null) {
            // 检查该值是否已填写
            if (isBlank(dto.getCrmwName())) {
                // 取得导入页面显示的证券名称
                dto.setCrmwName(resolveDisplayName(crmw));
            }
            // 检查该值是否已填写
            if (isBlank(dto.getCrmwMarket())) {
                // 取得导入页面显示的证券市场代码
                dto.setCrmwMarket(resolveMarketCodes(crmw));
            }
        }
        // 2. 查询标的主数据并补齐缺少的名称、类型和市场
        SecurityInfoDetailDto security = lookupSecurity(dto.getSecurityCode(), infoCache);
        if (security != null) {
            // 检查该值是否已填写
            if (isBlank(dto.getSecurityName())) {
                // 取得导入页面显示的证券名称
                dto.setSecurityName(resolveDisplayName(security));
            }
            // 检查该值是否已填写
            if (isBlank(dto.getSecurityShortName())) {
                // 统一未填或纯空白的值，保留非空文本
                dto.setSecurityShortName(trimToNull(security.getShortName()));
            }
            // 检查该值是否已填写
            if (isBlank(dto.getSecurityType())) {
                dto.setSecurityType(security.getSecurityType());
            }
            // 检查该值是否已填写
            if (isBlank(dto.getSecurityTypeName())) {
                dto.setSecurityTypeName(security.getSecurityTypeName());
            }
            // 检查该值是否已填写
            if (isBlank(dto.getSecurityMarket())) {
                // 取得导入页面显示的证券市场代码
                dto.setSecurityMarket(resolveMarketCodes(security));
            }
        }
    }

    /**
     * 为导入行填充凭证和标的的展示信息
     *
     * 执行顺序：
     * 1. 按凭证代码查询主数据并填入凭证展示字段
     * 2. 按标的代码查询主数据并填入标的展示字段
     *
     * @param item 当前调整项
     * @param infoCache 本次操作共用的证券资料缓存
     */
    private void fillSecurityDisplay(SysImpTmpDetlBo item, Map<String, SecurityInfoDetailDto> infoCache) {
        // 1. 按凭证代码查询主数据并回填凭证名称、市场和类型
        SecurityInfoDetailDto crmw = lookupSecurity(item.getFld001(), infoCache);
        if (crmw != null) {
            // 取得导入页面显示的证券名称
            item.setFld002(resolveDisplayName(crmw));
            // 取得导入页面显示的证券市场代码
            item.setFld003(resolveMarketCodes(crmw));
            // 凭证类型缺失时按 crmw 处理
            item.setFld008(resolveCrmwStype(crmw.getSecurityType()));
        }
        // 2. 按标的代码查询主数据并回填标的名称、类型及市场
        SecurityInfoDetailDto security = lookupSecurity(item.getFld004(), infoCache);
        if (security != null) {
            // 取得导入页面显示的证券名称
            item.setFld005(resolveDisplayName(security));
            item.setFld006(security.getSecurityType());
            // 取得导入页面显示的证券市场代码
            item.setFld007(resolveMarketCodes(security));
            item.setFld011(security.getSecurityTypeName());
        }
    }

    /**
     * 检查导入行的凭证和标的主数据
     *
     * 执行顺序：
     * 1. 确认凭证存在且类型为 crmw
     * 2. 确认标的存在且类型不是 crmw
     * 3. 收集两项检查的失败原因
     *
     * @param item 当前调整项
     * @param infoCache 本次操作共用的证券资料缓存
     * @return 组合主数据失败原因，空列表表示通过
     */
    private List<String> validateComboMasterData(SysImpTmpDetlBo item,
                                                 Map<String, SecurityInfoDetailDto> infoCache) {
        List<String> reasons = new ArrayList<>();
        // 1. 检查凭证存在且类型为 CRMW
        SecurityInfoDetailDto crmw = lookupSecurity(item.getFld001(), infoCache);
        if (crmw == null) {
            reasons.add("CRMW凭证不存在");
        } else if (!CRMW_SECURITY_TYPE.equals(crmw.getSecurityType())) {
            reasons.add("所选代码不是 CRMW 凭证");
        }
        // 2. 检查标的存在且类型不为 CRMW
        SecurityInfoDetailDto security = lookupSecurity(item.getFld004(), infoCache);
        if (security == null) {
            reasons.add("证券不存在");
        } else if (CRMW_SECURITY_TYPE.equals(security.getSecurityType())) {
            reasons.add("调库对象不能是 CRMW 凭证");
        }
        // 3. 返回累计的失败原因
        return reasons;
    }

    /**
     * 按证券代码读取主数据并在本次操作中复用
     *
     * 不存在的证券也缓存结果，避免同一批次重复查询
     *
     * 执行顺序：
     * 1. 清理证券代码，空代码返回 null
     * 2. 缓存已包含该代码时直接使用结果
     * 3. 查询证券及其市场代码，将查询结果写入缓存
     *
     * @param code 待查询的证券代码
     * @param cache 本次操作已查询的证券资料
     * @return 证券资料，不存在时为 null
     */
    private SecurityInfoDetailDto lookupSecurity(String code, Map<String, SecurityInfoDetailDto> cache) {
        // 清理首尾空白，未填写时使用空字符串
        String key = trimToEmpty(code);
        if (key.isEmpty()) {
            return null;
        }
        if (cache.containsKey(key)) {
            return cache.get(key);
        }
        SecurityInfoDetailDto info = crmwPoolExcelImportMapper.querySecurityImportInfoByCode(key);
        if (info != null) {
            info.setMarketCode(securityMarketService.queryMarketCode(key));
        }
        cache.put(key, info);
        return info;
    }

    /**
     * 取得导入页面显示的证券名称
     *
     * 执行顺序：
     * 1. 优先使用非空的证券全名，否则使用证券简称
     *
     * @param info 用于页面展示的证券资料
     * @return 去掉首尾空白的证券名称，无名称时为 null
     */
    private String resolveDisplayName(SecurityInfoDetailDto info) {
        if (info == null) {
            return null;
        }
        // 检查该值是否已填写
        if (!isBlank(info.getFullName())) {
            return info.getFullName().trim();
        }
        // 统一未填或纯空白的值，保留非空文本
        return trimToNull(info.getShortName());
    }

    /**
     * 取得导入页面显示的证券市场代码
     *
     * 执行顺序：
     * 1. 证券资料存在时读取其市场代码
     *
     * @param info 用于页面展示的证券资料
     * @return 证券市场代码，无资料时为 null
     */
    private String resolveMarketCodes(SecurityInfoDetailDto info) {
        if (info == null) {
            return null;
        }
        return info.getMarketCode();
    }

    /**
     * 取得实际标的证券的简称
     *
     * 执行顺序：
     * 1. 查询标的主数据，简称非空时使用简称，否则使用传入的证券全名
     *
     * @param fullName 用作简称缺省值的证券全名
     * @param securityCode 标的证券代码
     * @param infoCache 本次操作共用的证券资料缓存
     * @return 去掉首尾空白的证券简称，无名称时为 null
     */
    private String resolveShortName(String fullName, String securityCode,
                                    Map<String, SecurityInfoDetailDto> infoCache) {
        // 查询证券资料，复用已缓存的结果
        SecurityInfoDetailDto info = lookupSecurity(securityCode, infoCache);
        // 检查该值是否已填写
        if (info != null && !isBlank(info.getShortName())) {
            return info.getShortName().trim();
        }
        // 统一未填或纯空白的值，保留非空文本
        return trimToNull(fullName);
    }

    /**
     * 取得导入结果使用的凭证类型
     *
     * 执行顺序：
     * 1. 凭证类型为空时使用 crmw，其余类型去掉首尾空白
     *
     * @param crmwStype CRMW 凭证的证券类型
     * @return 凭证证券类型
     */
    private String resolveCrmwStype(String crmwStype) {
        // 检查该值是否已填写
        return isBlank(crmwStype) ? CRMW_SECURITY_TYPE : crmwStype.trim();
    }

    /**
     * 组装未通过 Excel 校验的手工项
     *
     * 执行顺序：
     * 1. 复制可用的导入行和目标池信息
     * 2. 填入方向、手工项标记及分组，将结果标为不可调整并保留原因
     *
     * @param sourceItem 原始导入明细
     * @param pool 投资池配置
     * @param adjustMode 调整方向
     * @param reasons 用于展示或保存的失败原因
     * @return 不可提交的 Excel 校验结果
     */
    private CrmwPoolExcelImportCheckItemDto buildFailManualItem(SysImpTmpDetlBo sourceItem,
                                                                InvestmentPoolBo pool,
                                                                String adjustMode,
                                                                List<String> reasons) {
        CrmwPoolExcelImportCheckItemDto dto = new CrmwPoolExcelImportCheckItemDto();
        if (sourceItem != null) {
            dto.setSourceItemId(sourceItem.getId());
            dto.setSourceRowNo(sourceItem.getRowNo());
            // 判断文本是否未填写
            boolean hasSelfSelected = !isBlank(sourceItem.getFld014());
            dto.setRatingCompanyName(hasSelfSelected ? sourceItem.getFld015() : sourceItem.getFld013());
            dto.setRatingCompanyCode(hasSelfSelected ? sourceItem.getFld014() : sourceItem.getFld012());
            dto.setCrmwScode(sourceItem.getFld001());
            dto.setCrmwName(sourceItem.getFld002());
            dto.setCrmwMarket(sourceItem.getFld003());
            dto.setSecurityCode(sourceItem.getFld004());
            dto.setSecurityName(sourceItem.getFld005());
            dto.setSecurityType(sourceItem.getFld006());
            dto.setSecurityMarket(sourceItem.getFld007());
            // 凭证类型缺失时按 crmw 处理
            dto.setCrmwStype(resolveCrmwStype(sourceItem.getFld008()));
            dto.setSecurityTypeName(sourceItem.getFld011());
            // 生成导入行的 CRMW 组合去重标识
            dto.setSourceSecurityCode(buildCombinationKey(sourceItem.getFld001(), sourceItem.getFld004()));
        }
        if (pool != null) {
            dto.setTargetPoolId(pool.getId());
            dto.setTargetPoolName(pool.getPoolName());
            dto.setPoolType(PoolType.CRMW.getCode());
        }
        dto.setAdjustMode(adjustMode);
        dto.setItemTag(ItemType.MANUAL.getCode());
        dto.setAdjustType(ADJUST_TYPE_EXCEL);
        dto.setAdjustGroupKey(dto.getSourceSecurityCode() + "_"
                + (pool != null ? pool.getId() : "0") + "_" + adjustMode);
        dto.setCanAdjust(false);
        dto.setFailReasons(reasons == null ? new ArrayList<>() : new ArrayList<>(reasons));
        return dto;
    }

    /**
     * 转换 Excel 导入使用的流程候选
     *
     * 执行顺序：
     * 1. 复制流程标识
     * 2. 按需要补齐易读的流程名称
     * 3. 复制流程类型、选择状态及校验原因
     * 4. 生成 Excel 流程候选键
     *
     * @param fo 共用调库校验返回的流程候选
     * @return Excel 页面使用的流程候选
     */
    private CrmwPoolExcelImportCheckItemDto.FlowOptionDto toFlowOptionDto(AdjustCheckDto.FlowOption fo) {
        // 1. 复制流程标识
        CrmwPoolExcelImportCheckItemDto.FlowOptionDto opt = new CrmwPoolExcelImportCheckItemDto.FlowOptionDto();
        opt.setFlowId(fo.getFlowId());
        opt.setFlowKey(fo.getFlowKey());
        String name = fo.getFlowName();
        // 2. 按需要补齐易读的流程名称
        if (isBlank(name) || looksLikeCode(name)) {
            // 用流程类型取得默认展示名称
            name = resolveFlowTypeDisplayName(fo.getFlowType());
        }
        // 3. 复制流程类型、选择状态及校验原因
        opt.setFlowName(name);
        opt.setFlowType(fo.getFlowType());
        opt.setRecommended(fo.isRecommended());
        opt.setMatched(fo.isMatched());
        opt.setSelectable(fo.isSelectable());
        opt.setMatchReasons(fo.getMatchReasons() == null ? new ArrayList<>() : new ArrayList<>(fo.getMatchReasons()));
        opt.setUnmatchReasons(fo.getUnmatchReasons() == null ? new ArrayList<>() : new ArrayList<>(fo.getUnmatchReasons()));
        // 4. 生成 Excel 流程候选键
        opt.setOptionKey(buildFlowOptionKey(opt));
        return opt;
    }

    /**
     * 为 Excel 调整项设置默认流程
     *
     * 执行顺序：
     * 1. 优先选择推荐且可选的候选，其次选择第一个可选候选
     * 2. 有可选流程时写入其标识和名称
     *
     * @param dto 待补充信息的导入校验结果
     */
    private void applyDefaultSelectedFlow(CrmwPoolExcelImportCheckItemDto dto) {
        if (!dto.isCanAdjust() || dto.getFlowOptions() == null || dto.getFlowOptions().isEmpty()) {
            return;
        }
        CrmwPoolExcelImportCheckItemDto.FlowOptionDto selected = null;
        for (CrmwPoolExcelImportCheckItemDto.FlowOptionDto o : dto.getFlowOptions()) {
            if (o.isRecommended() && o.isSelectable()) {
                selected = o;
                break;
            }
        }
        if (selected == null) {
            for (CrmwPoolExcelImportCheckItemDto.FlowOptionDto o : dto.getFlowOptions()) {
                if (o.isSelectable()) {
                    selected = o;
                    break;
                }
            }
        }
        if (selected == null) {
            return;
        }
        dto.setSelectedFlowKey(selected.getOptionKey());
        dto.setFlowId(selected.getFlowId());
        dto.setFlowKey(selected.getFlowKey());
        dto.setFlowType(selected.getFlowType());
        dto.setFlowName(selected.getFlowName());
        // 检查该值是否已填写
        dto.setDirectFlow(selected.getFlowId() == null && isBlank(selected.getFlowKey()));
    }

    /**
     * 从服务端校验结果选择可提交项，页面仅提供主项的流程选择
     *
     * 执行顺序：
     * 1. 按来源行和实际调整对象定位页面选中的调整项
     * 2. 仅保留服务端最近校验通过且本次已勾选的调整项
     * 3. 用校验候选核对手工项所选流程，并更新原列表中的对应项供提交后回显
     *
     * @param req 带勾选结果和流程选择的提交请求
     * @param savedCheckItems 当前批次保存的完整校验结果
     * @return 可提交的服务端校验项
     */
    private List<CrmwPoolExcelImportCheckItemDto> filterSubmittableCheckItems(
            CrmwPoolExcelImportReq req, List<CrmwPoolExcelImportCheckItemDto> savedCheckItems) {
        Map<List<Object>, CrmwPoolExcelImportCheckItemDto> requested = new HashMap<>();
        if (req.getCheckItems() == null || req.getCheckItems().isEmpty()) {
            throw new BizException("请先勾选要提交的调库项");
        }
        for (CrmwPoolExcelImportCheckItemDto item : req.getCheckItems()) {
            // 同一校验行只能勾选一次
            if (item == null || !item.isCanAdjust() || requested.putIfAbsent(checkItemKey(item), item) != null) {
                throw new BizException("调库校验结果已变更，请重新校验");
            }
        }

        List<CrmwPoolExcelImportCheckItemDto> result = new ArrayList<>();
        for (CrmwPoolExcelImportCheckItemDto item : savedCheckItems) {
            if (!item.isCanAdjust()) {
                continue;
            }
            // 未勾选的行保留在校验结果中
            CrmwPoolExcelImportCheckItemDto choice = requested.remove(checkItemKey(item));
            if (choice == null) {
                continue;
            }
            if (item.getSelectedRatingCompany() == null) {
                throw new BizException("校验结果缺少评级主体信息，请重新校验");
            }
            // 只有勾选的手工项可以更改审批流程
            if (isManualTag(item.getItemTag())) {
                CrmwPoolExcelImportCheckItemDto.FlowOptionDto flow = item.getFlowOptions().stream()
                        .filter(option -> option.isSelectable()
                                && Objects.equals(option.getFlowId(), choice.getFlowId())
                                && Objects.equals(option.getFlowKey(), choice.getFlowKey())
                                && Objects.equals(option.getFlowType(), choice.getFlowType()))
                        .findFirst().orElseThrow(() -> new BizException("所选审批流程已失效，请重新选择"));
                item.setSelectedFlowKey(flow.getOptionKey());
                item.setFlowId(flow.getFlowId());
                item.setFlowKey(flow.getFlowKey());
                item.setFlowType(flow.getFlowType());
                item.setFlowName(flow.getFlowName());
                item.setDirectFlow(flow.getFlowId() == null && isBlank(flow.getFlowKey()));
            }
            result.add(item);
        }
        if (!requested.isEmpty()) {
            throw new BizException("调库校验结果已变更，请重新校验");
        }
        return result;
    }

    /**
     * 生成校验项匹配键
     *
     * 执行顺序：
     * 1. 组合来源行、实际标的、凭证和调整信息
     *
     * @param item 调整校验项
     * @return 用于匹配页面选择的字段
     */
    private List<Object> checkItemKey(CrmwPoolExcelImportCheckItemDto item) {
        return Arrays.asList(item.getSourceItemId(), item.getCrmwScode(), item.getSecurityCode(),
                item.getTargetPoolId(), item.getAdjustMode(), item.getItemTag());
    }

    /**
     * 保存一行 CRMW 导入已核实的评级主体
     *
     * 保留标的证券主档和实际采用的主体代码，按本行选择记录评级及相关主体名称
     */
    private static class RatingCompany {
        /** 标的证券是否 ABS */
        private boolean abs;

        /** 实际采用的主体代码 */
        private String companyCode;

        /** 标的证券主档 */
        private SecurityInfoBo securityInfo;

        /** 评级和关联、自选主体名称 */
        private RatingCompanySelectionReq selection;
    }

    /**
     * 核实导入行选择的关联主体和自选权益人并回填名称
     *
     * 执行顺序：
     * 1. 读取标的证券并检查关联主体资格
     * 2. 标的为 ABS 时检查自选权益人，自选优先用于评级
     * 3. 按操作要求检查必填项并组装本次评级主体
     *
     * @param item 导入明细
     * @param requireSelection 是否执行主体必填检查
     * @return 已核实的评级主体及标的证券
     */
    private RatingCompany resolveImportedRatingCompany(SysImpTmpDetlBo item, boolean requireSelection) {
        // 1. 读取标的证券并拒绝失效标的
        SecurityInfoBo securityInfo = securityPoolAdjustMapper.querySecurityBoByCode(trimToEmpty(item.getFld004()));
        if (securityInfo == null || CRMW_SECURITY_TYPE.equals(securityInfo.getSecurityType())) {
            throw new BizException("标的证券不存在或类型错误，不能选择评级主体");
        }
        boolean abs = CreditBondSpecialInboundRule.isAbs(securityInfo);
        boolean guaranteed = Integer.valueOf(1).equals(securityInfo.getGuarantFlag());
        // 2. 获取关联候选并核对所选权益人或担保人
        List<RelatedRatingCompanyDto> companies = absIdentityService.findRelated(securityInfo.getWindCode());
        if (companies == null) {
            companies = securityPoolAdjustMapper.queryRelatedRatingCompanyList(securityInfo.getWindCode());
            absIdentityService.rememberRelated(securityInfo.getWindCode(), companies);
        }
        // 清理文本并将空值统一为空字符串
        String code = abs || guaranteed ? trimToEmpty(item.getFld012()) : "";
        // 清理文本并将空值统一为空字符串
        String selfCode = trimToEmpty(item.getFld014());
        RelatedRatingCompanyDto selected = null;
        if (companies != null) {
            for (RelatedRatingCompanyDto company : companies) {
                // 判断文本是否未填写
                if (isBlank(company.getCompanyCode())) {
                    continue;
                }
                if (code.equals(company.getCompanyCode())) {
                    selected = company;
                    break;
                }
            }
        }
        if (!code.isEmpty() && selected == null) {
            throw new BizException("所选担保人/权益人不属于当前证券，请重新选择");
        }
        // 3. 核对自选权益人，ABS 担保债还需核对所选担保人
        SelfSelectedRightsHolderDto selfSelected = null;
        if (!selfCode.isEmpty()) {
            if (!abs) {
                throw new BizException("仅 ABS 证券支持自选权益人");
            }
            selfSelected = absIdentityService.findSelf(selfCode);
            if (selfSelected == null) {
                // 按主体编码两段式查询自选权益人并补全内外评
                selfSelected = AbsIdentityService.querySelfSelectedRightsHolderByCode(
                        securityPoolAdjustMapper, selfCode);
                if (selfSelected != null) absIdentityService.rememberSelf(Collections.singletonList(selfSelected));
            }
            if (selfSelected == null) {
                throw new BizException("所选自选权益人不存在或已失效，请重新选择");
            }
        }
        boolean hasRelated = companies != null
                // 判断文本是否未填写
                && companies.stream().anyMatch(company -> !isBlank(company.getCompanyCode()));
        // 清理文本并将空白统一为 null
        String absGuarantorCode = abs && guaranteed ? trimToNull(item.getFld020()) : null;
        if (absGuarantorCode != null && (!hasRelated
                || companies.stream().noneMatch(company -> absGuarantorCode.equals(company.getCompanyCode())))) {
            throw new BizException("所选担保人不属于当前证券，请重新选择");
        }
        if (requireSelection && abs && guaranteed && hasRelated && absGuarantorCode == null) {
            throw new BizException("请选择担保人");
        }
        item.setFld020(absGuarantorCode);
        if (requireSelection && selected == null && selfSelected == null && (abs || (guaranteed && hasRelated))) {
            throw new BizException(abs ? "请选择权益人或自选权益人" : "请选择担保人");
        }
        // 4. 回填校验后的选择，自选权益人优先作为评级主体
        item.setFld012(selected == null ? null : selected.getCompanyCode());
        item.setFld013(selected == null ? null : selected.getCompanyName());
        item.setFld014(selfSelected == null ? null : selfSelected.getCompanyCode());
        item.setFld015(selfSelected == null ? null : selfSelected.getCompanyName());
        RatingCompany result = new RatingCompany();
        result.abs = abs;
        result.companyCode = selfSelected == null ? item.getFld012() : item.getFld014();
        result.securityInfo = securityInfo;
        RatingCompanySelectionReq selection = new RatingCompanySelectionReq();
        selection.setCompanyCode(result.companyCode);
        selection.setCompanyName(selfSelected == null ? item.getFld013() : item.getFld015());
        selection.setRightsHolderName(abs ? item.getFld013() : null);
        selection.setSelfSelectedRightsHolderName(item.getFld015());
        if (selfSelected != null) {
            selection.setInnerRating(selfSelected.getInnerRating());
            selection.setRatingBondissuer(selfSelected.getRatingBondissuer());
            selection.setRatingBondissuerAgency(selfSelected.getRatingBondissuerAgency());
        } else if (selected != null) {
            selection.setInnerRating(selected.getInnerRating());
            selection.setRatingBondissuer(selected.getRatingBondissuer());
            selection.setRatingBondissuerAgency(selected.getRatingBondissuerAgency());
        }
        result.selection = selection;
        return result;
    }

    /**
     * 找到同组 Excel 调整中的主项
     *
     * 执行顺序：
     * 1. 优先选第一条手工项，没有手工项时使用组内第一条
     *
     * @param items 同一来源组合的调整项列表
     * @return 用于填充提交请求的主项
     */
    private CrmwPoolExcelImportCheckItemDto resolvePrimaryItem(List<CrmwPoolExcelImportCheckItemDto> items) {
        for (CrmwPoolExcelImportCheckItemDto item : items) {
            // 判断 Excel 调整项是否为手工项
            if (isManualTag(item.getItemTag())) {
                return item;
            }
        }
        return items.get(0);
    }

    /**
     * 判断 Excel 调整项是否为手工项
     *
     * 执行顺序：
     * 1. 将未填写来源标记和明确标为手工的调整项视为手工项
     *
     * @param itemTag 调整项来源标记
     * @return true=手工项标签或未填写标签，false=其他调库项标签
     */
    private boolean isManualTag(String itemTag) {
        return itemTag == null || itemTag.isEmpty() || ItemType.MANUAL.getCode().equals(itemTag);
    }

    /**
     * 取得 Excel 结果中的调整来源
     *
     * 执行顺序：
     * 1. 按来源标记区分联动、互斥和关联调整，其余使用 Excel 导入
     *
     * @param itemTag 调整项来源标记
     * @return 调整来源文字
     */
    private String resolveAdjustTypeLabel(String itemTag) {
        if (ItemType.LINKAGE.getCode().equals(itemTag)) {
            return "联动调整";
        }
        if (ItemType.MUTEX.getCode().equals(itemTag)) {
            return "互斥调整";
        }
        if (ItemType.RELATED.getCode().equals(itemTag)) {
            return "关联调整";
        }
        return ADJUST_TYPE_EXCEL;
    }

    /**
     * 为 Excel 流程候选生成选择标识
     *
     * 执行顺序：
     * 1. 拼接流程类型、ID 和编码，缺失值按约定填入
     *
     * @param opt Excel 页面使用的流程候选
     * @return 用于选择流程的候选键
     */
    private String buildFlowOptionKey(CrmwPoolExcelImportCheckItemDto.FlowOptionDto opt) {
        return (opt.getFlowType() == null ? "" : opt.getFlowType()) + "_"
                + (opt.getFlowId() == null ? "null" : opt.getFlowId()) + "_"
                + (opt.getFlowKey() == null ? "" : opt.getFlowKey());
    }

    /**
     * 用流程类型取得默认展示名称
     *
     * 执行顺序：
     * 1. 按已知流程类型选择对应名称，无法识别时使用通用审批流程名称
     *
     * @param flowType 流程类型编码
     * @return 流程类型对应的默认名称
     */
    private String resolveFlowTypeDisplayName(String flowType) {
        if (flowType == null) {
            return "审批流程";
        }
        if (FlowType.BATCH_INBOUND.getCode().equals(flowType)) {
            return "批量调入流程";
        }
        if (FlowType.BATCH_OUTBOUND.getCode().equals(flowType)) {
            return "批量调出流程";
        }
        if (FlowType.NORMAL_INBOUND.getCode().equals(flowType)) {
            return "标准调入流程";
        }
        if (FlowType.NORMAL_OUTBOUND.getCode().equals(flowType)) {
            return "标准调出流程";
        }
        if (FlowType.SIMPLE_INBOUND.getCode().equals(flowType)) {
            return "简易调入流程";
        }
        if (FlowType.WHITELIST_INBOUND.getCode().equals(flowType)) {
            return "白名单调入流程";
        }
        if (FlowType.SPECIAL_INBOUND.getCode().equals(flowType)) {
            return "特殊调入流程";
        }
        if (FlowType.UPGRADE_INBOUND.getCode().equals(flowType)) {
            return "上调流程";
        }
        if (FlowType.DOWNGRADE_INBOUND.getCode().equals(flowType)) {
            return "下调流程";
        }
        return "审批流程";
    }

    /**
     * 判断流程名称是否需要替换为易读名称
     *
     * 执行顺序：
     * 1. 空名称直接视为需要替换，其余检查是否为不含中文的编码样式
     *
     * @param text 待处理的文本
     * @return true=文本为空或符合编码格式，false=文本不符合编码格式
     */
    private boolean looksLikeCode(String text) {
        if (text == null || text.isEmpty()) {
            return true;
        }
        return text.matches("^[a-zA-Z0-9_.:\\-]+$") && !text.matches(".*[\\u4e00-\\u9fa5].*");
    }

    /**
     * 检查用户是否能向目标 CRMW 池导入 Excel
     *
     * 执行顺序：
     * 1. 管理员直接通过
     * 2. 解析用户 ID 并加载角色
     * 3. 匹配目标池的 Excel 导入权限，未直接授权给用户或其角色时拒绝导入
     *
     * @param currentUserId 当前用户 ID
     * @param poolId 投资池 ID
     * @param poolName 投资池名称
     */
    private void validateExcelImportPermission(String currentUserId, Long poolId, String poolName) {
        if (ADMIN_USER_ID.equals(currentUserId)) {
            return;
        }
        if (currentUserId == null || currentUserId.trim().isEmpty()) {
            throw new BizException("当前用户 ID 不能为空");
        }
        Long userId;
        try {
            userId = Long.valueOf(currentUserId.trim());
        } catch (NumberFormatException e) {
            throw new BizException("当前用户 ID 不合法");
        }
        List<Long> roleIds = investmentPoolMapper.queryUserRoleIdList(userId);
        Set<Long> roleIdSet = new HashSet<>(roleIds == null ? new ArrayList<Long>() : roleIds);
        List<PoolPermissionBo> permissions =
                investmentPoolMapper.queryPermissionListByType(PermissionType.EXCEL_IMPORTABLE.getCode());
        for (PoolPermissionBo permission : permissions) {
            if (permission.getPoolId() == null || !permission.getPoolId().equals(poolId)
                    || permission.getHandlerId() == null) {
                continue;
            }
            if (HandlerType.USER.getCode().equals(permission.getHandlerType())
                    && permission.getHandlerId().equals(userId)) {
                return;
            }
            if (HandlerType.ROLE.getCode().equals(permission.getHandlerType())
                    && roleIdSet.contains(permission.getHandlerId())) {
                return;
            }
        }
        // 组装无 Excel 导入权限的错误提示，携带投资池名称和 ID
        throw new BizException(buildExcelImportPermissionMessage(poolId, poolName));
    }

    /**
     * 组装无 Excel 导入权限的错误提示
     *
     * 执行顺序：
     * 1. 同时存在投资池名称与 ID 时一并展示，缺失其一时展示可用信息
     *
     * @param poolId 目标投资池 ID
     * @param poolName 目标投资池名称
     * @return 错误提示文案
     */
    private String buildExcelImportPermissionMessage(Long poolId, String poolName) {
        String cleanName = trimToEmpty(poolName);
        if (!cleanName.isEmpty() && poolId != null) {
            return "当前用户无权对投资池[" + cleanName + "(" + poolId + ")]进行 Excel 导入";
        }
        if (!cleanName.isEmpty()) {
            return "当前用户无权对投资池[" + cleanName + "]进行 Excel 导入";
        }
        if (poolId != null) {
            return "当前用户无权对投资池[" + poolId + "]进行 Excel 导入";
        }
        return "当前用户无权对该投资池进行 Excel 导入";
    }

    /**
     * 检查 Excel 上传所需参数和文件
     *
     * 执行顺序：
     * 1. 检查请求、方向、目标池和操作人
     * 2. 确认上传文件非空且未超过五兆字节
     *
     * @param req 含目标池、方向和用户 ID 的上传请求
     * @param file 上传的 Excel 文件
     */
    private void validateUploadReq(CrmwPoolExcelImportReq req, MultipartFile file) {
        // 1. 检查请求、调库方向、目标池和经办人
        if (req == null) {
            throw new BizException("请求参数不能为空");
        }
        // 检查 Excel 导入方向
        normalizeDirection(req.getDirection());
        if (req.getTargetPoolId() == null) {
            throw new BizException("目标投资池 ID 不能为空");
        }
        // 检查该值是否已填写
        if (isBlank(req.getCurrentUserId())) {
            throw new BizException("当前用户 ID 不能为空");
        }
        // 2. 检查上传文件存在且大小未超过 5 MB
        if (file == null || file.isEmpty()) {
            throw new BizException("上传文件不能为空");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new BizException("文件大小不能超过 20MB");
        }
    }

    /**
     * 取得导入使用的目标 CRMW 池
     *
     * 执行顺序：
     * 1. 确认目标池 ID 已填
     * 2. 查询启用的叶子 CRMW 池，找不到时提示目标池不可用
     *
     * @param poolId 投资池 ID
     * @return 导入目标池
     */
    private InvestmentPoolBo requireTargetPool(Long poolId) {
        if (poolId == null) {
            throw new BizException("目标投资池 ID 不能为空");
        }
        InvestmentPoolBo pool = crmwPoolExcelImportMapper.queryEnabledLeafCrmwPoolById(poolId);
        if (pool == null) {
            throw new BizException("目标投资池不存在、未启用、不是叶子池或不是 CRMW 池");
        }
        return pool;
    }

    /**
     * 检查 Excel 导入方向
     *
     * 执行顺序：
     * 1. 只接受调入和调出的方向编码，其他值提示错误
     *
     * @param direction 请求中的调整方向编码
     * @return 校验后的方向编码
     */
    private String normalizeDirection(String direction) {
        if (!"in".equals(direction) && !"out".equals(direction)) {
            throw new BizException("调整方向必须为 in 或 out");
        }
        return direction;
    }

    /**
     * 取得 Excel 导入批次
     *
     * 执行顺序：
     * 1. 确认批次号已填
     * 2. 去掉批次号首尾空白后查询，未找到时提示任务不存在
     *
     * @param impId Excel 导入批次号
     * @return Excel 导入批次
     */
    private SysImpTmpBo requireBatch(String impId) {
        // 检查该值是否已填写
        if (isBlank(impId)) {
            throw new BizException("导入批次号不能为空");
        }
        SysImpTmpBo batch = crmwPoolExcelImportMapper.queryByImpId(impId.trim());
        if (batch == null) {
            throw new BizException("导入批次不存在或已取消");
        }
        return batch;
    }

    /**
     * 锁定批次后读取最新导入状态
     *
     * 执行顺序：
     * 1. 锁定有效 CRMW 导入批次
     * 2. 读取批次，供修改、校验、提交或取消使用
     *
     * @param impId 导入批次号
     * @return 已锁定的导入批次
     */
    private SysImpTmpBo requireBatchForUpdate(String impId) {
        // 1. 校验批次号并锁定有效的 CRMW 导入批次
        if (isBlank(impId)) {
            throw new BizException("导入批次号不能为空");
        }
        if (crmwPoolExcelImportMapper.queryBatchIdForUpdate(impId.trim()) == null) {
            throw new BizException("导入批次不存在");
        }
        // 2. 读取锁定后的批次数据
        return requireBatch(impId);
    }

    /**
     * 取得导入日志使用的操作人名称
     *
     * 执行顺序：
     * 1. 有操作人名称时使用名称，否则使用用户 ID，去掉首尾空白
     *
     * @param req 含用户 ID 和可选用户名的导入请求
     * @return 用于记录导入操作的名称
     */
    private String resolveUserName(CrmwPoolExcelImportReq req) {
        // 检查该值是否已填写
        if (!isBlank(req.getCurrentUserName())) {
            return req.getCurrentUserName().trim();
        }
        return req.getCurrentUserId().trim();
    }

    /**
     * 生成 Excel 导入批次号
     *
     * 执行顺序：
     * 1. 拼接 IMP 前缀、当前时间和四位流水号
     *
     * @param now 本次操作时间
     * @return 新生成的导入批次号
     */
    private String nextImpId(Date now) {
        String ts = new SimpleDateFormat("yyyyMMddHHmmss").format(now);
        int seq = IMP_SEQ.incrementAndGet() % 10000;
        return "IMP" + ts + String.format("%04d", seq);
    }

    /**
     * 生成唯一明细号（32 位 UUID），避免单批超过 10 万行时流水号回绕重复
     *
     * @param now 本次操作时间（保留参数兼容调用方）
     * @return 新生成的导入明细号
     */
    private String nextDetlId(Date now) {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 将保存的导入批次转换成任务详情
     *
     * 执行顺序：
     * 1. 按批次统计计算待校验行数并组装任务摘要
     *
     * @param batch 导入批次记录
     * @return 导入任务详情
     */
    private CrmwPoolExcelImportDto toTaskDto(SysImpTmpBo batch) {
        int pending = batch.getTotalCount() == null ? 0
                : Math.max(0, batch.getTotalCount() - (batch.getPassCount() == null ? 0 : batch.getPassCount())
                        - (batch.getFailCount() == null ? 0 : batch.getFailCount()));
        // 使用已知待校验行数组装任务详情
        return toTaskDto(batch, pending);
    }

    /**
     * 使用已知待校验行数将导入批次转换成任务详情
     *
     * 执行顺序：
     * 1. 复制批次状态、导入选项和基础统计
     * 2. 读取保存的校验摘要并隐藏服务端分页索引，旧格式解析整批结果
     *
     * @param batch 导入批次记录
     * @param pending 整批待校验行数
     * @return 导入任务详情
     */
    private CrmwPoolExcelImportDto toTaskDto(SysImpTmpBo batch, int pending) {
        // 1. 汇总批次状态、导入选项和基础统计
        CrmwPoolExcelImportDto dto = new CrmwPoolExcelImportDto();
        dto.setImpId(batch.getImpId());
        dto.setBizType(batch.getBizType());
        dto.setFileName(batch.getFileName());
        dto.setBizMode(batch.getFld001());
        dto.setOptionJson(batch.getOptionJson());
        dto.setReason(batch.getFld002());
        dto.setAdvice(batch.getFld003());
        // 解析导入选项中的目标池 ID
        dto.setTargetPoolId(parsePoolId(batch.getFld004()));
        dto.setTargetPoolName(batch.getFld005());
        dto.setTotalCount(batch.getTotalCount());
        dto.setPassCount(batch.getPassCount() == null ? 0 : batch.getPassCount());
        dto.setFailCount(batch.getFailCount() == null ? 0 : batch.getFailCount());
        dto.setPendingCount(pending);
        dto.setChkRslt(batch.getChkRslt());
        dto.setChkDscr(batch.getChkDscr());
        dto.setSaveRslt(batch.getSaveRslt());
        dto.setSaveDscr(batch.getSaveDscr());
        dto.setResultJson(batch.getResultJson());
        dto.setImpTime(batch.getImpTime());
        // 2. 读取校验结果，补齐检查状态及通过、失败数量
        SnapshotSummary summary = ExcelImportCheckSnapshotService.readSummary(objectMapper, batch);
        if (summary != null) {
            if (summary.getSecurityPageIndex() != null) {
                // 分页索引仅用于服务端定位，响应前端前剔除
                try {
                    ObjectNode result = (ObjectNode) objectMapper.readTree(batch.getResultJson());
                    result.remove("securityPageIndex");
                    dto.setResultJson(objectMapper.writeValueAsString(result));
                } catch (JsonProcessingException e) {
                    throw new BizException("校验结果摘要转换失败，请重新校验");
                }
            }
            dto.setCheckVersion(summary.getCheckVersion());
            dto.setCheckPassCount(summary.getCheckPassCount());
            dto.setCheckPrimaryCount(summary.getCheckPrimaryCount());
            dto.setCheckFailCount(summary.getCheckFailCount());
            dto.setMissingFlowIds(summary.getMissingFlowIds());
            dto.setHasAdjustTips(summary.isHasAdjustTips());
            dto.setCheckDone(summary.getCheckPassCount() + summary.getCheckFailCount() > 0);
            return dto;
        }
        List<CrmwPoolExcelImportCheckItemDto> checkItems = parseCheckItems(batch.getResultJson());
        dto.setCheckItems(checkItems == null ? new ArrayList<CrmwPoolExcelImportCheckItemDto>() : checkItems);
        int checkPass = 0;
        int checkFail = 0;
        if (checkItems != null) {
            for (CrmwPoolExcelImportCheckItemDto ci : checkItems) {
                if (ci.isCanAdjust()) {
                    checkPass++;
                } else {
                    checkFail++;
                }
            }
        }
        dto.setCheckPassCount(checkPass);
        dto.setCheckFailCount(checkFail);
        dto.setCheckDone(checkItems != null && !checkItems.isEmpty());
        return dto;
    }

    /**
     * 将本次 Excel 校验结果转成可保存的 JSON
     *
     * 执行顺序：
     * 1. 将完成标记、通过和失败数及结果明细写入 JSON
     * 2. 序列化失败时保留完成标记和空明细
     *
     * @param checkItems Excel 导入校验结果
     * @param checkPass 校验通过项数
     * @param checkFail 校验失败项数
     * @return 供导入批次保存的校验结果 JSON
     */
    private String buildCheckResultJson(List<CrmwPoolExcelImportCheckItemDto> checkItems,
                                        int checkPass, int checkFail) {
        try {
            ObjectNode root = objectMapper.createObjectNode();
            root.put("checkDone", true);
            root.put("checkPassCount", checkPass);
            root.put("checkFailCount", checkFail);
            root.set("checkItems", objectMapper.valueToTree(checkItems));
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            return "{\"checkDone\":true,\"checkItems\":[]}";
        }
    }

    /**
     * 从导入批次的 JSON 读取校验明细
     *
     * 执行顺序：
     * 1. 解析 JSON 并确认明细字段为数组
     * 2. 将数组转换成检查结果列表，无法解析时返回 null
     *
     * @param resultJson 批次保存的校验结果 JSON
     * @return 保存的校验结果列表，缺失或无法解析时为 null
     */
    private List<CrmwPoolExcelImportCheckItemDto> parseCheckItems(String resultJson) {
        // 检查该值是否已填写
        if (isBlank(resultJson)) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(resultJson);
            JsonNode arr = root.get("checkItems");
            if (arr == null || !arr.isArray()) {
                return null;
            }
            return objectMapper.convertValue(arr,
                    new TypeReference<List<CrmwPoolExcelImportCheckItemDto>>() {
                    });
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 将保存的导入明细转换成展示对象
     *
     * 执行顺序：
     * 1. 把明细记录中的源数据还原成凭证和标的展示字段
     * 2. 补充行号、校验状态和失败说明
     *
     * @param bo 已保存的导入明细记录
     * @return 导入行的展示数据
     */
    private CrmwPoolExcelImportItemDto toItemDto(SysImpTmpDetlBo bo) {
        CrmwPoolExcelImportItemDto dto = new CrmwPoolExcelImportItemDto();
        dto.setId(bo.getId());
        dto.setImpDetlId(bo.getImpDetlId());
        dto.setRowNo(bo.getRowNo());
        dto.setCrmwScode(bo.getFld001());
        dto.setCrmwName(bo.getFld002());
        dto.setCrmwMarket(bo.getFld003());
        dto.setSecurityCode(bo.getFld004());
        dto.setSecurityName(bo.getFld005());
        dto.setSecurityType(bo.getFld006());
        dto.setSecurityMarket(bo.getFld007());
        dto.setRelatedCompanyCode(bo.getFld012());
        dto.setGuarantorCode(bo.getFld020());
        dto.setSelfSelectedRightsHolderCode(bo.getFld014());
        dto.setCrmwStype(bo.getFld008());
        dto.setSecurityTypeName(bo.getFld011());
        // 解析导入选项中的目标池 ID
        dto.setResolvedPoolId(parsePoolId(bo.getFld009()));
        dto.setChkRslt(bo.getChkRslt());
        dto.setSelectionStatus(bo.getFld017());
        dto.setChkDscr(bo.getChkDscr());
        dto.setSaveRslt(bo.getSaveRslt());
        dto.setSaveDscr(bo.getSaveDscr());
        dto.setRefId(bo.getRefId());
        return dto;
    }

    /**
     * 生成导入批次保存的目标池选项
     *
     * 执行顺序：
     * 1. 写入池 ID、经转义的名称和 CRMW 池类型
     *
     * @param pool 投资池配置
     * @return 目标池选项 JSON
     */
    private String buildOptionJson(InvestmentPoolBo pool) {
        return "{\"targetPoolId\":" + pool.getId()
                // 转义写入 JSON 字符串的文本
                + ",\"targetPoolName\":\"" + escapeJson(pool.getPoolName())
                + "\",\"poolType\":\"" + PoolType.CRMW.getCode() + "\"}";
    }

    /**
     * 转义写入 JSON 字符串的文本
     *
     * 执行顺序：
     * 1. 空值转成空字符串，其余对反斜线和双引号转义
     *
     * @param text 待处理的文本
     * @return 转义后的文本
     */
    private String escapeJson(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * 记录一条导入明细的校验失败
     *
     * 执行顺序：
     * 1. 将明细标为失败，保存合并后的原因和检查时间
     * 2. 旧请求立即更新该行，分页请求交由调用方统一批量写入
     *
     * @param item 当前调整项
     * @param reasons 用于展示或保存的失败原因
     * @param now 本次操作时间
     * @param batchWrite true=之后批量回写，false=当前方法逐行写回
     */
    private void markItemFail(SysImpTmpDetlBo item, List<String> reasons, Date now, boolean batchWrite) {
        // 1. 把本行标为校验失败并记录失败原因和时间
        item.setChkRslt("2");
        item.setChkDscr(String.join("；", reasons));
        item.setUpdtTime(now);
        // 2. 旧请求直接回写当前行，分页请求等整批一起写入
        if (!batchWrite) {
            crmwPoolExcelImportMapper.editItemCheckResult(item);
        }
    }

    /**
     * 按 Excel 表头读取一格文本
     *
     * 执行顺序：
     * 1. 优先匹配原始表头，未命中时用去掉首尾空白的表头匹配
     * 2. 返回去掉首尾空白的内容，找不到时返回空字符串
     *
     * @param row 按表头保存的一行 Excel 数据
     * @param header 要查找的 Excel 表头
     * @return 该单元格的文本
     */
    private String cell(Map<String, String> row, String header) {
        if (row == null) {
            return "";
        }
        if (row.containsKey(header)) {
            // 清理首尾空白，未填写时使用空字符串
            return trimToEmpty(row.get(header));
        }
        for (Map.Entry<String, String> e : row.entrySet()) {
            if (e.getKey() != null && header.equals(e.getKey().trim())) {
                // 清理首尾空白，未填写时使用空字符串
                return trimToEmpty(e.getValue());
            }
        }
        return "";
    }

    /**
     * 解析导入选项中的目标池 ID
     *
     * 执行顺序：
     * 1. 去掉首尾空白并转换为数字，空值或格式错误时返回 null
     *
     * @param text 导入选项保存的池 ID 文本
     * @return 数字格式的池 ID，无法解析时为 null
     */
    private Long parsePoolId(String text) {
        // 检查该值是否已填写
        if (isBlank(text)) {
            return null;
        }
        try {
            return Long.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析导入明细的 Excel 行号
     *
     * 执行顺序：
     * 1. 将文本转换为整数，无法转换时使用 0
     *
     * @param text 导入明细保存的行号文本
     * @return 导入明细对应的行号
     */
    private int parseRowNo(String text) {
        try {
            return Integer.parseInt(text);
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 生成导入行的 CRMW 组合去重标识
     *
     * 执行顺序：
     * 1. 将凭证和标的代码去掉首尾空白后用竖线拼接
     *
     * @param crmwScode CRMW 凭证代码
     * @param securityCode 标的证券代码
     * @return 导入组合去重标识
     */
    private String buildCombinationKey(String crmwScode, String securityCode) {
        // 清理首尾空白，未填写时使用空字符串
        return trimToEmpty(crmwScode) + "|" + trimToEmpty(securityCode);
    }

    /**
     * 清理文本并将空白统一为 null
     *
     * 执行顺序：
     * 1. 去掉首尾空白，空值或清理后为空时返回 null
     *
     * @param s 待处理的文本
     * @return 去掉首尾空白后的文本，输入为空或只有空白时返回 null
     */
    private String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /**
     * 清理文本首尾空白
     *
     * 执行顺序：
     * 1. 输入为 null 时使用空字符串，其他输入去掉首尾空白
     *
     * @param s 待处理的文本
     * @return 去掉首尾空白后的文本，输入为 null 或只有空白时返回空字符串
     */
    private String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    /**
     * 判断文本是否未填写
     *
     * 执行顺序：
     * 1. 检查文本是否为 null 或去掉首尾空白后为空
     *
     * @param s 待处理的文本
     * @return true=文本为空或只有空白，false=文本含非空白字符
     */
    private boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
