package com.znty.rrs.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.pagehelper.PageHelper;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.FundInvestmentType;
import com.znty.rrs.common.enums.HandlerType;
import com.znty.rrs.common.enums.PermissionType;
import com.znty.rrs.common.util.AdminUserIdUtil;
import com.znty.rrs.common.util.AssetExcelAdjustRules;
import com.znty.rrs.common.util.ExcelImportHelper;
import com.znty.rrs.entity.excelimport.AssetExcelCheckData;
import com.znty.rrs.entity.excelimport.AssetExcelCheckData.PoolMatch;
import com.znty.rrs.entity.excelimport.AssetExcelCheckData.PoolMember;
import com.znty.rrs.entity.excelimport.ExcelImportItemPage;
import com.znty.rrs.entity.excelimport.ExcelImportItemPage.FilterCounts;
import com.znty.rrs.entity.bo.FundInfoBo;
import com.znty.rrs.entity.bo.PoolPermissionBo;
import com.znty.rrs.entity.bo.SysImpTmpBo;
import com.znty.rrs.entity.bo.SysImpTmpDetlBo;
import com.znty.rrs.entity.fundpooladjust.FundAdjustCheckDto;
import com.znty.rrs.entity.fundpooladjust.FundAdjustCheckReq;
import com.znty.rrs.entity.fundpooladjust.FundAdjustSubmitDto;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustSubmitReq;
import com.znty.rrs.entity.fundpoolexcelimport.FundPoolExcelImportCheckItemDto;
import com.znty.rrs.entity.fundpoolexcelimport.FundPoolExcelImportDto;
import com.znty.rrs.entity.fundpoolexcelimport.FundPoolExcelImportItemDto;
import com.znty.rrs.entity.fundpoolexcelimport.FundPoolExcelImportReq;
import com.znty.rrs.entity.investmentpool.InvestmentPoolDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.service.ExcelImportCheckSnapshotService.SnapshotSummary;
import com.znty.rrs.mapper.FundPoolAdjustMapper;
import com.znty.rrs.mapper.FundPoolExcelImportMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import java.math.BigDecimal;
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
import java.util.stream.Collectors;
import javax.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 处理基金池 Excel 导入的预览、校验和提交
 *
 * 将上传文件记录为导入批次和逐行明细，供页面查看校验及保存结果
 * 导入时选择清空目标池，会把需要调出的原在池基金加入校验结果
 * 基金调库规则和正式提交复用 {@link FundPoolAdjustService}，按选定的导入范围回写每行处理状态
 */
@Service
public class FundPoolExcelImportService {

    /** 基金导入业务类型 */
    private static final String BIZ_TYPE = "fund_pool_excel";

    /** 七列固定表头 */
    private static final List<String> HEADERS = Arrays.asList("父池名称", "子池名称", "基金名称", "基金代码",
            "基金评分", "基金投资类型", "风管领导审批");

    /** 最大上传字节数 */
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;

    /** 最大非空数据行数 */
    private static final int MAX_ROWS = 400000;

    /** 导入明细一次批量写入的行数（单行 42 列，控制在 1000 条以内避免超过 MySQL 参数上限） */
    private static final int DETAIL_BATCH_SIZE = 1000;

    /** 按主键 IN 分片查询或重置状态的最大条数 */
    private static final int QUERY_BATCH_SIZE = 2000;

    /** JSON 快照序列化组件 */
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 导入校验结果明细存储 */
    @Resource
    private ExcelImportCheckSnapshotService excelImportCheckSnapshotService;

    /** 导入临时表及基金池查询组件 */
    @Resource
    private FundPoolExcelImportMapper fundPoolExcelImportMapper;

    /** 基金专属业务校验及整批提交组件 */
    @Resource
    private FundPoolAdjustService fundPoolAdjustService;

    /** 基金主档及在途流程查询组件 */
    @Resource
    private FundPoolAdjustMapper fundPoolAdjustMapper;

    /** 用户角色及 Excel 导入权限查询组件 */
    @Resource
    private InvestmentPoolMapper investmentPoolMapper;

    /** 原始上传文件名处理组件 */
    @Resource
    private SysAttachmentService sysAttachmentService;

    /**
     * 上传固定七列模板并保存原始文本，上传后导入参数锁定
     *
     * 执行顺序：
     * 1. 核对方向、操作人和清空选项，再解析模板
     * 2. 保存本批固定选项和通用说明
     * 3. 分批按代码读取基金主档，用主档名称回填可识别的导入行
     * 4. 保存批次和导入明细，再返回首屏
     *
     * @param req 上传方向、清空参数及当前操作人
     * @param file 七列基金导入 Excel 文件
     * @param originalFileNameListJson 上传文件原始名称列表 JSON，可为空
     * @return 基金 Excel 导入结果
     */
    @Transactional(rollbackFor = Exception.class)
    public FundPoolExcelImportDto uploadExcel(FundPoolExcelImportReq req, MultipartFile file,
                                             String originalFileNameListJson) {
        // 1. 校验上传方向、用户及清空专用参数
        validateUpload(req, file);
        List<Map<String, String>> rows = ExcelImportHelper.parseFirstSheet(file, MAX_ROWS,
                new HashSet<>(Arrays.asList("基金评分", "基金投资类型", "风管领导审批")));
        if (!rows.get(0).keySet().containsAll(HEADERS)) {
            throw new BizException("基金模板必须包含七列：" + String.join("、", HEADERS));
        }
        Date now = new Date();
        String impId = UUID.randomUUID().toString().replace("-", "");
        SysImpTmpBo batch = new SysImpTmpBo();
        batch.setImpId(impId);
        batch.setBizType(BIZ_TYPE);
        batch.setTemplateCode("fund_pool_import");
        List<String> names = sysAttachmentService.parseOriginalFileNameListJson(originalFileNameListJson);
        batch.setFileName(sysAttachmentService.resolveUploadOriginalFileName(file, names));
        batch.setFileSize(file.getSize());
        batch.setFld001(req.getDirection());
        batch.setFld011(req.getAdjustReason());
        batch.setFld012(req.getAdjustAdvice());
        // 2. 固定导入选项和清空三字段，不接受校验或提交时覆盖
        batch.setOptionJson(writeJson(reqOptions(req)));
        batch.setTotalCount(rows.size());
        batch.setPassCount(0);
        batch.setFailCount(0);
        batch.setChkRslt("0");
        batch.setSaveRslt("0");
        batch.setOpterId(req.getCurrentUserId().trim());
        batch.setOpterName(req.getCurrentUserName());
        batch.setImpTime(now);
        batch.setIsDeleted(0);
        batch.setCrteTime(now);
        batch.setUpdtTime(now);
        // 3. 分批读取主档名称，避免逐行查询
        Map<String, FundInfoBo> masters = AssetExcelCheckData.queryMasters(
                rows.stream().map(row -> row.get("基金代码")).collect(Collectors.toList()),
                fundPoolAdjustMapper::queryExcelMasterList, FundInfoBo::getFundCode);
        List<SysImpTmpDetlBo> items = new ArrayList<>();
        for (Map<String, String> row : rows) {
            SysImpTmpDetlBo item = new SysImpTmpDetlBo();
            item.setImpId(impId);
            item.setImpDetlId(UUID.randomUUID().toString().replace("-", ""));
            item.setRowNo(Integer.valueOf(row.get("__rowNo")));
            item.setFld001(row.get("基金代码"));
            item.setFld002(row.get("基金名称"));
            item.setFld003(row.get("父池名称"));
            item.setFld004(row.get("子池名称"));
            item.setFld005(row.get("基金评分"));
            item.setFld006(row.get("基金投资类型"));
            item.setFld007(row.get("风管领导审批"));
            FundInfoBo fund = masters.get(item.getFld001());
            if (fund != null) {
                item.setFld002(fund.getFundName());
            }
            for (String header : HEADERS) {
                if (row.get(header).length() > 200) {
                    throw new BizException("Excel 第 " + item.getRowNo() + " 行「" + header + "」不能超过 200 字");
                }
            }
            item.setChkRslt("0");
            item.setSaveRslt("0");
            item.setOpterId(batch.getOpterId());
            item.setImpTime(now);
            item.setIsDeleted(0);
            item.setCrteTime(now);
            item.setUpdtTime(now);
            items.add(item);
        }
        // 上传预览先标出按原始名称可识别的重复行
        Map<Integer, Integer> duplicateRows = AssetExcelCheckData.findDuplicateRows(items, row ->
                row.getFld003().isEmpty() || row.getFld004().isEmpty() ? null
                        : Arrays.asList(row.getFld003().toLowerCase(Locale.ROOT), row.getFld004().toLowerCase(Locale.ROOT)));
        for (SysImpTmpDetlBo row : items) {
            Integer firstRow = duplicateRows.get(row.getRowNo());
            if (firstRow != null) {
                row.setChkRslt("3");
                row.setChkDscr("与 Excel 第 " + firstRow + " 行的基金代码和目标池重复");
            }
        }
        batch.setFailCount(duplicateRows.size());
        fundPoolExcelImportMapper.addBatch(batch);
        for (int index = 0; index < items.size(); index += DETAIL_BATCH_SIZE) {
            int end = Math.min(index + DETAIL_BATCH_SIZE, items.size());
            fundPoolExcelImportMapper.addItemList(items.subList(index, end));
        }
        req.setImpId(impId);
        req.setPageIndex(1);
        // 4. 返回已保存的批次及首屏原始明细
        return queryTask(req);
    }

    /**
     * 查询基金批次及服务器快照
     *
     * 执行顺序：
     * 1. 仅加载基金业务的有效批次
     * 2. 读取批次状态和校验摘要，查询本页原始明细
     *
     * @param req 导入批次号及原始明细分页条件
     * @return 基金 Excel 导入结果
     */
    public FundPoolExcelImportDto queryTask(FundPoolExcelImportReq req) {
        // 1. 仅加载基金业务的有效批次
        SysImpTmpBo batch = requireBatch(req, false);
        // 2. 整理批次状态、校验摘要和本页原始明细
        FundPoolExcelImportDto dto = toTaskDto(batch);
        // 按请求的页码和页大小补齐原始导入行及统计
        dto.setItems(loadItemPage(req, batch));
        return dto;
    }

    /**
     * 查询当前校验版本的一页结果
     *
     * 执行顺序：
     * 1. 确认批次属于当前导入业务，再按校验版本、筛选条件和页大小查询结果
     *
     * @param req 批次号、当前校验版本和分页筛选条件
     * @return 校验结果或提交确认项的本页明细和总条数
     */
    @Transactional(readOnly = true)
    public PageResult<ObjectNode> queryCheckPage(FundPoolExcelImportReq req) {
        // 确认批次归属后查询指定版本的结果
        return excelImportCheckSnapshotService.queryAssetCheckPage(requireBatch(req, false), req);
    }

    /**
     * 分页查询基金原始明细
     *
     * 执行顺序：
     * 1. 核对批次号和基金导入批次是否有效
     * 2. 使用已核实的批次查询当前页明细及总条数
     *
     * @param req 导入批次号、校验结果筛选及分页条件
     * @return 基金 Excel 导入明细及分页信息
     */
    public PageResult<FundPoolExcelImportItemDto> queryItemPage(FundPoolExcelImportReq req) {
        // 1. 核对批次类型和状态
        SysImpTmpBo batch = requireBatch(req, false);
        // 2. 按已核实的批次查询本页导入明细
        return loadItemPage(req, batch);
    }

    /**
     * 查询已确认批次的原始导入明细
     *
     * 执行顺序：
     * 1. 复用批次数量，有关键字时一次统计各状态的命中行数
     * 2. 当前页有数据时，按校验状态和关键字查询本页原始导入行
     *
     * @param req 批次号、筛选与分页条件
     * @param batch 已加载的导入批次
     * @return 本页原始行、筛选命中数与整批数
     */
    private ExcelImportItemPage<FundPoolExcelImportItemDto> loadItemPage(FundPoolExcelImportReq req, SysImpTmpBo batch) {
        // 1. 未校验时 failCount 为预检失败数，校验后 passCount 与 failCount 仅统计本次校验批次
        boolean checkDone = batch.getResultJson() != null && !"0".equals(batch.getChkRslt());
        FilterCounts batchCounts = FilterCounts.forBatch(
                batch.getTotalCount() == null ? 0 : batch.getTotalCount(),
                batch.getPassCount() == null ? 0 : batch.getPassCount(),
                batch.getFailCount() == null ? 0 : batch.getFailCount(),
                checkDone);
        String keyword = req.getKeyword() == null || req.getKeyword().trim().isEmpty() ? null : req.getKeyword().trim();
        FilterCounts filterCounts = keyword == null ? batchCounts
                : fundPoolExcelImportMapper.queryItemFilterCounts(batch.getImpId(), keyword);
        String status = req.getChkRslt() == null || req.getChkRslt().trim().isEmpty() ? null : req.getChkRslt().trim();
        List<FundPoolExcelImportItemDto> records = new ArrayList<>();
        ExcelImportItemPage<FundPoolExcelImportItemDto> page = new ExcelImportItemPage<>(
                records, req.getPageIndex(), req.getPageSize(), status, filterCounts, batchCounts);
        if ((req.getPageIndex() - 1L) * req.getPageSize() >= page.getTotal()) {
            return page;
        }
        // 2. 当前状态总数已确定，分页仅读取本页明细
        PageHelper.startPage(req.getPageIndex(), req.getPageSize(), false);
        List<SysImpTmpDetlBo> rows = fundPoolExcelImportMapper.queryItemPage(batch.getImpId(), status, keyword);
        for (SysImpTmpDetlBo row : rows) {
            // 映射原始字段，非法三字段仍保留原文
            records.add(toItemDto(row));
        }
        return page;
    }

    /**
     * 校验原始行、清空差集及跨来源组冲突
     *
     * 执行顺序：
     * 1. 锁定批次，防止与提交或取消同时执行
     * 2. 拒绝已提交或没有明细的批次
     * 3. 确定本次操作人，用于重新核对权限
     * 4. 读取上传时固定的选项
     * 5. 批量读取主档、池配置和池状态，并分批匹配父子池名称
     * 6. 校验原始行和清空差集，标记同一对象同一目标池的跨组冲突
     * 7. 阻断主项失败的配套项，汇总并保存来源明细状态
     * 8. 分页请求保存当前校验版本及批次摘要，旧请求保存完整结果
     * 9. 分页请求复用本轮更新的明细返回指定页，旧请求沿用任务查询
     *
     * @param req 待校验批次号及实时权限复核的操作人
     * @return 基金 Excel 导入结果
     */
    @Transactional(rollbackFor = Exception.class)
    public FundPoolExcelImportDto checkImport(FundPoolExcelImportReq req) {
        // 1. 锁定批次，禁止与提交和取消交叉执行
        SysImpTmpBo batch = requireBatch(req, true);
        // 2. 拒绝已提交或没有明细的批次，按勾选范围读取参与本次校验的行
        requireUnsubmitted(batch);
        List<SysImpTmpDetlBo> rows = selectImportItems(req, batch);
        if (rows.isEmpty()) {
            throw new BizException("导入明细为空");
        }
        Date now = new Date();
        int total = req.getItemSelectionMode() == null ? rows.size()
                : (batch.getTotalCount() == null ? 0 : batch.getTotalCount());
        if (rows.size() < total) {
            // 保留未勾选的预检失败说明，清除已取消勾选的旧通过和旧校验失败状态
            resetSkippedItems(batch, rows, now);
        }
        // 3. 用户身份用于实时权限复核
        String userId = currentUserId(req, batch);
        // 4. 解析上传时固定的参数
        JsonNode options = readJson(batch.getOptionJson());
        boolean allowRelations = options.path("allowLinkMutex").asBoolean();
        // 失败行未进入基金完整规则时也展示目标池的真实全路径
        Map<Long, String> poolNames = new HashMap<>();
        for (InvestmentPoolDto pool : investmentPoolMapper.queryPoolFullNameList()) {
            poolNames.put(pool.getId(), pool.getPoolFullName());
        }
        // 5. 批量读取主档和池状态，再集中匹配每对父子池名称
        Map<String, FundInfoBo> masters = AssetExcelCheckData.queryMasters(
                rows.stream().map(SysImpTmpDetlBo::getFld001).collect(Collectors.toList()),
                fundPoolAdjustMapper::queryExcelMasterList, FundInfoBo::getFundCode);
        AssetExcelCheckData excel = fundPoolAdjustService.loadExcelCheckData(userId);
        fundPoolAdjustService.loadExcelStates(excel, masters.keySet(), null, null);
        // 按不同父子池名称组合批量查询，保留可匹配到多个池的结果
        List<PoolMatch> poolNamesToMatch = rows.stream()
                .filter(row -> row.getFld003() != null && !row.getFld003().isEmpty()
                        && row.getFld004() != null && !row.getFld004().isEmpty())
                .map(row -> new PoolMatch(row.getFld003(), row.getFld004())).distinct().collect(Collectors.toList());
        Map<List<String>, List<PoolMatch>> matchedPools = new HashMap<>();
        for (int offset = 0; offset < poolNamesToMatch.size(); offset += 200) {
            List<PoolMatch> matches = fundPoolExcelImportMapper.queryExcelPoolMatchList(
                    poolNamesToMatch.subList(offset, Math.min(offset + 200, poolNamesToMatch.size())));
            for (PoolMatch match : matches) {
                List<String> names = Arrays.asList(match.getParentPoolName(), match.getChildPoolName());
                matchedPools.computeIfAbsent(names, key -> new ArrayList<>()).add(match);
            }
        }
        // 预加载当前用户的 Excel 导入池权限集合
        Set<Long> excelAllowedPools = queryExcelImportablePoolIds(userId);
        // 6. 逐行校验已匹配的数据，按需补充清空出库项和跨组冲突
        List<FundPoolExcelImportCheckItemDto> checks = new ArrayList<>();
        Map<Long, Set<String>> reserveCodes = new LinkedHashMap<>();
        // 解析到同一真实目标池时，即使 Excel 池名大小写写法不同也按重复行处理
        Map<Integer, Integer> duplicateRows = AssetExcelCheckData.findDuplicateRows(rows, row -> {
            List<PoolMatch> matches = matchedPools.get(Arrays.asList(row.getFld003(), row.getFld004()));
            return matches != null && matches.size() == 1 ? matches.get(0).getPoolId() : null;
        });
        for (SysImpTmpDetlBo row : rows) {
            // 池代码先解析，三字段失败行也纳入清空保留集合
            checks.addAll(checkRow(row, batch, userId, allowRelations, reserveCodes, poolNames,
                    matchedPools, masters, excel, excelAllowedPools, duplicateRows.get(row.getRowNo())));
        }
        if ("in".equals(batch.getFld001()) && options.path("clearTarget").asBoolean()) {
            if (rows.size() < total) {
                // 部分勾选校验时仍需用整批可识别行构建清空保留名单，避免未勾选行被误判为清空差集
                appendBatchReserveCodes(batch, reserveCodes, matchedPools, masters);
            }
            // 按目标池差集生成清空出库来源组
            List<FundPoolExcelImportCheckItemDto> clears = checkClearItems(reserveCodes, options, userId, allowRelations,
                    masters, excel, excelAllowedPools);
            clears.addAll(checks);
            checks = clears;
        }
        // 任何方向的同基金同池跨组冲突均阻断所有相关来源组
        markConflicts(checks, duplicateRows.keySet());
        // 7. 阻断失败主项的配套项，再按原始行汇总并回写校验状态
        blockFailedSourceGroups(checks);
        Map<Long, FundPoolExcelImportCheckItemDto> primaryBySource = new HashMap<>();
        Map<Long, Set<String>> tipsBySource = new HashMap<>();
        long tipCount = 0;
        for (FundPoolExcelImportCheckItemDto item : checks) {
            if ("manual".equals(item.getItemTag())) {
                primaryBySource.putIfAbsent(item.getSourceItemId(), item);
            }
            // 汇总同一来源中可调整的主项和配套项的提示
            if (item.isCanAdjust() && (!item.getWarnings().isEmpty() || !item.getFailReasons().isEmpty())) {
                Set<String> tips = tipsBySource.computeIfAbsent(item.getSourceItemId(), key -> new LinkedHashSet<>());
                tips.addAll(item.getFailReasons());
                tips.addAll(item.getWarnings());
                tipCount++;
            }
        }
        int pass = 0;
        for (SysImpTmpDetlBo row : rows) {
            FundPoolExcelImportCheckItemDto primary = primaryBySource.get(row.getId());
            boolean ok = primary != null && primary.isCanAdjust();
            row.setChkRslt(ok ? "1" : "2");
            // 有提示的来源仍标记为通过，完整提示由结果页展示
            Set<String> tips = tipsBySource.getOrDefault(row.getId(), Collections.emptySet());
            if (ok) {
                row.setChkDscr(tips.isEmpty() ? "校验通过" : "调整提示：" + String.join("；", tips));
            } else {
                row.setChkDscr(primary == null ? "校验无主项" : String.join("；", primary.getFailReasons()));
            }
            row.setUpdtTime(new Date());
            if (!req.isPagedCheckResults() && excelImportCheckSnapshotService == null) {
                fundPoolExcelImportMapper.editItemCheckResult(row);
            }
            if (ok) {
                pass++;
            }
        }
        if (req.isPagedCheckResults() || excelImportCheckSnapshotService != null) {
            // 批量保存校验后的原始行状态
            excelImportCheckSnapshotService.saveSourceChecks(batch.getImpId(), rows, false);
        }
        batch.setPassCount(pass);
        int selectedFail = rows.size() - pass;
        batch.setFailCount(selectedFail);
        long failedChecks = checks.stream().filter(item -> !item.isCanAdjust()).count();
        batch.setChkRslt(failedChecks == 0 && selectedFail == 0 ? "1" : "2");
        batch.setChkDscr("本次勾选通过 " + pass + " 条，失败 " + selectedFail + " 条；不可调整项 "
                + failedChecks + " 条" + (tipCount == 0 ? "" : "；有调整提示 " + tipCount + " 条"));
        // 8. 保存本轮校验结果和批次摘要
        if (req.isPagedCheckResults()) {
            batch.setResultJson(excelImportCheckSnapshotService.replaceFundSnapshot(batch, checks));
        } else {
            ObjectNode snapshot = objectMapper.createObjectNode();
            snapshot.set("checkItems", objectMapper.valueToTree(checks));
            // 保存旧请求使用的整批校验结果
            batch.setResultJson(writeJson(snapshot));
        }
        batch.setUpdtTime(now);
        fundPoolExcelImportMapper.editBatchCheckResult(batch);
        // 9. 旧请求继续查询任务，分页请求按部分勾选与延迟设置返回摘要或首屏明细
        if (!req.isPagedCheckResults()) {
            // 沿用旧请求的任务及明细查询条件
            return queryTask(req);
        }
        // 根据已经汇总的批次状态生成任务信息
        FundPoolExcelImportDto dto = toTaskDto(batch);
        if (rows.size() < total) {
            if (!req.isDeferItemPage()) {
                FundPoolExcelImportReq first = new FundPoolExcelImportReq();
                first.setImpId(batch.getImpId());
                first.setPageIndex(1);
                first.setPageSize(req.getPageSize());
                // 兼容需要直接返回明细首屏的调用方
                dto.setItems(loadItemPage(first, batch));
            }
            return dto;
        }
        // 按请求页码和页大小从已更新的原始行取数
        int pageIndex = req.getPageIndex();
        int pageSize = req.getPageSize();
        FilterCounts counts = FilterCounts.forBatch(total, pass, selectedFail, true);
        List<FundPoolExcelImportItemDto> details = rows.stream().skip((long) (pageIndex - 1) * pageSize)
                .limit(pageSize).map(this::toItemDto).collect(Collectors.toList());
        dto.setItems(new ExcelImportItemPage<>(details, pageIndex, pageSize, null, counts, counts));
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
    private List<SysImpTmpDetlBo> selectImportItems(FundPoolExcelImportReq req, SysImpTmpBo batch) {
        String mode = req.getItemSelectionMode();
        List<Long> changes = req.getItemSelectionIds();
        // 1. 全选和首次校验前未出现预检失败行的默认勾选无需查询主键列表
        boolean allEligible = "eligible".equals(mode) && batch.getResultJson() == null
                && Integer.valueOf(0).equals(batch.getFailCount());
        if (mode == null || (("all".equals(mode) || allEligible) && (changes == null || changes.isEmpty()))) {
            return fundPoolExcelImportMapper.queryBatchItemList(batch.getImpId());
        }
        // 2. 对整批基准应用跨页反选，筛选条件不参与校验
        Set<Long> ids = new LinkedHashSet<>();
        if ("passed".equals(mode) || "eligible".equals(mode) || "all".equals(mode)) {
            ids.addAll(fundPoolExcelImportMapper.queryItemSelectionIds(batch.getImpId(), mode));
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
     * 按主键分批读取本次校验来源行
     *
     * 执行顺序：
     * 1. 整批选择只读一次，部分选择每次最多读取 2000 行
     * 2. 跨分片时按原始行号和主键恢复顺序
     *
     * @param batch 当前批次
     * @param ids 本次来源主键
     * @return 当前批次中匹配的明细
     */
    private List<SysImpTmpDetlBo> loadImportItemsByIds(SysImpTmpBo batch, Set<Long> ids) {
        // 1. 整批操作避免拆成大量主键查询
        if (ids.size() > QUERY_BATCH_SIZE && Integer.valueOf(ids.size()).equals(batch.getTotalCount())) {
            return fundPoolExcelImportMapper.queryBatchItemList(batch.getImpId()).stream()
                    .filter(row -> ids.contains(row.getId())).collect(Collectors.toList());
        }
        List<Long> keys = new ArrayList<>(ids);
        List<SysImpTmpDetlBo> rows = new ArrayList<>(keys.size());
        for (int i = 0; i < keys.size(); i += QUERY_BATCH_SIZE) {
            int end = Math.min(i + QUERY_BATCH_SIZE, keys.size());
            rows.addAll(fundPoolExcelImportMapper.queryItemsByIds(batch.getImpId(), keys.subList(i, end)));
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
     * 2. 仅在存在旧状态需要清理时查出主键并分批恢复为待校验
     *
     * @param batch 当前导入批次
     * @param selected 本次校验行
     * @param now 本次操作时间
     */
    private void resetSkippedItems(SysImpTmpBo batch, List<SysImpTmpDetlBo> selected, Date now) {
        // 1. 未勾选的预检失败行保留原状态和说明，仅清理取消勾选的旧通过和旧校验失败行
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
        // 2. 只清理取消勾选的旧通过和旧校验失败行，普通待校验和预检失败行无需更新
        Set<Long> stale = new HashSet<>(fundPoolExcelImportMapper.queryItemSelectionIds(batch.getImpId(), "checked"));
        selected.forEach(row -> stale.remove(row.getId()));
        List<Long> ids = new ArrayList<>(stale);
        for (int i = 0; i < ids.size(); i += QUERY_BATCH_SIZE) {
            int end = Math.min(i + QUERY_BATCH_SIZE, ids.size());
            fundPoolExcelImportMapper.resetItemStatusByIds(batch.getImpId(), ids.subList(i, end), now);
        }
    }

    /**
     * 仅从持久化快照提交通过项，客户端只选择快照中允许的流程
     *
     * 执行顺序：
     * 1. 检查调整原因和意见的长度
     * 2. 锁定批次，防止与重新校验或取消同时执行
     * 3. 拒绝已提交或尚未校验的批次
     * 4. 按服务端校验快照核对版本、勾选范围和流程改选
     * 5. 按已勾选项构造基金申请，只有配套项被勾选时从原主项取得默认流程，整批复核后写入
     * 6. 回写已提交的来源明细、选用的流程及批次结果
     * 7. 返回审批申请，池状态由最终审批更新
     *
     * @param req 批次号、校验版本、勾选范围、候选流程选择及提交说明
     * @return 基金 Excel 导入结果
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public FundPoolExcelImportDto submitImport(FundPoolExcelImportReq req) {
        // 1. 原因建议使用 TEXT 业务槽，仍限制用户输入长度
        validateReasonAdvice(req);
        // 2. 提交与校验、取消共用批次锁
        SysImpTmpBo batch = requireBatch(req, true);
        // 3. 防止重复提交
        requireUnsubmitted(batch);
        if ("0".equals(batch.getChkRslt()) || batch.getResultJson() == null) {
            throw new BizException("请先校验导入数据");
        }
        // 4. 核对当前校验版本，再从快照核对勾选项与流程
        SnapshotSummary summary = ExcelImportCheckSnapshotService.readSummary(objectMapper, batch);
        if (summary != null || req.getCheckVersion() != null) {
            excelImportCheckSnapshotService.requireVersion(summary, req.getCheckVersion());
        }
        // 加载本批次已持久化的校验结果列表，分页快照按勾选主键分段读取
        Map<String, FundPoolExcelImportCheckItemDto> flowSources = new HashMap<>();
        List<FundPoolExcelImportCheckItemDto> checks;
        if (summary == null) {
            checks = readChecks(batch.getResultJson());
            // 根据客户端选择核对服务器候选，忽略其业务字段
            applySelectedFlows(checks, req.getCheckItems());
            // 来源主项失败时，同组配套项也不能提交
            blockFailedSourceGroups(checks);
        } else {
            // 按勾选范围分批读取已选快照，并补齐仅选配套项时的来源主项默认流程
            checks = excelImportCheckSnapshotService.queryFundSubmission(batch, summary, req, flowSources);
        }
        // 5. 按勾选范围构造基金申请，再按整批复核和写入
        Map<String, Long> sourceByGroup = new HashMap<>();
        for (FundPoolExcelImportCheckItemDto item : checks) {
            if (item.isCanAdjust() && item.getSourceItemId() != null) {
                sourceByGroup.putIfAbsent(item.getAdjustGroupKey(), item.getSourceItemId());
            }
        }
        Set<Long> sourceIds = new HashSet<>(sourceByGroup.values());
        for (FundPoolExcelImportCheckItemDto primary : flowSources.values()) {
            if (primary.getSourceItemId() != null && sourceByGroup.containsKey(primary.getAdjustGroupKey())) {
                sourceIds.add(primary.getSourceItemId());
            }
        }
        // 分页入口只读本次实际勾选的原始来源，旧快照继续兼容
        Map<Long, SysImpTmpDetlBo> sources = summary == null
                ? fundPoolExcelImportMapper.queryBatchItemList(batch.getImpId()).stream()
                        .collect(Collectors.toMap(SysImpTmpDetlBo::getId, row -> row))
                : excelImportCheckSnapshotService.queryAssetSourceItems(batch.getImpId(), sourceIds);
        // 按勾选结果与持久化来源行构建基金提交请求列表
        List<FundPoolAdjustSubmitReq> requests = buildSubmitRequests(checks, flowSources, sources, batch, req);
        if (requests.isEmpty()) {
            throw new BizException("没有可提交的校验结果");
        }
        List<FundAdjustSubmitDto> results;
        try {
            // 在任何日志写入前整批锁定主档并复核，避免继续使用已转正或取消的临时代码
            results = fundPoolAdjustService.addExcelImportAdjustLogList(requests);
        } catch (BizException exception) {
            // 主档已不可用时要求重建导入批次，保留原始行及校验快照
            if ("已终止或退市基金不能发起调库".equals(exception.getMessage())) {
                throw new BizException("基金代码已不可用（已终止、退市或临时代码已转正/取消），请重置并重新上传");
            }
            throw exception;
        }
        List<Long> logIds = new ArrayList<>();
        List<String> batchNos = new ArrayList<>();
        for (FundAdjustSubmitDto result : results) {
            logIds.addAll(result.getAdjustLogIds());
            batchNos.addAll(result.getAdjustBatchNos());
        }
        // 按本次提交的组核对来源与首条日志，仅勾配套项也回写其原始 Excel 行
        Map<Long, Long> sourceRefs = new LinkedHashMap<>();
        for (int index = 0; index < requests.size(); index++) {
            String group = requests.get(index).getItems().get(0).getAdjustGroupKey();
            FundPoolExcelImportCheckItemDto source = flowSources.get(group);
            Long sourceId = source == null ? sourceByGroup.get(group) : source.getSourceItemId();
            if (sourceId != null) {
                sourceRefs.put(sourceId, results.get(index).getAdjustLogIds().get(0));
            }
        }
        if (summary != null || excelImportCheckSnapshotService != null) {
            // 优先按实际提交的来源主键批量回写状态和日志引用
            excelImportCheckSnapshotService.saveAssetSubmittedSources(batch.getImpId(), sourceRefs);
        } else {
            for (Map.Entry<Long, Long> ref : sourceRefs.entrySet()) {
                SysImpTmpDetlBo row = sources.get(ref.getKey());
                row.setSaveRslt("1");
                row.setSaveDscr("提交成功");
                row.setRefId(ref.getValue());
                row.setUpdtTime(new Date());
                fundPoolExcelImportMapper.editItemSaveResult(row);
            }
        }
        ObjectNode snapshot;
        if (summary == null) {
            snapshot = objectMapper.createObjectNode();
            snapshot.set("checkItems", objectMapper.valueToTree(checks));
        } else {
            // 保存基金本次实际选用的流程，供结果页展示
            excelImportCheckSnapshotService.saveFundSelectedFlows(batch, summary, checks, req.getFlowChoices());
            // 在分页校验摘要中保留原版本和统计数据
            snapshot = (ObjectNode) readJson(batch.getResultJson());
        }
        snapshot.set("logIds", objectMapper.valueToTree(logIds));
        snapshot.set("adjustBatchNoList", objectMapper.valueToTree(batchNos));
        snapshot.put("submitted", true);
        // 6. 回写成功提交的来源、流程及批次结果
        batch.setResultJson(writeJson(snapshot));
        batch.setSaveRslt("1");
        batch.setSaveDscr("提交成功，共 " + logIds.size() + " 条基金调库记录");
        if (req.getAdjustReason() != null) {
            batch.setFld011(req.getAdjustReason());
        }
        if (req.getAdjustAdvice() != null) {
            batch.setFld012(req.getAdjustAdvice());
        }
        batch.setUpdtTime(new Date());
        fundPoolExcelImportMapper.editBatchSaveResult(batch);
        // 7. 返回审批申请结果，池状态仍由最终审批落地
        return toTaskDto(batch);
    }

    /**
     * 取消未提交批次，返回取消前完整上下文及取消状态
     *
     * 执行顺序：
     * 1. 锁定导入批次，确认尚未提交后才允许取消
     * 2. 清理本批分页校验结果，再将原始明细和批次标记为删除
     * 3. 返回已取消的任务信息，供页面重置
     *
     * @param req 待取消的未提交批次号
     * @return 基金 Excel 导入结果
     */
    @Transactional(rollbackFor = Exception.class)
    public FundPoolExcelImportDto cancelImport(FundPoolExcelImportReq req) {
        // 1. 锁定批次，并确认尚未提交
        SysImpTmpBo batch = requireBatch(req, true);
        // 核对批次尚未提交
        requireUnsubmitted(batch);
        // 2. 清理本批校验结果，再标记明细和批次已删除
        SnapshotSummary cancelledSnapshot = ExcelImportCheckSnapshotService.readSummary(objectMapper, batch);
        if (cancelledSnapshot != null) {
            // 清除已取消批次的校验明细
            excelImportCheckSnapshotService.removeSnapshot(batch, cancelledSnapshot);
            batch.setResultJson(null);
        }
        fundPoolExcelImportMapper.deleteItemsByImpIdSoft(batch.getImpId());
        fundPoolExcelImportMapper.deleteBatchSoft(batch.getImpId());
        batch.setSaveRslt("3");
        batch.setSaveDscr("已取消");
        // 3. 返回已取消的批次状态，供页面重置
        return toTaskDto(batch);
    }

    /**
     * 解析一行目标池和三字段，复用完整基金校验
     *
     * 执行顺序：
     * 1. 从批量查询结果核对目标池与基金代码，保留清空时不得移出的代码
     * 2. 校验基金评分、投资类型和风管领导审批字段
     * 3. 基础检查失败时返回失败主项，否则执行调库及配套项校验
     *
     * @param row 持久化原始明细，包含 Excel 物理行号和三字段原文
     * @param batch 包含锁定调整方向的导入批次
     * @param userId 本次权限复核的操作人 ID
     * @param allowRelations 是否保留基金校验产生的联动和互斥项
     * @param reserveCodes 按目标池归集的保留代码，其他字段失败仍保留可识别的池和代码
     * @param poolNames 目标池 ID 与完整路径的映射
     * @param matchedPools 按原始父子池名称保留的匹配结果
     * @param masters 本轮按代码读取的基金主档
     * @param excel 本轮共用的池配置和审批状态
     * @param excelAllowedPools 本轮已预加载的目标池 Excel 导入权限集合
     * @param duplicateOf 重复行对应的首行，非重复时为空
     * @return 基金池 Excel 导入校验明细
     */
    private List<FundPoolExcelImportCheckItemDto> checkRow(SysImpTmpDetlBo row, SysImpTmpBo batch,
            String userId, boolean allowRelations, Map<Long, Set<String>> reserveCodes,
            Map<Long, String> poolNames, Map<List<String>, List<PoolMatch>> matchedPools,
            Map<String, FundInfoBo> masters, AssetExcelCheckData excel, Set<Long> excelAllowedPools,
            Integer duplicateOf) {
        List<String> failures = new ArrayList<>();
        if (duplicateOf != null) {
            failures.add("与 Excel 第 " + duplicateOf + " 行的基金代码和目标池重复");
        }
        PoolMatch pool = null;
        row.setFld009(null);
        row.setFld010(null);
        if (row.getFld001() == null || row.getFld001().isEmpty()) {
            failures.add("基金代码为空");
        }
        if (row.getFld003() == null || row.getFld003().isEmpty()
                || row.getFld004() == null || row.getFld004().isEmpty()) {
            failures.add("父池名称和子池名称不能为空");
        } else {
            List<String> names = Arrays.asList(row.getFld003(), row.getFld004());
            List<PoolMatch> pools = matchedPools.getOrDefault(names, Collections.emptyList());
            if (pools.size() != 1) {
                failures.add(pools.isEmpty() ? "未找到支持基金的启用叶子池" : "父子池名称匹配多个投资池，请修正数据");
            } else {
                pool = pools.get(0);
                row.setFld009(String.valueOf(pool.getPoolId()));
                row.setFld010(pool.getPoolType());
                if (row.getFld001() != null && !row.getFld001().isEmpty()) {
                    // 池和代码可识别即加入清空保留集合，后续三字段失败不移除
                    reserveCodes.computeIfAbsent(pool.getPoolId(), key -> new HashSet<>()).add(row.getFld001());
                }
            }
        }
        FundInfoBo fund = row.getFld001() == null ? null : masters.get(row.getFld001());
        if (fund != null) {
            row.setFld002(fund.getFundName());
            if (pool != null) {
                // 同时保留主档代码，避免大小写差异将同一基金误判为清空差集
                reserveCodes.computeIfAbsent(pool.getPoolId(), key -> new HashSet<>()).add(fund.getFundCode());
            }
        }
        FundPoolExcelImportCheckItemDto primary = new FundPoolExcelImportCheckItemDto();
        primary.setFundCode(fund == null ? row.getFld001() : fund.getFundCode());
        primary.setFundShortName(fund == null ? null : fund.getFundShortName());
        primary.setSecurityType(fund == null ? null : fund.getSecurityType());
        primary.setTargetPoolId(pool == null ? null : pool.getPoolId());
        primary.setPoolName(pool == null ? null : poolNames.get(pool.getPoolId()));
        primary.setPoolType(pool == null ? null : pool.getPoolType());
        primary.setAdjustDirection(batch.getFld001());
        primary.setSourceItemId(row.getId());
        primary.setRowNo(row.getRowNo());
        primary.setItemTag("manual");
        primary.setAdjustType("Excel导入");
        primary.setAdjustGroupKey("excel:" + row.getId());
        primary.setFailReasons(failures);
        primary.setWarnings(Collections.emptyList());
        primary.setFlowOptions(Collections.emptyList());
        try {
            // 评分必须能无损存入现有 DECIMAL(10,4)
            primary.setFundScore(parseScore(row.getFld005()));
            if (!FundInvestmentType.isValid(row.getFld006())) {
                throw new BizException("基金投资类型必须为 stock/equity_hybrid/money_market/bond_hybrid/other");
            }
            primary.setFundInvestmentType(row.getFld006());
            if (!"0".equals(row.getFld007()) && !"1".equals(row.getFld007())) {
                throw new BizException("风管领导审批必须为 0 或 1");
            }
            primary.setNeedRiskLeaderApproval(Integer.valueOf(row.getFld007()));
        } catch (BizException ex) {
            failures.add(ex.getMessage());
        }
        if (!failures.isEmpty()) {
            return new ArrayList<>(Collections.singletonList(primary));
        }
        // 所有通过基础解析的行均走基金权限、报告及准入校验
        return checkSourceGroup(primary, userId, allowRelations, masters, excel, excelAllowedPools);
    }

    /**
     * 部分勾选校验时用整批有效明细补齐清空保留名单
     *
     * 执行顺序：
     * 1. 读取当前批次全部导入明细，补查尚未匹配的目标池和基金主档
     * 2. 将所有可识别出唯一目标池和基金代码的导入行写入清空保留集合
     *
     * @param batch 当前导入批次
     * @param reserveCodes 目标池与保留基金代码的映射
     * @param matchedPools 已匹配的父子池名称缓存
     * @param masters 已加载的基金主档缓存
     */
    private void appendBatchReserveCodes(SysImpTmpBo batch, Map<Long, Set<String>> reserveCodes,
            Map<List<String>, List<PoolMatch>> matchedPools, Map<String, FundInfoBo> masters) {
        // 1. 读取整批导入明细，仅补查本次尚未匹配过的父子池和基金代码
        List<SysImpTmpDetlBo> allRows = fundPoolExcelImportMapper.queryBatchItemList(batch.getImpId());
        List<PoolMatch> missingPools = allRows.stream()
                .filter(row -> row.getFld003() != null && !row.getFld003().isEmpty()
                        && row.getFld004() != null && !row.getFld004().isEmpty())
                .filter(row -> !matchedPools.containsKey(Arrays.asList(row.getFld003(), row.getFld004())))
                .map(row -> new PoolMatch(row.getFld003(), row.getFld004())).distinct().collect(Collectors.toList());
        for (int offset = 0; offset < missingPools.size(); offset += 200) {
            List<PoolMatch> matches = fundPoolExcelImportMapper.queryExcelPoolMatchList(
                    missingPools.subList(offset, Math.min(offset + 200, missingPools.size())));
            for (PoolMatch match : matches) {
                List<String> names = Arrays.asList(match.getParentPoolName(), match.getChildPoolName());
                matchedPools.computeIfAbsent(names, key -> new ArrayList<>()).add(match);
            }
        }
        List<String> missingCodes = allRows.stream()
                .map(SysImpTmpDetlBo::getFld001)
                .filter(code -> code != null && !code.isEmpty() && !masters.containsKey(code))
                .distinct().collect(Collectors.toList());
        if (!missingCodes.isEmpty()) {
            masters.putAll(AssetExcelCheckData.queryMasters(
                    missingCodes, fundPoolAdjustMapper::queryExcelMasterList, FundInfoBo::getFundCode));
        }
        // 2. 所有可唯一匹配目标池且代码非空的 Excel 行都应保留，避免未勾选行被误判为清空差集
        for (SysImpTmpDetlBo row : allRows) {
            if (row.getFld001() == null || row.getFld001().isEmpty()
                    || row.getFld003() == null || row.getFld003().isEmpty()
                    || row.getFld004() == null || row.getFld004().isEmpty()) {
                continue;
            }
            List<PoolMatch> pools = matchedPools.getOrDefault(
                    Arrays.asList(row.getFld003(), row.getFld004()), Collections.emptyList());
            if (pools.size() != 1) {
                continue;
            }
            Long poolId = pools.get(0).getPoolId();
            Set<String> codes = reserveCodes.computeIfAbsent(poolId, key -> new HashSet<>());
            codes.add(row.getFld001());
            FundInfoBo fund = masters.get(row.getFld001());
            if (fund != null && fund.getFundCode() != null) {
                codes.add(fund.getFundCode());
            }
        }
    }

    /**
     * 为清空差集成员生成独立调出来源组
     *
     * 执行顺序：
     * 1. 没有可清空的目标池时返回空列表，否则集中读取已在池成员并排除导入名单
     * 2. 只补查本轮未加载的成员主档和审批状态
     * 3. 跳过目标池有在途流程的成员，为其余成员生成调出主项并校验配套项
     *
     * @param reserveCodes 本批目标池及 Excel 可识别基金的保留集合
     * @param options 上传时锁定的统一清空三字段
     * @param userId 本次权限复核的操作人 ID
     * @param allowRelations 是否保留清空项产生的联动和互斥项
     * @param masters 本轮按代码读取的基金主档
     * @param excel 本轮共用的池配置和审批状态
     * @param excelAllowedPools 当前用户具有 Excel 导入权限的投资池集合
     * @return 基金池 Excel 导入校验明细
     */
    private List<FundPoolExcelImportCheckItemDto> checkClearItems(Map<Long, Set<String>> reserveCodes,
            JsonNode options, String userId, boolean allowRelations, Map<String, FundInfoBo> masters, AssetExcelCheckData excel,
            Set<Long> excelAllowedPools) {
        List<FundPoolExcelImportCheckItemDto> checks = new ArrayList<>();
        if (reserveCodes.isEmpty()) {
            return checks;
        }
        // 1. 排除 Excel 名单，保留清空时需调出的成员
        List<PoolMember> candidates = fundPoolExcelImportMapper.queryExcelPoolMemberList(reserveCodes.keySet()).stream()
                .filter(member -> !reserveCodes.get(member.getPoolId()).contains(member.getObjectCode()))
                .collect(Collectors.toList());
        // 2. 只补查本轮尚未读取的代码
        Set<String> candidateCodes = candidates.stream().map(PoolMember::getObjectCode)
                .filter(code -> !masters.containsKey(code)).collect(Collectors.toSet());
        Map<String, FundInfoBo> extraMasters = AssetExcelCheckData.queryMasters(candidateCodes,
                fundPoolAdjustMapper::queryExcelMasterList, FundInfoBo::getFundCode);
        masters.putAll(extraMasters);
        fundPoolAdjustService.loadExcelStates(excel, extraMasters.keySet(), null, null);
        // 3. 排除在途成员后，生成并校验清空调出项
        for (PoolMember member : candidates) {
            if (excel.hasPending(member.getObjectCode(), member.getPoolId())) {
                continue;
            }
            FundInfoBo master = masters.get(member.getObjectCode());
            FundPoolExcelImportCheckItemDto source = new FundPoolExcelImportCheckItemDto();
            source.setFundCode(member.getObjectCode());
            source.setFundShortName(master == null ? null : master.getFundShortName());
            source.setSecurityType(master == null ? null : master.getSecurityType());
            source.setTargetPoolId(member.getPoolId());
            source.setAdjustDirection("out");
            source.setItemTag("clear");
            source.setAdjustType("Excel清空");
            source.setAdjustGroupKey("clear:" + member.getObjectCode() + ":" + member.getPoolId());
            source.setAdjustmentNote("首先清空目标池");
            // 使用已锁定的统一清空三字段
            source.setFundScore(parseScore(options.path("clearFundScore").asText()));
            source.setFundInvestmentType(options.path("clearFundInvestmentType").asText());
            source.setNeedRiskLeaderApproval(options.path("clearNeedRiskLeaderApproval").intValue());
            // 清空主项先按 manual 校验一般调出规则，再映射 clear 标签
            checks.addAll(checkSourceGroup(source, userId, allowRelations, masters, excel, excelAllowedPools));
        }
        return checks;
    }

    /**
     * 复用基金准入和导入权限校验，并映射来源组
     *
     * 执行顺序：
     * 1. 转换导入方向并透传基金评分，使用整批已读取的数据执行基金调库校验
     * 2. 根据联动与互斥开关保留对应结果，仅对手工或清空目标池核对 Excel 导入权限并设置默认流程
     * 3. 来源校验抛出业务错误时，保留该来源的失败说明
     *
     * @param source 手工或清空主项，携带来源标识和三字段
     * @param userId 用于导入权限复核的操作人 ID
     * @param allowRelations 是否保留该来源组的联动和互斥项
     * @param masters 本轮按代码读取的基金主档
     * @param excel 本轮共用的池配置和审批状态
     * @param excelAllowedPools 当前用户具有 Excel 导入权限的投资池集合
     * @return 基金池 Excel 导入校验明细
     */
    private List<FundPoolExcelImportCheckItemDto> checkSourceGroup(FundPoolExcelImportCheckItemDto source,
            String userId, boolean allowRelations, Map<String, FundInfoBo> masters,
            AssetExcelCheckData excel, Set<Long> excelAllowedPools) {
        FundAdjustCheckReq req = new FundAdjustCheckReq();
        req.setFundCode(source.getFundCode());
        req.setFundScore(source.getFundScore());
        FundAdjustCheckReq.CheckItem manual = new FundAdjustCheckReq.CheckItem();
        manual.setTargetPoolId(source.getTargetPoolId());
        // 1. 转换为基金调库使用的方向编码
        manual.setAdjustMode(toAdjustMode(source.getAdjustDirection()));
        req.setItems(Collections.singletonList(manual));
        try {
            FundAdjustCheckDto result = fundPoolAdjustService.checkExcelImportAdjust(req, userId, masters, excel);
            if (result == null || result.getItems() == null || result.getItems().isEmpty()) {
                throw new BizException("基金调库校验无结果");
            }
            // 2. 保留开关允许的配套项并整理页面结果
            List<FundPoolExcelImportCheckItemDto> mapped = new ArrayList<>();
            for (FundAdjustCheckDto.CheckResultItem item : result.getItems()) {
                if (!allowRelations && !"manual".equals(item.getItemTag())) {
                    continue;
                }
                FundPoolExcelImportCheckItemDto dto = new FundPoolExcelImportCheckItemDto();
                dto.setFundCode(item.getFundCode());
                dto.setFundShortName(item.getFundShortName());
                dto.setSecurityType(item.getSecurityType());
                dto.setTargetPoolId(item.getTargetPoolId());
                dto.setPoolName(item.getPoolName());
                dto.setPoolType(item.getPoolType());
                // 将基金内部枚举方向转换为导入 API 的 in/out
                dto.setAdjustDirection(toAdjustDirection(item.getAdjustMode()));
                dto.setItemTag("manual".equals(item.getItemTag()) ? source.getItemTag() : item.getItemTag());
                dto.setAdjustGroupKey(source.getAdjustGroupKey());
                dto.setSourceItemId(source.getSourceItemId());
                dto.setRowNo(source.getRowNo());
                dto.setCanAdjust(item.isCanAdjust());
                dto.setFailReasons(new ArrayList<>(item.getFailReasons()));
                dto.setWarnings(item.getWarnings());
                dto.setFlowOptions(item.getFlowOptions());
                dto.setFundScore(source.getFundScore());
                dto.setFundInvestmentType(source.getFundInvestmentType());
                dto.setNeedRiskLeaderApproval(source.getNeedRiskLeaderApproval());
                dto.setAdjustType("manual".equals(item.getItemTag()) ? source.getAdjustType()
                        : "linkage".equals(item.getItemTag()) ? "联动调整" : "互斥调整");
                dto.setAdjustmentNote(source.getAdjustmentNote() == null
                        ? dto.getAdjustType() + ("in".equals(dto.getAdjustDirection()) ? "调入" : "调出")
                        : source.getAdjustmentNote());
                // 对齐债券 Excel 导入：仅手工或清空目标池核对 Excel 导入权限，联动和互斥目标池不阻断
                if ("manual".equals(item.getItemTag()) && !hasExcelPermission(userId, item.getTargetPoolId(), excelAllowedPools)) {
                    dto.setCanAdjust(false);
                    String permMsg = "当前用户无权对投资池[" + item.getTargetPoolId() + "]进行 Excel 导入";
                    if (dto.getFailReasons().stream().noneMatch(msg -> msg.contains("Excel 导入"))) {
                        dto.getFailReasons().add(permMsg);
                    }
                }
                if (dto.isCanAdjust()) {
                    for (FundAdjustCheckDto.FlowOption option : item.getFlowOptions()) {
                        if (option.isSelectable()) {
                            dto.setSelectedFlowId(option.getFlowId());
                            dto.setSelectedFlowKey(option.getFlowKey());
                            dto.setSelectedFlowType(option.getFlowType());
                            break;
                        }
                    }
                }
                mapped.add(dto);
            }
            // 已在池或在途的项目阻断它所属的来源组，关闭联动时仅检查主项
            List<String> blockingReasons = mapped.stream()
                    .flatMap(item -> item.getFailReasons().stream()
                            .filter(reason -> AssetExcelAdjustRules.isBlockingStateFailure("基金", reason))
                            .map(reason -> item.getPoolName() + "：" + reason))
                    .distinct().collect(Collectors.toList());
            if (!blockingReasons.isEmpty()) {
                for (FundPoolExcelImportCheckItemDto item : mapped) {
                    if (item.isCanAdjust()) {
                        item.setCanAdjust(false);
                        item.getFailReasons().addAll(blockingReasons);
                    }
                }
            }
            return mapped;
        } catch (BizException ex) {
            // 3. 将调库规则报错作为该来源的阻断原因
            source.setCanAdjust(false);
            source.setFailReasons(new ArrayList<>(Collections.singletonList(ex.getMessage())));
            source.setWarnings(Collections.emptyList());
            source.setFlowOptions(Collections.emptyList());
            return new ArrayList<>(Collections.singletonList(source));
        }
    }

    /**
     * 跨来源组同基金同池不得合并，全部相关组失败并定位来源
     *
     * 执行顺序：
     * 1. 按基金和目标池归集不同来源组，调整方向不参与去重
     * 2. 为所有冲突来源组生成包含 Excel 行号或清空来源的定位说明
     * 3. 将冲突回写到相关来源组的全部主项和关系项
     *
     * @param checks 待检查同基金同目标池跨来源组冲突的校验项
     * @param duplicateRows 已按原始行序拒绝的重复行号
     */
    private void markConflicts(List<FundPoolExcelImportCheckItemDto> checks, Set<Integer> duplicateRows) {
        // 1. 按基金和目标池归集不同来源组，调整方向不参与去重
        Map<String, Map<String, FundPoolExcelImportCheckItemDto>> targets = new LinkedHashMap<>();
        for (FundPoolExcelImportCheckItemDto item : checks) {
            // 后续重复行已单独禁选，不能再阻断原始首行
            if (duplicateRows.contains(item.getRowNo())) {
                continue;
            }
            if (item.getTargetPoolId() != null && item.getFundCode() != null && !item.getFundCode().isEmpty()) {
                targets.computeIfAbsent(item.getFundCode() + ":" + item.getTargetPoolId(), key -> new LinkedHashMap<>())
                        .putIfAbsent(item.getAdjustGroupKey(), item);
            }
        }
        // 2. 为所有冲突来源组生成包含 Excel 行号或清空来源的定位说明
        Map<String, List<String>> groupErrors = new HashMap<>();
        for (Map<String, FundPoolExcelImportCheckItemDto> sources : targets.values()) {
            if (sources.size() < 2) {
                continue;
            }
            FundPoolExcelImportCheckItemDto first = sources.values().iterator().next();
            String locations = sources.values().stream().limit(5).map(item -> item.getRowNo() == null
                    ? "清空出库项[" + item.getAdjustGroupKey() + "]" : "Excel 第 " + item.getRowNo() + " 行")
                    .collect(Collectors.joining("、"));
            if (sources.size() > 5) {
                locations += "等共 " + sources.size() + " 个来源组";
            }
            String reason = locations + "展开到相同基金[" + first.getFundCode() + "]和投资池["
                    + first.getTargetPoolId() + "]，不同来源不能合并";
            for (String group : sources.keySet()) {
                groupErrors.computeIfAbsent(group, key -> new ArrayList<>()).add(reason);
            }
        }
        // 3. 将冲突回写到相关来源组的全部主项和关系项
        for (FundPoolExcelImportCheckItemDto item : checks) {
            if (groupErrors.containsKey(item.getAdjustGroupKey())) {
                item.setCanAdjust(false);
                item.getFailReasons().addAll(groupErrors.get(item.getAdjustGroupKey()));
            }
        }
    }

    /**
     * 失败主项的联动互斥项禁止独立提交
     *
     * 执行顺序：
     * 1. 收集校验失败的手工和清空主项，阻断其同组联动、互斥项
     *
     * @param checks 需同步主项与关系项可提交状态的校验项
     */
    private void blockFailedSourceGroups(List<FundPoolExcelImportCheckItemDto> checks) {
        // 收集校验失败的手工和清空主项，阻断其同组联动、互斥项
        Set<String> failed = checks.stream().filter(item -> "manual".equals(item.getItemTag()) || "clear".equals(item.getItemTag()))
                .filter(item -> !item.isCanAdjust()).map(FundPoolExcelImportCheckItemDto::getAdjustGroupKey).collect(Collectors.toSet());
        for (FundPoolExcelImportCheckItemDto item : checks) {
            if (failed.contains(item.getAdjustGroupKey()) && item.isCanAdjust()) {
                item.setCanAdjust(false);
                item.getFailReasons().add("来源主项未通过校验，不提交该组联动或互斥项");
            }
        }
    }

    /**
     * 从客户端仅读取服务器已保存项的流程选择
     *
     * 执行顺序：
     * 1. 没有流程改选时直接结束，否则按来源组、来源行、目标池和项类型整理服务端结果
     * 2. 找到服务器原校验项，核对改选流程来自原候选后写回
     *
     * @param stored 服务器持久化的校验项及可选流程候选
     * @param requested 客户端流程选择，仅用于匹配已有候选
     */
    private void applySelectedFlows(List<FundPoolExcelImportCheckItemDto> stored,
                                   List<FundPoolExcelImportCheckItemDto> requested) {
        // 1. 仅在有改选时整理服务器校验项
        if (requested == null || requested.isEmpty()) {
            return;
        }
        Map<List<Object>, FundPoolExcelImportCheckItemDto> bySource = new HashMap<>();
        for (FundPoolExcelImportCheckItemDto item : stored) {
            bySource.putIfAbsent(Arrays.asList(item.getAdjustGroupKey(), item.getSourceItemId(),
                    item.getTargetPoolId(), item.getItemTag()), item);
        }
        // 2. 核对业务对象、调整方向和服务器候选流程
        for (FundPoolExcelImportCheckItemDto selection : requested) {
            if (selection == null) {
                throw new BizException("流程选择项不能为空");
            }
            // 通过来源组、来源明细和目标池定位服务器快照中的原始校验项
            FundPoolExcelImportCheckItemDto target = bySource.get(Arrays.asList(selection.getAdjustGroupKey(),
                    selection.getSourceItemId(), selection.getTargetPoolId(), selection.getItemTag()));
            if (target == null || !Objects.equals(target.getFundCode(), selection.getFundCode())
                    || !Objects.equals(target.getAdjustDirection(), selection.getAdjustDirection())) {
                throw new BizException("流程选择与服务器校验结果不一致，请重新校验");
            }
            if (!target.isCanAdjust() || (!"manual".equals(target.getItemTag()) && !"clear".equals(target.getItemTag()))) {
                continue;
            }
            // 仅接受服务器候选中已通过校验的流程，不采信客户端业务字段
            boolean allowed = target.getFlowOptions().stream().anyMatch(option -> option.isSelectable()
                    && Objects.equals(option.getFlowId(), selection.getSelectedFlowId())
                    && Objects.equals(option.getFlowKey(), selection.getSelectedFlowKey())
                    && Objects.equals(option.getFlowType(), selection.getSelectedFlowType()));
            if (!allowed) {
                throw new BizException("只能选择服务器校验通过的目标池审批流程");
            }
            target.setSelectedFlowId(selection.getSelectedFlowId());
            target.setSelectedFlowKey(selection.getSelectedFlowKey());
            target.setSelectedFlowType(selection.getSelectedFlowType());
        }
    }

    /**
     * 按所选来源组构造基金提交请求，沿用校验快照中的清空顺序
     *
     * 执行顺序：
     * 1. 集中读取批次明细和已选来源对应的主档
     * 2. 按来源组整理实际提交项
     * 3. 核对来源主项与原始明细，单独提交配套项时取原主项的默认流程，基金三字段使用原始行保存的值
     * 4. 核对实际目标池的导入权限并生成申请明细
     *
     * @param checks 已匹配流程并完成勾选过滤的服务器校验项
     * @param flowSources 通过校验的原始主项，用于提供配套项默认流程
     * @param rows 本次选择涉及的原始来源行
     * @param batch 包含锁定方向、操作人及调整说明的导入批次
     * @param req 本次提交的操作人和可编辑调整说明
     * @return 基金投资池调库提交列表
     */
    private List<FundPoolAdjustSubmitReq> buildSubmitRequests(List<FundPoolExcelImportCheckItemDto> checks,
            Map<String, FundPoolExcelImportCheckItemDto> flowSources, Map<Long, SysImpTmpDetlBo> rows,
                                                            SysImpTmpBo batch, FundPoolExcelImportReq req) {
        // 1. 集中读取来源明细及已选来源代码的主档
        List<String> sourceCodes = checks.stream().filter(FundPoolExcelImportCheckItemDto::isCanAdjust)
                .map(FundPoolExcelImportCheckItemDto::getSourceItemId).map(rows::get).filter(Objects::nonNull)
                .map(SysImpTmpDetlBo::getFld001).collect(Collectors.toList());
        Map<String, FundInfoBo> masters = AssetExcelCheckData.queryMasters(sourceCodes,
                fundPoolAdjustMapper::queryExcelMasterList, FundInfoBo::getFundCode);
        // 2. 按来源分组，保持清空组和导入组在快照中的顺序
        Map<String, List<FundPoolExcelImportCheckItemDto>> groups = new LinkedHashMap<>();
        for (FundPoolExcelImportCheckItemDto item : checks) {
            if (item.isCanAdjust()) {
                groups.computeIfAbsent(item.getAdjustGroupKey(), key -> new ArrayList<>()).add(item);
            }
        }
        // 提交身份用于一次性预加载 Excel 导入权限集合
        String userId = currentUserId(req, batch);
        // 预加载当前用户的 Excel 导入池权限集合
        Set<Long> excelAllowedPools = queryExcelImportablePoolIds(userId);
        List<FundPoolAdjustSubmitReq> requests = new ArrayList<>();
        // 3. 核对来源身份，并确定本组使用的审批流程
        for (List<FundPoolExcelImportCheckItemDto> group : groups.values()) {
            FundPoolExcelImportCheckItemDto selectedPrimary = group.stream().filter(item ->
                    "manual".equals(item.getItemTag()) || "clear".equals(item.getItemTag())).findFirst().orElse(null);
            FundPoolExcelImportCheckItemDto primary = selectedPrimary == null
                    ? flowSources.get(group.get(0).getAdjustGroupKey()) : selectedPrimary;
            if (primary == null || primary.getSelectedFlowId() == null) {
                throw new BizException("来源主项缺少可用流程，请重新校验");
            }
            // 复核来源主项目标池的 Excel 导入权限
            if (!hasExcelPermission(userId, primary.getTargetPoolId(), excelAllowedPools)) {
                throw new BizException("当前用户无权对投资池[" + primary.getTargetPoolId() + "]进行 Excel 导入");
            }
            FundPoolAdjustSubmitReq submit = new FundPoolAdjustSubmitReq();
            if (selectedPrimary == null) {
                // 默认流程来自原主项，实际申请只包含勾选的配套项
                FundPoolAdjustSubmitReq.AdjustItem source = new FundPoolAdjustSubmitReq.AdjustItem();
                source.setTargetPoolId(primary.getTargetPoolId());
                // 用基金调库方向复核来源主项所配置的审批流程
                source.setAdjustMode(toAdjustMode(primary.getAdjustDirection()));
                source.setAdjustGroupKey(primary.getAdjustGroupKey());
                source.setFlowId(primary.getSelectedFlowId());
                source.setFlowKey(primary.getSelectedFlowKey());
                source.setFlowType(primary.getSelectedFlowType());
                submit.setExcelSourcePrimary(source);
            }
            submit.setFundCode(primary.getFundCode());
            submit.setFundScore(primary.getFundScore());
            submit.setFundInvestmentType(primary.getFundInvestmentType());
            submit.setNeedRiskLeaderApproval(primary.getNeedRiskLeaderApproval());
            if (primary.getSourceItemId() != null) {
                SysImpTmpDetlBo row = rows.get(primary.getSourceItemId());
                FundInfoBo fund = row == null ? null : masters.get(row.getFld001());
                if (row == null || fund == null || !"1".equals(row.getChkRslt())
                        || !Objects.equals(fund.getFundCode(), primary.getFundCode())
                        || !Objects.equals(row.getFld009(), String.valueOf(primary.getTargetPoolId()))
                        || !Objects.equals(batch.getFld001(), primary.getAdjustDirection())) {
                    throw new BizException("服务器校验快照与来源导入行不一致，请重新校验");
                }
                // 三字段重新读取持久化来源行，绝不使用客户端值
                submit.setFundScore(parseScore(row.getFld005()));
                submit.setFundInvestmentType(row.getFld006());
                submit.setNeedRiskLeaderApproval(Integer.valueOf(row.getFld007()));
            }
            submit.setAdjustType(primary.getAdjustType());
            submit.setAdjusterId(userId);
            submit.setAdjusterName(req.getCurrentUserName() == null ? batch.getOpterName() : req.getCurrentUserName());
            submit.setAdjustReason(req.getAdjustReason() == null ? batch.getFld011() : req.getAdjustReason());
            submit.setAdjustAdvice(req.getAdjustAdvice() == null ? batch.getFld012() : req.getAdjustAdvice());
            List<FundPoolAdjustSubmitReq.AdjustItem> items = new ArrayList<>();
            for (FundPoolExcelImportCheckItemDto checked : group) {
                // 主项与清空项需逐项复核目标池 Excel 导入权限
                if (("manual".equals(checked.getItemTag()) || "clear".equals(checked.getItemTag()))
                        && !hasExcelPermission(userId, checked.getTargetPoolId(), excelAllowedPools)) {
                    throw new BizException("当前用户无权对投资池[" + checked.getTargetPoolId() + "]进行 Excel 导入");
                }
                FundPoolAdjustSubmitReq.AdjustItem item = new FundPoolAdjustSubmitReq.AdjustItem();
                item.setTargetPoolId(checked.getTargetPoolId());
                item.setTargetPoolName(checked.getPoolName());
                item.setPoolType(checked.getPoolType());
                // 进入基金提交链路时转换为现有枚举方向
                item.setAdjustMode(toAdjustMode(checked.getAdjustDirection()));
                item.setItemTag("clear".equals(checked.getItemTag()) ? "manual" : checked.getItemTag());
                item.setAdjustGroupKey(checked.getAdjustGroupKey());
                item.setFlowId(primary.getSelectedFlowId());
                item.setFlowKey(primary.getSelectedFlowKey());
                item.setFlowType(primary.getSelectedFlowType());
                item.setAdjustmentNote(checked.getAdjustmentNote());
                items.add(item);
            }
            submit.setItems(items);
            requests.add(submit);
        }
        return requests;
    }

    /**
     * 一次性查询当前用户具有 Excel 导入权限的投资池集合
     *
     * 执行顺序：
     * 1. 管理员直接返回空集合并由判断方法放行
     * 2. 解析当前用户 ID，查询用户角色和 Excel 导入权限配置并归集池 ID
     *
     * @param userId 当前操作人 ID
     * @return 具有 Excel 导入权限的投资池 ID 集合
     */
    private Set<Long> queryExcelImportablePoolIds(String userId) {
        if (AdminUserIdUtil.isAdminUser(userId)) {
            return Collections.emptySet();
        }
        Long id;
        try {
            id = Long.valueOf(userId);
        } catch (NumberFormatException ex) {
            throw new BizException("当前用户 ID 不合法");
        }
        Set<Long> roles = new HashSet<>(investmentPoolMapper.queryUserRoleIdList(id));
        Set<Long> allowed = new HashSet<>();
        for (PoolPermissionBo permission : investmentPoolMapper.queryPermissionListByType(PermissionType.EXCEL_IMPORTABLE.getCode())) {
            if (permission.getPoolId() != null && permission.getHandlerId() != null
                    && ((HandlerType.USER.getCode().equals(permission.getHandlerType()) && id.equals(permission.getHandlerId()))
                    || (HandlerType.ROLE.getCode().equals(permission.getHandlerType()) && roles.contains(permission.getHandlerId())))) {
                allowed.add(permission.getPoolId());
            }
        }
        return allowed;
    }

    /**
     * 判断当前用户是否具备指定目标池的 Excel 导入权限
     *
     * 执行顺序：
     * 1. 管理员直接放行，非管理员检查预加载的导入权限集合
     *
     * @param userId 当前操作人 ID
     * @param poolId 目标投资池 ID
     * @param excelAllowedPools 预加载的导入权限池集合
     * @return true=具备目标池 Excel 导入权限，false=不具备目标池 Excel 导入权限
     */
    private boolean hasExcelPermission(String userId, Long poolId, Set<Long> excelAllowedPools) {
        return AdminUserIdUtil.isAdminUser(userId) || (poolId != null && excelAllowedPools.contains(poolId));
    }

    /**
     * 校验文件、方向及已选清空参数
     *
     * 执行顺序：
     * 1. 校验调整方向、当前用户，以及调整原因和建议长度
     * 2. 校验上传文件非空且不超过 5 MB
     * 3. 选了先清空目标池时，要求本次方向为调入，并检查清空评分、投资类型和风管领导审批选项
     *
     * @param req 上传方向、当前操作人及统一清空参数
     * @param file 待检查大小及空内容的上传文件
     */
    private void validateUpload(FundPoolExcelImportReq req, MultipartFile file) {
        // 1. 校验调整方向、当前用户，以及调整原因和建议长度
        if (req == null || (!"in".equals(req.getDirection()) && !"out".equals(req.getDirection()))) {
            throw new BizException("调整方向必须为 in 或 out");
        }
        if (req.getCurrentUserId() == null || req.getCurrentUserId().trim().isEmpty()) {
            throw new BizException("当前用户 ID 不能为空");
        }
        // 控制原因建议输入长度，避免超出单笔业务约束
        validateReasonAdvice(req);
        // 2. 校验上传文件非空且不超过 5 MB
        if (file == null || file.isEmpty()) {
            throw new BizException("上传文件不能为空");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new BizException("文件大小不能超过 20MB");
        }
        // 3. 选了先清空目标池时，要求本次方向为调入，并检查清空评分、投资类型和风管领导审批选项
        if ("out".equals(req.getDirection()) && Boolean.TRUE.equals(req.getClearTarget())) {
            throw new BizException("首先清空目标池仅支持调入");
        }
        if (Boolean.TRUE.equals(req.getClearTarget())) {
            // 校验统一清空评分可无损保存
            parseScore(req.getClearFundScore() == null ? null : req.getClearFundScore().toPlainString());
            if (!FundInvestmentType.isValid(req.getClearFundInvestmentType())) {
                throw new BizException("清空出库项基金投资类型不能为空且必须为合法 code");
            }
            if (req.getClearNeedRiskLeaderApproval() == null
                    || (req.getClearNeedRiskLeaderApproval() != 0 && req.getClearNeedRiskLeaderApproval() != 1)) {
                throw new BizException("清空出库项风管领导审批必须为 0 或 1");
            }
        }
    }

    /**
     * 解析评分并阻止超出数据库精度导致静默取整
     *
     * 执行顺序：
     * 1. 检查基金评分不能为空
     *
     * @param text Excel 行或统一清空参数中的原始评分文本
     * @return 计算后的数值
     */
    static BigDecimal parseScore(String text) {
        if (text == null || text.trim().isEmpty()) {
            throw new BizException("基金评分不能为空");
        }
        try {
            BigDecimal score = new BigDecimal(text);
            BigDecimal normalized = score.stripTrailingZeros();
            if (normalized.scale() > 4 || normalized.precision() - normalized.scale() > 6) {
                throw new BizException("基金评分最多六位整数、四位小数");
            }
            return score;
        } catch (NumberFormatException ex) {
            throw new BizException("基金评分必须为合法数字");
        }
    }

    /**
     * 构造上传时固定的业务选项
     *
     * 执行顺序：
     * 1. 记录是否清空目标池和是否允许联动互斥
     * 2. 保留清空时所用基金评分、投资品种和风险负责人审批选项
     *
     * @param req 包含清空开关、关系开关及清空三字段的上传请求
     * @return 选项映射
     */
    private Map<String, Object> reqOptions(FundPoolExcelImportReq req) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("clearTarget", Boolean.TRUE.equals(req.getClearTarget()));
        options.put("allowLinkMutex", Boolean.TRUE.equals(req.getAllowLinkMutex()));
        options.put("clearFundScore", req.getClearFundScore());
        options.put("clearFundInvestmentType", req.getClearFundInvestmentType());
        options.put("clearNeedRiskLeaderApproval", req.getClearNeedRiskLeaderApproval());
        return options;
    }

    /**
     * 查询或锁定有效基金批次
     *
     * 执行顺序：
     * 1. 检查导入批次号不能为空
     * 2. 基金导入批次不存在或已取消时终止处理
     * 3. 查询批次
     *
     * @param req 包含基金导入批次号的请求
     * @param lock 是否取得批次行锁，校验、提交和取消均需加锁
     * @return Excel 导入批次
     */
    private SysImpTmpBo requireBatch(FundPoolExcelImportReq req, boolean lock) {
        if (req == null || req.getImpId() == null || req.getImpId().trim().isEmpty()) {
            throw new BizException("导入批次号不能为空");
        }
        if (lock && fundPoolExcelImportMapper.queryBatchIdForUpdate(req.getImpId()) == null) {
            throw new BizException("基金导入批次不存在或已取消");
        }
        SysImpTmpBo batch = fundPoolExcelImportMapper.queryBatchByImpId(req.getImpId());
        if (batch == null || !BIZ_TYPE.equals(batch.getBizType())) {
            throw new BizException("基金导入批次不存在或已取消");
        }
        return batch;
    }

    /**
     * 已提交批次禁止修改和取消
     *
     * 执行顺序：
     * 1. 该批次已提交时终止处理
     *
     * @param batch 需要确认尚未提交的导入批次
     */
    private void requireUnsubmitted(SysImpTmpBo batch) {
        if ("1".equals(batch.getSaveRslt())) {
            throw new BizException("该批次已提交，请勿重复操作");
        }
    }

    /**
     * 确定本次实时权限复核的用户身份
     *
     * 执行顺序：
     * 1. 检查当前用户 ID 不能为空
     *
     * @param req 本次请求提供的操作人
     * @param batch 保存上传操作人的导入批次
     * @return 用户 ID
     */
    private String currentUserId(FundPoolExcelImportReq req, SysImpTmpBo batch) {
        String id = req.getCurrentUserId() == null ? batch.getOpterId() : req.getCurrentUserId().trim();
        if (id == null || id.isEmpty()) {
            throw new BizException("当前用户 ID 不能为空");
        }
        return id;
    }

    /**
     * 映射批次、上传参数和服务器快照
     *
     * 执行顺序：
     * 1. 还原上传时固定参数
     * 2. 分页格式只读取校验摘要，旧格式读取整批结果，已提交时另补充调库记录
     *
     * @param batch 包含业务参数和校验、提交快照的持久化批次
     * @return 基金 Excel 导入结果
     */
    private FundPoolExcelImportDto toTaskDto(SysImpTmpBo batch) {
        FundPoolExcelImportDto dto = new FundPoolExcelImportDto();
        dto.setImpId(batch.getImpId());
        dto.setBizType(batch.getBizType());
        dto.setFileName(batch.getFileName());
        dto.setImpTime(batch.getImpTime());
        dto.setBizMode(batch.getFld001());
        dto.setReason(batch.getFld011());
        dto.setAdvice(batch.getFld012());
        int totalCount = batch.getTotalCount() == null ? 0 : batch.getTotalCount();
        int passCount = batch.getPassCount() == null ? 0 : batch.getPassCount();
        int failCount = batch.getFailCount() == null ? 0 : batch.getFailCount();
        dto.setTotalCount(totalCount);
        dto.setPassCount(passCount);
        dto.setFailCount(failCount);
        dto.setPendingCount(Math.max(0, totalCount - passCount - failCount));
        dto.setChkRslt(batch.getChkRslt());
        dto.setChkDscr(batch.getChkDscr());
        dto.setSaveRslt(batch.getSaveRslt());
        dto.setSaveDscr(batch.getSaveDscr());
        dto.setOptionJson(batch.getOptionJson());
        // 1. 还原上传时固定参数
        JsonNode options = readJson(batch.getOptionJson());
        dto.setAllowLinkMutex(options.path("allowLinkMutex").asBoolean());
        if (!options.path("clearFundScore").isNull() && options.has("clearFundScore")) {
            dto.setClearFundScore(options.get("clearFundScore").decimalValue());
        }
        dto.setClearFundInvestmentType(options.path("clearFundInvestmentType").isNull() ? null
                : options.path("clearFundInvestmentType").asText());
        dto.setClearNeedRiskLeaderApproval(options.path("clearNeedRiskLeaderApproval").isNull() ? null
                : options.path("clearNeedRiskLeaderApproval").intValue());
        dto.setCheckDone(batch.getResultJson() != null && !"0".equals(batch.getChkRslt()));
        // 2. 分页格式回填版本和统计，旧格式回填完整校验结果
        SnapshotSummary summary = ExcelImportCheckSnapshotService.readSummary(objectMapper, batch);
        if (summary == null) {
            // 解析旧格式批次 JSON 中保存的校验结果明细
            List<FundPoolExcelImportCheckItemDto> checks = readChecks(batch.getResultJson());
            dto.setCheckItems(checks);
            int passed = (int) checks.stream().filter(FundPoolExcelImportCheckItemDto::isCanAdjust).count();
            dto.setCheckPassCount(passed);
            dto.setCheckFailCount(checks.size() - passed);
            dto.setHasAdjustTips(checks.stream().anyMatch(item ->
                    item.isCanAdjust() && (!item.getWarnings().isEmpty() || !item.getFailReasons().isEmpty())));
        } else {
            dto.setCheckVersion(summary.getCheckVersion());
            dto.setCheckPassCount(summary.getCheckPassCount());
            dto.setCheckPrimaryCount(summary.getCheckPrimaryCount());
            dto.setCheckFailCount(summary.getCheckFailCount());
            dto.setMissingFlowIds(summary.getMissingFlowIds());
            dto.setHasAdjustTips(summary.isHasAdjustTips());
        }
        if ("1".equals(batch.getSaveRslt())) {
            // 还原已提交批次的基金日志和审批批次号
            JsonNode snapshot = readJson(batch.getResultJson());
            dto.setLogIds(objectMapper.convertValue(snapshot.get("logIds"), new TypeReference<List<Long>>() { }));
            dto.setAdjustBatchNoList(objectMapper.convertValue(snapshot.get("adjustBatchNoList"), new TypeReference<List<String>>() { }));
        }
        return dto;
    }

    /**
     * 映射原始三字段及行级状态
     *
     * 执行顺序：
     * 1. 读取 Excel 临时行的基金和目标池字段
     * 2. 带上基金评分、投资品种、风险负责人审批选项及校验保存状态
     *
     * @param row 包含原始七列及行级校验、保存状态的明细
     * @return 基金 Excel 导入明细
     */
    private FundPoolExcelImportItemDto toItemDto(SysImpTmpDetlBo row) {
        FundPoolExcelImportItemDto dto = new FundPoolExcelImportItemDto();
        dto.setId(row.getId());
        dto.setRowNo(row.getRowNo());
        dto.setFundCode(row.getFld001());
        dto.setFundName(row.getFld002());
        dto.setParentPoolName(row.getFld003());
        dto.setChildPoolName(row.getFld004());
        dto.setFundScoreRaw(row.getFld005());
        dto.setFundInvestmentTypeRaw(row.getFld006());
        dto.setNeedRiskLeaderApprovalRaw(row.getFld007());
        dto.setTargetPoolId(row.getFld009() == null ? null : Long.valueOf(row.getFld009()));
        dto.setPoolType(row.getFld010());
        dto.setChkRslt(row.getChkRslt());
        dto.setChkDscr(row.getChkDscr());
        dto.setSaveRslt(row.getSaveRslt());
        dto.setSaveDscr(row.getSaveDscr());
        dto.setRefId(row.getRefId());
        return dto;
    }

    /**
     * 严格解析服务器 JSON，损坏数据不得静默忽略
     *
     * 执行顺序：
     * 1. 先检查快照文本是否缺失，再解析 JSON，读取异常时提示快照损坏
     *
     * @param json 必须存在且格式有效的服务器参数或快照 JSON
     * @return 解析后的 JSON 节点
     */
    private JsonNode readJson(String json) {
        try {
            if (json == null) {
                throw new BizException("基金导入批次 JSON 数据缺失");
            }
            return objectMapper.readTree(json);
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BizException("基金导入批次 JSON 数据损坏");
        }
    }

    /**
     * 无校验快照表示尚未校验，其余 JSON 必须有效
     *
     * 执行顺序：
     * 1. 严格读取服务器保存的校验项
     * 2. 基金导入校验快照缺少有效校验项时终止处理
     * 3. 根据参数定义类型将字符串值转换为 Java 对应类型
     *
     * @param json 持久化校验快照 JSON，未校验时为空
     * @return 基金池 Excel 导入校验明细
     */
    private List<FundPoolExcelImportCheckItemDto> readChecks(String json) {
        if (json == null) {
            return new ArrayList<>();
        }
        // 严格读取服务器保存的校验项
        JsonNode snapshot = readJson(json);
        if (!snapshot.has("checkItems") || !snapshot.get("checkItems").isArray()) {
            throw new BizException("基金导入校验快照缺少有效校验项，请重新校验");
        }
        try {
            return objectMapper.convertValue(snapshot.get("checkItems"), new TypeReference<List<FundPoolExcelImportCheckItemDto>>() { });
        } catch (IllegalArgumentException ex) {
            throw new BizException("基金导入校验快照格式错误，请重新校验");
        }
    }

    /**
     * 序列化参数或快照，失败时回滚
     *
     * 执行顺序：
     * 1. 把参数或快照转换成 JSON 字符串，转换失败时抛出业务异常
     *
     * @param value 需要保存到导入批次的参数或结果快照
     * @return JSON
     */
    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new BizException("保存基金导入快照失败");
        }
    }

    /**
     * 调整原因和建议各允许最多 1000 字，使用已有 TEXT 业务槽
     *
     * 执行顺序：
     * 1. 调整原因和建议各允许最多 1000 字，使用已有 TEXT 业务槽，条件不满足时终止处理
     *
     * @param req 包含调整原因和建议的上传或提交请求
     */
    private void validateReasonAdvice(FundPoolExcelImportReq req) {
        if (req != null && ((req.getAdjustReason() != null && req.getAdjustReason().length() > 1000)
                || (req.getAdjustAdvice() != null && req.getAdjustAdvice().length() > 1000))) {
            throw new BizException("调整原因和调整建议各不能超过 1000 字");
        }
    }

    /**
     * 将导入 API 方向转换为基金调库使用的枚举 code
     *
     * 执行顺序：
     * 1. 将 in 和 out 分别映射为基金调库的调入与调出编码，其他值报错
     *
     * @param direction 导入 API 调整方向，in 或 out
     * @return 调整方向
     */
    private String toAdjustMode(String direction) {
        if ("in".equals(direction)) {
            return AdjustMode.IN.getCode();
        }
        if ("out".equals(direction)) {
            return AdjustMode.OUT.getCode();
        }
        throw new BizException("基金导入校验快照调整方向不合法");
    }

    /**
     * 将基金调库枚举 code 转换为导入 API 的方向值
     *
     * 执行顺序：
     * 1. 将基金调库的调入与调出编码转为 in 和 out，未知编码报错
     *
     * @param adjustMode 基金调库使用的 AdjustMode 枚举 code
     * @return 调库方向
     */
    private String toAdjustDirection(String adjustMode) {
        if (AdjustMode.IN.getCode().equals(adjustMode)) {
            return "in";
        }
        if (AdjustMode.OUT.getCode().equals(adjustMode)) {
            return "out";
        }
        throw new BizException("基金调库校验返回的调整方向不合法");
    }
}
