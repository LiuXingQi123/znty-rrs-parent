package com.znty.rrs.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.entity.bo.SysImpTmpBo;
import com.znty.rrs.entity.bo.SysImpTmpChkDetlBo;
import com.znty.rrs.entity.bo.SysImpTmpDetlBo;
import com.znty.rrs.entity.excelimport.ExcelImportCheckReq;
import com.znty.rrs.entity.fundpooladjust.FundAdjustCheckDto;
import com.znty.rrs.entity.stockpooladjust.StockAdjustCheckDto;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportCheckItemDto;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportCheckPage;
import com.znty.rrs.entity.securitypoolexcelimport.SecurityPoolExcelImportReq;
import com.znty.rrs.entity.crmwpoolexcelimport.CrmwPoolExcelImportCheckItemDto;
import com.znty.rrs.entity.crmwpoolexcelimport.CrmwPoolExcelImportReq;
import com.znty.rrs.entity.fundpoolexcelimport.FundPoolExcelImportCheckItemDto;
import com.znty.rrs.entity.fundpoolexcelimport.FundPoolExcelImportReq;
import com.znty.rrs.entity.stockpoolexcelimport.StockPoolExcelImportCheckItemDto;
import com.znty.rrs.entity.stockpoolexcelimport.StockPoolExcelImportReq;
import com.znty.rrs.mapper.ExcelImportCheckSnapshotMapper;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.annotation.Resource;
import lombok.Data;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

/**
 * 保存证券、CRMW、基金和股票 Excel 导入的调库校验结果
 *
 * 各类导入服务在原有校验和提交事务中调用本类，分页和提交均读取当前批次的校验版本
 * {@link ExcelImportCheckSnapshotMapper} 按批次、版本和校验项主键范围读写结果明细
 */
@Service
public class ExcelImportCheckSnapshotService {

    /** 每次批量写入的最大条数（单行含大字段时控制在 1000 条以内） */
    private static final int WRITE_BATCH_SIZE = 1000;

    /** 按主键 IN 分片查询或标记的最大条数 */
    private static final int QUERY_BATCH_SIZE = 2000;

    /** 校验版本按北京时间生成 */
    private static final ZoneId CHECK_VERSION_ZONE = ZoneId.of("Asia/Shanghai");

    /** 生成和读取 17 位年月日时分秒毫秒版本号 */
    private static final DateTimeFormatter CHECK_VERSION_FORMATTER = new DateTimeFormatterBuilder()
            .appendPattern("uuuuMMddHHmmss")
            .appendValue(ChronoField.MILLI_OF_SECOND, 3)
            .toFormatter(Locale.ROOT);

    /** 导入校验明细的批量读写组件 */
    @Resource
    private ExcelImportCheckSnapshotMapper excelImportCheckSnapshotMapper;

    /** 用于读写校验结果和批次摘要的 JSON 转换器 */
    @Resource
    private ObjectMapper objectMapper;

    /**
     * 保存新一轮证券校验快照
     *
     * 调用方持有批次锁，并在同一事务内保存批次摘要
     *
     * 执行顺序：
     * 1. 读取上一轮摘要并生成新版本，按原顺序整理证券或主体校验项，手工及未标记类型的项为流程主项
     * 2. 保存每项完整结果，标记需要补选流程的主项，并统计通过、失败和可调整主项数量
     * 3. 为配套项记录同一来源可调整主项的展示序号
     * 4. 建立状态索引并分批写入本轮结果，清理上一轮结果并返回批次摘要
     *
     * @param batch 导入批次
     * @param checks 按原展示顺序排列的校验结果
     * @return 批次摘要 JSON
     */
    public String replaceSecuritySnapshot(SysImpTmpBo batch, List<SecurityPoolExcelImportCheckItemDto> checks) {
        // 1. 读取上一轮版本，生成新版本并按原展示顺序整理结果
        SnapshotSummary previous = readSummary(objectMapper, batch);
        SnapshotSummary summary = new SnapshotSummary();
        // 防止同一批次重复使用上一轮的校验版本
        summary.setCheckVersion(nextCheckVersion(previous));
        List<SysImpTmpChkDetlBo> items = new ArrayList<>(checks.size());
        Map<Long, Integer> primarySortNos = new HashMap<>();
        for (SecurityPoolExcelImportCheckItemDto check : checks) {
            SysImpTmpChkDetlBo item = new SysImpTmpChkDetlBo();
            item.setImpTmpId(batch.getId());
            item.setCheckVersion(summary.getCheckVersion());
            item.setSortNo(items.size() + 1);
            item.setSourceItemId(check.getSourceItemId());
            item.setSourceRowNo(check.getSourceRowNo());
            item.setAdjustGroupKey(check.getAdjustGroupKey());
            item.setObjectCode(check.getSecurityCode());
            item.setObjectName(check.getSecurityShortName());
            item.setTargetPoolId(check.getTargetPoolId());
            item.setAdjustMode(check.getAdjustMode());
            String tag = Objects.toString(check.getItemTag(), "");
            item.setItemTag(tag);
            item.setFlowPrimary(tag.isEmpty() || "manual".equals(tag));
            if (!item.isFlowPrimary()) {
                primarySortNos.put(item.getSourceItemId(), 0);
            }
            item.setCanAdjust(check.isCanAdjust());
            List<String> reasons = check.getFailReasons();
            boolean hasReasons = reasons != null && !reasons.isEmpty();
            item.setAdjustTips(hasReasons);
            String description = hasReasons ? String.valueOf(reasons.get(0)) : Objects.toString(check.getAdjustNote(), "");
            item.setChkDscr(description);
            // 2. 保存完整校验结果，供分页展示和提交复核
            item.setSnapshotJson(writeJson(objectMapper.valueToTree(check)));
            if (item.isCanAdjust() && item.isFlowPrimary()
                    && (check.getSelectedFlowKey() == null || check.getSelectedFlowKey().isEmpty())) {
                List<SecurityPoolExcelImportCheckItemDto.FlowOptionDto> options = check.getFlowOptions();
                item.setFlowPending(options == null || options.stream().noneMatch(SecurityPoolExcelImportCheckItemDto.FlowOptionDto::isSelectable));
            }
            // 累计整批通过、失败、可调整主项和调整提示
            addToSummary(summary, item, hasReasons);
            items.add(item);
        }
        // 3. 配套项记录同一来源的可用主项序号，确认和提交时直接按主键补查
        if (!primarySortNos.isEmpty()) {
            for (SysImpTmpChkDetlBo item : items) {
                if (item.isFlowPrimary() && item.isCanAdjust()) {
                    primarySortNos.replace(item.getSourceItemId(), item.getSortNo());
                }
            }
            for (SysImpTmpChkDetlBo item : items) {
                if (!item.isFlowPrimary()) {
                    item.setMemo(primarySortNos.get(item.getSourceItemId()).toString());
                }
            }
        }
        // 4. 记录证券和主体各状态的展示位置，写入明细时补上实际主键
        summary.setSecurityPageIndex(SecurityCheckPageIndex.build(items));
        return storeSnapshot(batch, previous, summary, items);
    }

    /**
     * 保存新一轮CRMW校验快照
     *
     * 调用方持有批次锁，并在同一事务内保存批次摘要
     *
     * 执行顺序：
     * 1. 读取上一轮摘要并生成新版本，按原顺序整理 CRMW 校验项，筛选使用标的证券，凭证信息保留在快照中
     * 2. 保存每项完整结果，标记需要补选流程的主项，并统计通过、失败和可调整主项数量
     * 3. 分批写入本轮结果，清理上一轮结果并返回批次摘要
     *
     * @param batch 导入批次
     * @param checks 按原展示顺序排列的校验结果
     * @return 批次摘要 JSON
     */
    public String replaceCrmwSnapshot(SysImpTmpBo batch, List<CrmwPoolExcelImportCheckItemDto> checks) {
        // 1. 读取上一轮版本，生成新版本并按原展示顺序整理结果
        SnapshotSummary previous = readSummary(objectMapper, batch);
        SnapshotSummary summary = new SnapshotSummary();
        // 防止同一批次重复使用上一轮的校验版本
        summary.setCheckVersion(nextCheckVersion(previous));
        List<SysImpTmpChkDetlBo> items = new ArrayList<>(checks.size());
        Map<Long, Integer> primarySortNos = new HashMap<>();
        for (CrmwPoolExcelImportCheckItemDto check : checks) {
            SysImpTmpChkDetlBo item = new SysImpTmpChkDetlBo();
            item.setImpTmpId(batch.getId());
            item.setCheckVersion(summary.getCheckVersion());
            item.setSortNo(items.size() + 1);
            item.setSourceItemId(check.getSourceItemId());
            item.setSourceRowNo(check.getSourceRowNo());
            item.setAdjustGroupKey(check.getAdjustGroupKey());
            item.setObjectCode(check.getSecurityCode());
            item.setObjectName(check.getSecurityShortName());
            item.setTargetPoolId(check.getTargetPoolId());
            item.setAdjustMode(check.getAdjustMode());
            String tag = Objects.toString(check.getItemTag(), "");
            item.setItemTag(tag);
            item.setFlowPrimary(tag.isEmpty() || "manual".equals(tag));
            if (!item.isFlowPrimary()) {
                primarySortNos.put(item.getSourceItemId(), 0);
            }
            item.setCanAdjust(check.isCanAdjust());
            List<String> reasons = check.getFailReasons();
            boolean hasReasons = reasons != null && !reasons.isEmpty();
            item.setAdjustTips(hasReasons);
            String description = hasReasons ? String.valueOf(reasons.get(0)) : Objects.toString(check.getAdjustNote(), "");
            item.setChkDscr(description);
            // 2. 保存完整校验结果，供分页展示和提交复核
            item.setSnapshotJson(writeJson(objectMapper.valueToTree(check)));
            if (item.isCanAdjust() && item.isFlowPrimary()
                    && (check.getSelectedFlowKey() == null || check.getSelectedFlowKey().isEmpty())) {
                List<CrmwPoolExcelImportCheckItemDto.FlowOptionDto> options = check.getFlowOptions();
                item.setFlowPending(options == null || options.stream().noneMatch(CrmwPoolExcelImportCheckItemDto.FlowOptionDto::isSelectable));
            }
            // 累计整批通过、失败、可调整主项和调整提示
            addToSummary(summary, item, hasReasons);
            items.add(item);
        }
        // 3. 配套项记录同一来源的可用主项序号，确认和提交时直接按主键补查
        if (!primarySortNos.isEmpty()) {
            for (SysImpTmpChkDetlBo item : items) {
                if (item.isFlowPrimary() && item.isCanAdjust()) {
                    primarySortNos.replace(item.getSourceItemId(), item.getSortNo());
                }
            }
            for (SysImpTmpChkDetlBo item : items) {
                if (!item.isFlowPrimary()) {
                    item.setMemo(primarySortNos.get(item.getSourceItemId()).toString());
                }
            }
        }
        // 4. 记录 CRMW 各状态的展示位置，写入明细时补上实际主键
        summary.setSecurityPageIndex(SecurityCheckPageIndex.build(items));
        return storeSnapshot(batch, previous, summary, items);
    }

    /**
     * 保存新一轮基金校验快照
     *
     * 调用方持有批次锁，并在同一事务内保存批次摘要
     *
     * 执行顺序：
     * 1. 读取上一轮摘要并生成新版本，按原顺序整理基金校验项，清空项也按流程主项处理
     * 2. 保存每项完整结果，标记需要补选流程的主项，并统计通过、失败和可调整主项数量
     * 3. 分批写入本轮结果，清理上一轮结果并返回批次摘要
     *
     * @param batch 导入批次
     * @param checks 按原展示顺序排列的校验结果
     * @return 批次摘要 JSON
     */
    public String replaceFundSnapshot(SysImpTmpBo batch, List<FundPoolExcelImportCheckItemDto> checks) {
        // 1. 读取上一轮版本，生成新版本并按原展示顺序整理结果
        SnapshotSummary previous = readSummary(objectMapper, batch);
        SnapshotSummary summary = new SnapshotSummary();
        // 防止同一批次重复使用上一轮的校验版本
        summary.setCheckVersion(nextCheckVersion(previous));
        List<SysImpTmpChkDetlBo> items = new ArrayList<>(checks.size());
        Map<String, Integer> primarySortNos = new HashMap<>();
        for (FundPoolExcelImportCheckItemDto check : checks) {
            SysImpTmpChkDetlBo item = new SysImpTmpChkDetlBo();
            item.setImpTmpId(batch.getId());
            item.setCheckVersion(summary.getCheckVersion());
            item.setSortNo(items.size() + 1);
            item.setSourceItemId(check.getSourceItemId());
            item.setSourceRowNo(check.getRowNo());
            item.setAdjustGroupKey(check.getAdjustGroupKey());
            item.setObjectCode(check.getFundCode());
            item.setObjectName(check.getFundShortName());
            item.setTargetPoolId(check.getTargetPoolId());
            item.setAdjustMode(check.getAdjustDirection());
            String tag = Objects.toString(check.getItemTag(), "");
            item.setItemTag(tag);
            item.setFlowPrimary(tag.isEmpty() || "manual".equals(tag) || "clear".equals(tag));
            if (!item.isFlowPrimary() && item.getAdjustGroupKey() != null) {
                primarySortNos.put(item.getAdjustGroupKey(), 0);
            }
            item.setCanAdjust(check.isCanAdjust());
            List<String> reasons = check.getFailReasons();
            boolean hasReasons = reasons != null && !reasons.isEmpty();
            boolean hasTips = hasReasons || (check.getWarnings() != null && !check.getWarnings().isEmpty());
            item.setAdjustTips(hasTips);
            String description = hasReasons ? String.valueOf(reasons.get(0)) : Objects.toString(check.getAdjustmentNote(), "");
            item.setChkDscr(description);
            // 2. 保存完整校验结果，供分页展示和提交复核
            item.setSnapshotJson(writeJson(objectMapper.valueToTree(check)));
            if (item.isCanAdjust() && item.isFlowPrimary()
                    && (check.getSelectedFlowKey() == null || check.getSelectedFlowKey().isEmpty())) {
                List<FundAdjustCheckDto.FlowOption> options = check.getFlowOptions();
                item.setFlowPending(options == null || options.stream().noneMatch(FundAdjustCheckDto.FlowOption::isSelectable));
            }
            // 累计整批通过、失败、可调整主项和调整提示
            addToSummary(summary, item, hasTips);
            items.add(item);
        }
        // 3. 配套项记录同组可调整主项的序号，提交时按主键补查默认流程
        if (!primarySortNos.isEmpty()) {
            for (SysImpTmpChkDetlBo item : items) {
                if (item.isFlowPrimary() && item.isCanAdjust() && item.getAdjustGroupKey() != null) {
                    primarySortNos.replace(item.getAdjustGroupKey(), item.getSortNo());
                }
            }
            for (SysImpTmpChkDetlBo item : items) {
                if (!item.isFlowPrimary() && item.getAdjustGroupKey() != null) {
                    item.setMemo(primarySortNos.get(item.getAdjustGroupKey()).toString());
                }
            }
        }
        // 4. 记录基金各状态的展示位置，写入明细时补上实际主键
        summary.setSecurityPageIndex(SecurityCheckPageIndex.build(items));
        return storeSnapshot(batch, previous, summary, items);
    }

    /**
     * 保存新一轮股票校验快照
     *
     * 调用方持有批次锁，并在同一事务内保存批次摘要
     *
     * 执行顺序：
     * 1. 读取上一轮摘要并生成新版本，按原顺序整理股票校验项，清空项也按流程主项处理
     * 2. 保存每项完整结果，标记需要补选流程的主项，并统计通过、失败和可调整主项数量
     * 3. 为配套项记录同组可调整主项的展示序号
     * 4. 建立状态索引并分批写入本轮结果，清理上一轮结果并返回批次摘要
     *
     * @param batch 导入批次
     * @param checks 按原展示顺序排列的校验结果
     * @return 批次摘要 JSON
     */
    public String replaceStockSnapshot(SysImpTmpBo batch, List<StockPoolExcelImportCheckItemDto> checks) {
        // 1. 读取上一轮版本，生成新版本并按原展示顺序整理结果
        SnapshotSummary previous = readSummary(objectMapper, batch);
        SnapshotSummary summary = new SnapshotSummary();
        // 防止同一批次重复使用上一轮的校验版本
        summary.setCheckVersion(nextCheckVersion(previous));
        List<SysImpTmpChkDetlBo> items = new ArrayList<>(checks.size());
        Map<String, Integer> primarySortNos = new HashMap<>();
        for (StockPoolExcelImportCheckItemDto check : checks) {
            SysImpTmpChkDetlBo item = new SysImpTmpChkDetlBo();
            item.setImpTmpId(batch.getId());
            item.setCheckVersion(summary.getCheckVersion());
            item.setSortNo(items.size() + 1);
            item.setSourceItemId(check.getSourceItemId());
            item.setSourceRowNo(check.getRowNo());
            item.setAdjustGroupKey(check.getAdjustGroupKey());
            item.setObjectCode(check.getStockCode());
            item.setObjectName(check.getStockShortName());
            item.setTargetPoolId(check.getTargetPoolId());
            item.setAdjustMode(check.getAdjustDirection());
            String tag = Objects.toString(check.getItemTag(), "");
            item.setItemTag(tag);
            item.setFlowPrimary(tag.isEmpty() || "manual".equals(tag) || "clear".equals(tag));
            if (!item.isFlowPrimary() && item.getAdjustGroupKey() != null) {
                primarySortNos.put(item.getAdjustGroupKey(), 0);
            }
            item.setCanAdjust(check.isCanAdjust());
            List<String> reasons = check.getFailReasons();
            boolean hasReasons = reasons != null && !reasons.isEmpty();
            boolean hasTips = hasReasons || (check.getWarnings() != null && !check.getWarnings().isEmpty());
            item.setAdjustTips(hasTips);
            String description = hasReasons ? String.valueOf(reasons.get(0)) : Objects.toString(check.getAdjustmentNote(), "");
            item.setChkDscr(description);
            // 2. 保存完整校验结果，供分页展示和提交复核
            item.setSnapshotJson(writeJson(objectMapper.valueToTree(check)));
            if (item.isCanAdjust() && item.isFlowPrimary()
                    && (check.getSelectedFlowKey() == null || check.getSelectedFlowKey().isEmpty())) {
                List<StockAdjustCheckDto.FlowOption> options = check.getFlowOptions();
                item.setFlowPending(options == null || options.stream().noneMatch(StockAdjustCheckDto.FlowOption::isSelectable));
            }
            // 累计整批通过、失败、可调整主项和调整提示
            addToSummary(summary, item, hasTips);
            items.add(item);
        }
        // 3. 配套项记录同组可调整主项的序号，提交时按主键补查默认流程
        if (!primarySortNos.isEmpty()) {
            for (SysImpTmpChkDetlBo item : items) {
                if (item.isFlowPrimary() && item.isCanAdjust() && item.getAdjustGroupKey() != null) {
                    primarySortNos.replace(item.getAdjustGroupKey(), item.getSortNo());
                }
            }
            for (SysImpTmpChkDetlBo item : items) {
                if (!item.isFlowPrimary() && item.getAdjustGroupKey() != null) {
                    item.setMemo(primarySortNos.get(item.getAdjustGroupKey()).toString());
                }
            }
        }
        // 4. 记录股票各状态的展示位置，写入明细时补上实际主键
        summary.setSecurityPageIndex(SecurityCheckPageIndex.build(items));
        return storeSnapshot(batch, previous, summary, items);
    }

    /**
     * 汇总单条校验明细的通过状态和调整提示
     *
     * 执行顺序：
     * 1. 按可调整状态累计通过数或失败数，通过项另统计流程主项和调整提示
     *
     * @param summary 本轮批次摘要
     * @param item 单条校验明细
     * @param hasReasons true=有调整提示或不通过原因，false=无对应原因
     */
    private void addToSummary(SnapshotSummary summary, SysImpTmpChkDetlBo item, boolean hasReasons) {
        if (item.isCanAdjust()) {
            if (item.isFlowPrimary()) {
                summary.setCheckPrimaryCount(summary.getCheckPrimaryCount() + 1);
            }
            summary.setCheckPassCount(summary.getCheckPassCount() + 1);
            summary.setHasAdjustTips(summary.isHasAdjustTips() || hasReasons);
        } else {
            summary.setCheckFailCount(summary.getCheckFailCount() + 1);
        }
    }

    /**
     * 生成当前批次的新校验版本
     *
     * 执行顺序：
     * 1. 将北京时间格式化为 17 位年月日时分秒毫秒
     * 2. 当前时间未超过上一轮的时间版本时，从上一轮顺延 1 毫秒
     *
     * @param previous 上一轮校验摘要，首次校验时为空
     * @return 当前批次的新校验版本
     */
    private String nextCheckVersion(SnapshotSummary previous) {
        // 1. 按北京时间生成本轮时间版本
        String version = LocalDateTime.now(CHECK_VERSION_ZONE).format(CHECK_VERSION_FORMATTER);
        String oldVersion = previous == null ? null : previous.getCheckVersion();
        // 2. 上一轮为时间版本时保证版本递增，旧 UUID 可直接换成时间版本
        if (oldVersion != null && oldVersion.length() == version.length() && version.compareTo(oldVersion) <= 0) {
            return LocalDateTime.parse(oldVersion, CHECK_VERSION_FORMATTER)
                    .plus(1, ChronoUnit.MILLIS).format(CHECK_VERSION_FORMATTER);
        }
        return version;
    }

    /**
     * 批量落库并返回本轮校验摘要
     *
     * 执行顺序：
     * 1. 分批插入新明细并记录实际返回的主键，未回填主键时终止保存
     * 2. 用上一轮的版本和主键范围删除旧结果，再生成新批次摘要
     *
     * @param batch 导入批次
     * @param previous 上一轮校验摘要，首次校验时为空
     * @param summary 新版本摘要
     * @param items 已组装的持久化明细
     * @return 批次摘要 JSON
     */
    private String storeSnapshot(SysImpTmpBo batch, SnapshotSummary previous, SnapshotSummary summary,
            List<SysImpTmpChkDetlBo> items) {
        // 1. 分批写入，记录数据库实际回填的主键范围和待选流程项
        for (int offset = 0; offset < items.size(); offset += WRITE_BATCH_SIZE) {
            List<SysImpTmpChkDetlBo> chunk = items.subList(offset, Math.min(offset + WRITE_BATCH_SIZE, items.size()));
            excelImportCheckSnapshotMapper.addCheckItemList(chunk);
            for (SysImpTmpChkDetlBo item : chunk) {
                if (item.getId() == null) {
                    throw new BizException("校验结果主键获取失败，请重新校验");
                }
                if (summary.getSecurityPageIndex() != null) {
                    summary.getSecurityPageIndex().recordId(item.getSortNo() - 1, item.getId());
                }
                if (summary.getFirstResultId() == 0 || item.getId() < summary.getFirstResultId()) {
                    summary.setFirstResultId(item.getId());
                }
                summary.setLastResultId(Math.max(summary.getLastResultId(), item.getId()));
                if (item.isFlowPending()) {
                    summary.getMissingFlowIds().add(item.getId().toString());
                }
            }
        }
        // 2. 清理旧结果，生成本轮摘要交给调用方保存
        removeSnapshot(batch, previous);
        // 将本轮版本和主键范围写入摘要
        return writeJson(objectMapper.valueToTree(summary));
    }

    /**
     * 按当前版本查询一页校验结果或提交确认项
     *
     * 执行顺序：
     * 1. 核对页面传入的校验版本，读取页码和页大小，当前版本没有明细时返回空页
     * 2. 根据筛选和勾选范围确定是否需要查总数，并查询当前页
     * 3. 还原本页校验结果，提交确认时按需补齐配套项的来源主项信息
     *
     * @param batch 已由各业务核对的导入批次
     * @param req 校验版本、分页筛选条件和跨页勾选范围
     * @param includeSourceIdentity true=提交确认时整批全选也补充配套项的来源主项，false=仅在非整批全选时补充
     * @return 当前页明细及符合条件的总条数
     */
    public PageResult<ObjectNode> queryCheckPage(SysImpTmpBo batch, ExcelImportCheckReq req, boolean includeSourceIdentity) {
        // 继续按证券和 CRMW 的来源行标识展示配套项
        return queryCheckPage(batch, req, includeSourceIdentity, false);
    }

    /**
     * 分页读取基金、股票校验结果和配套项的默认流程
     *
     * 执行顺序：
     * 1. 对提交确认页的配套项按来源组查找默认流程
     *
     * @param batch 已核对的基金或股票导入批次
     * @param req 当前版本、筛选和跨页勾选范围
     * @return 当前页校验或提交确认明细
     */
    public PageResult<ObjectNode> queryAssetCheckPage(SysImpTmpBo batch, ExcelImportCheckReq req) {
        // 基金和股票的清空项使用来源组标识
        return queryCheckPage(batch, req, false, true);
    }

    /**
     * 分页读取当前版本的校验快照，并按业务类型补充配套项流程
     *
     * 执行顺序：
     * 1. 核对校验版本并读取符合筛选条件的结果
     * 2. 提交确认时补充配套项需要展示的流程
     *
     * @param batch 当前导入批次
     * @param req 分页、筛选和勾选条件
     * @param includeSourceIdentity 证券和 CRMW 全选时是否补充来源身份
     * @param assetImport 是否为基金或股票导入
     * @return 当前页结果
     */
    private PageResult<ObjectNode> queryCheckPage(SysImpTmpBo batch, ExcelImportCheckReq req,
            boolean includeSourceIdentity, boolean assetImport) {
        // 1. 核对校验版本并读取分页参数，当前版本没有明细时返回空页
        SnapshotSummary summary = readSummary(objectMapper, batch);
        requireVersion(summary, req.getCheckVersion());
        int pageIndex = Math.max(1, req.getPageIndex());
        int pageSize = req.getPageSize();
        boolean indexedPaging = req instanceof SecurityPoolExcelImportReq
                || req instanceof CrmwPoolExcelImportReq
                || req instanceof FundPoolExcelImportReq
                || req instanceof StockPoolExcelImportReq;
        if (indexedPaging && !req.isFlowConfirmation() && !"pending".equals(req.getCheckFilter())) {
            // 证券、主体、CRMW、基金和股票普通分页同时返回本次查询范围内的五个状态数量
            return querySecurityCheckPage(batch, summary, req);
        }
        if (summary.getFirstResultId() == 0) {
            return new PageResult<>(Collections.emptyList(), 0, pageIndex, pageSize);
        }
        // 全选后取消大部分时，确认弹窗改用较短的勾选清单，保留原搜索条件
        if (indexedPaging && req.isFlowConfirmation() && req.isSelectAllResults() && !req.isFlowPrimaryOnly()
                && summary.getSecurityPageIndex() != null && req.getSelectionResultIds() != null
                && req.getSelectionResultIds().size() > summary.getCheckPassCount() / 2) {
            ExcelImportCheckReq scoped = new ExcelImportCheckReq();
            BeanUtils.copyProperties(req, scoped);
            // 按当前版本的可调整位置扣除排除项
            List<Long> selected = summary.getSecurityPageIndex().selectedIds(readSelectedIds(req), true);
            List<String> included = new ArrayList<>(selected.size());
            for (Long id : selected) {
                included.add(id.toString());
            }
            scoped.setSelectAllResults(false);
            scoped.setSelectionResultIds(included);
            req = scoped;
        }
        // 2. 搜索、部分可调整、有调整提示或提交范围并非整批全选时另外查询总数
        boolean allSelections = req.getSelectionResultIds() == null || req.getSelectionResultIds().isEmpty();
        boolean countRequired = req.hasCheckSearchKeyword()
                || "partial".equals(req.getCheckFilter())
                || "tips".equals(req.getCheckFilter())
                || (req.isFlowConfirmation() && (!allSelections || !req.isSelectAllResults()));
        long total = summary.getCheckPassCount() + summary.getCheckFailCount();
        if ("failed".equals(req.getCheckFilter())) {
            total = summary.getCheckFailCount();
        } else if ("pending".equals(req.getCheckFilter())) {
            total = summary.getMissingFlowIds().size();
        } else if (req.isFlowConfirmation() && req.isFlowPrimaryOnly()) {
            total = summary.getCheckPrimaryCount();
        } else if (req.isFlowConfirmation() || "passed".equals(req.getCheckFilter())) {
            total = summary.getCheckPassCount();
        }
        Page<SysImpTmpChkDetlBo> page = PageHelper.startPage(pageIndex, pageSize, countRequired);
        List<SysImpTmpChkDetlBo> items = excelImportCheckSnapshotMapper.queryCheckItemList(batch.getId(),
                summary.getCheckVersion(), summary.getFirstResultId(), summary.getLastResultId(), req, false);
        if (countRequired) {
            total = page.getTotal();
        }
        // 3. 还原当前页结果，提交确认时按需补齐配套项的来源主项
        List<ObjectNode> records = new ArrayList<>(items.size());
        for (SysImpTmpChkDetlBo item : items) {
            // 只反序列化当前页的单项快照
            records.add(toResultNode(item));
        }
        if (req.isFlowConfirmation() && !req.isFlowPrimaryOnly()
                && (assetImport || includeSourceIdentity || !allSelections || !req.isSelectAllResults())) {
            if (assetImport) {
                // 按来源组补齐配套项的主项身份和默认流程
                attachAssetSourceFlows(batch, summary, items, records, req);
            } else {
                // 附上来源主项的勾选状态和名称代码
                attachSourceFlows(batch, summary, items, records, req);
            }
        }
        return new PageResult<>(records, total, pageIndex, pageSize);
    }

    /**
     * 查询证券或主体的校验明细，并返回应用关键词和同组条件后的各状态数量
     *
     * 执行顺序：
     * 1. 取得本次校验的状态位图，旧版本从分组和状态字段还原
     * 2. 有关键词时仅读取命中位置，无关键词时使用整批展示范围
     * 3. 按同一范围统计和分页，只还原当前页的快照
     *
     * @param batch 导入批次
     * @param summary 已核对版本的校验摘要
     * @param req 当前搜索、状态和分页条件
     * @return 当前页校验结果和各状态数量
     */
    private SecurityPoolExcelImportCheckPage querySecurityCheckPage(SysImpTmpBo batch,
            SnapshotSummary summary, ExcelImportCheckReq req) {
        // 1. 老批次缺少位图时只读取建立索引需要的字段
        SecurityCheckPageIndex index = summary.getSecurityPageIndex();
        if (index == null) {
            List<SysImpTmpChkDetlBo> states = summary.getFirstResultId() == 0 ? Collections.emptyList()
                    : excelImportCheckSnapshotMapper.querySecurityFilterList(batch.getId(), summary.getCheckVersion(),
                            summary.getFirstResultId(), summary.getLastResultId());
            index = SecurityCheckPageIndex.build(states);
        }
        // 2. 搜索条件复用原查询，命中的展示序号从 1 开始
        int size = summary.getCheckPassCount() + summary.getCheckFailCount();
        BitSet scope = new BitSet(size);
        if (size > 0 && req.hasCheckSearchKeyword()) {
            for (SysImpTmpChkDetlBo row : excelImportCheckSnapshotMapper.queryCheckItemList(batch.getId(),
                    summary.getCheckVersion(), summary.getFirstResultId(), summary.getLastResultId(), req, true)) {
                scope.set(row.getSortNo() - 1);
            }
        } else {
            scope.set(0, size);
        }
        // 3. 各状态数量和本页主键都从相同范围取得
        SecurityCheckPageIndex.IdPage page = index.queryPage(req, scope, size);
        List<ObjectNode> records = new ArrayList<>(page.getRecords().size());
        if (!page.getRecords().isEmpty()) {
            // 按固定批次分段查询，避免单页 10 万条时拼出超大 IN 参数
            List<SysImpTmpChkDetlBo> fetched = querySecurityRows(batch, summary, page.getRecords());
            if (req.isPassedFirst()) {
                // 可调整优先排序时按位图分页产出的主键顺序还原展示顺序
                Map<Long, SysImpTmpChkDetlBo> byId = new HashMap<>(fetched.size());
                for (SysImpTmpChkDetlBo item : fetched) {
                    byId.put(item.getId(), item);
                }
                for (Long id : page.getRecords()) {
                    SysImpTmpChkDetlBo item = byId.get(id);
                    if (item != null) {
                        // 还原本页展示的校验明细
                        records.add(toResultNode(item));
                    }
                }
            } else {
                for (SysImpTmpChkDetlBo item : fetched) {
                    // 还原本页展示的校验明细
                    records.add(toResultNode(item));
                }
            }
        }
        return new SecurityPoolExcelImportCheckPage(records, page.getTotal(), page.getPageIndex(),
                page.getPageSize(), page.getFilterCounts(), page.getBatchCounts());
    }

    /**
     * 为基金和股票配套项补齐来源主项的身份及默认流程
     *
     * 执行顺序：
     * 1. 复用本页包含的来源主项，再一次查询不在本页的主项
     * 2. 根据整批勾选状态显示来源主项身份或该主项的默认流程
     *
     * @param batch 当前导入批次
     * @param summary 当前校验版本
     * @param items 本页快照记录
     * @param records 本页返回结果
     * @param req 跨页勾选范围
     */
    private void attachAssetSourceFlows(SysImpTmpBo batch, SnapshotSummary summary, List<SysImpTmpChkDetlBo> items,
            List<ObjectNode> records, ExcelImportCheckReq req) {
        Set<String> companionGroups = new HashSet<>();
        Map<String, ObjectNode> primaryRows = new HashMap<>();
        for (int index = 0; index < items.size(); index++) {
            String group = records.get(index).path("adjustGroupKey").asText();
            if (items.get(index).isFlowPrimary()) {
                primaryRows.put(group, records.get(index));
            } else {
                companionGroups.add(group);
            }
        }
        // 只补查有配套项且主项不在本页的组
        companionGroups.removeAll(primaryRows.keySet());
        if (!companionGroups.isEmpty()) {
            // 新快照通过备注中的主项序号按主键补查，旧快照或备注异常时回退按调整组查询
            for (SysImpTmpChkDetlBo source : queryGroupPrimaries(batch, summary, items, companionGroups)) {
                // 将来源主项保存的快照还原为页面结果
                primaryRows.put(source.getAdjustGroupKey(), toResultNode(source));
            }
        }
        Set<String> selectionIds = req.getSelectionResultIds() == null
                ? Collections.emptySet() : new HashSet<>(req.getSelectionResultIds());
        for (int index = 0; index < items.size(); index++) {
            ObjectNode row = records.get(index);
            ObjectNode primary = primaryRows.get(row.path("adjustGroupKey").asText());
            if (items.get(index).isFlowPrimary() || primary == null) {
                continue;
            }
            boolean selected = req.isSelectAllResults() != selectionIds.contains(primary.path("checkResultId").asText());
            if (selected) {
                String code = primary.path("fundCode").asText(primary.path("stockCode").asText());
                String name = primary.path("fundShortName").asText(primary.path("stockShortName").asText());
                row.put("sourcePrimaryLabel", name.isEmpty() ? code : name + "（" + code + "）");
            } else {
                for (JsonNode option : primary.path("flowOptions")) {
                    if (option.path("selectable").asBoolean()
                            && option.path("flowId").equals(primary.path("selectedFlowId"))
                            && option.path("flowKey").equals(primary.path("selectedFlowKey"))
                            && option.path("flowType").equals(primary.path("selectedFlowType"))) {
                        row.put("sourceDefaultFlowName", option.path("flowName").asText());
                        if (option.hasNonNull("flowId")) {
                            row.put("sourceDefaultFlowId", option.path("flowId").asLong());
                        }
                        break;
                    }
                }
            }
        }
    }

    /**
     * 为本页配套项补齐来源主项和流程信息
     *
     * 执行顺序：
     * 1. 找出本页配套项的来源行，没有配套项时直接结束
     * 2. 整批全选时先复用本页已读主项，其余来源一次批量查询
     * 3. 将来源主项信息写入对应配套项，未选主项补充原候选流程
     *
     * @param batch 导入批次
     * @param summary 当前校验版本和主键范围
     * @param items 当前页结果行
     * @param records 返回前端的当前页结果
     * @param req 本次跨页选择
     */
    private void attachSourceFlows(SysImpTmpBo batch, SnapshotSummary summary, List<SysImpTmpChkDetlBo> items,
            List<ObjectNode> records, ExcelImportCheckReq req) {
        // 1. 收集本页配套项对应的来源行
        Set<Long> sources = new HashSet<>();
        for (SysImpTmpChkDetlBo item : items) {
            if (!item.isFlowPrimary() && item.getSourceItemId() != null) {
                sources.add(item.getSourceItemId());
            }
        }
        if (sources.isEmpty()) {
            return;
        }
        // 2. 按来源明细主键查找主项，避免同一证券导入不同池时串组
        Set<String> selectionIds = req.getSelectionResultIds() == null
                ? Collections.emptySet() : new HashSet<>(req.getSelectionResultIds());
        Map<Long, ObjectNode> bySource = new HashMap<>();
        if (req instanceof SecurityPoolExcelImportReq || req instanceof CrmwPoolExcelImportReq
                || (req.isSelectAllResults() && selectionIds.isEmpty())) {
            for (int index = 0; index < items.size(); index++) {
                SysImpTmpChkDetlBo item = items.get(index);
                if (item.isFlowPrimary() && sources.remove(item.getSourceItemId())) {
                    // 确认页已按勾选范围过滤，直接复用同页来源主项
                    bySource.put(item.getSourceItemId(), buildSourcePrimary(records.get(index), true));
                }
            }
        }
        if (!sources.isEmpty()) {
            // 一次查询不在本页的主项，或需要单独核对勾选状态的主项
            List<SysImpTmpChkDetlBo> primaries = querySourcePrimaries(batch, summary, items, sources);
            for (SysImpTmpChkDetlBo primary : primaries) {
                boolean selected = req.isSelectAllResults() != selectionIds.contains(primary.getId().toString());
                // 读取来源主项快照，补齐展示信息和需要的候选流程
                bySource.put(primary.getSourceItemId(), buildSourcePrimary(toResultNode(primary), selected));
            }
        }
        // 3. 给本页配套项附上来源主项信息
        for (int index = 0; index < items.size(); index++) {
            SysImpTmpChkDetlBo item = items.get(index);
            if (!item.isFlowPrimary() && bySource.containsKey(item.getSourceItemId())) {
                records.get(index).set("sourceCheckPrimary", bySource.get(item.getSourceItemId()));
            }
        }
    }

    /**
     * 从校验快照提取配套项所需的来源主项信息
     *
     * 执行顺序：
     * 1. 保留主项的勾选状态及证券名称和代码，CRMW 主项同时保留凭证名称和代码
     * 2. 主项未选中时附上原候选流程，供配套项展示默认流程
     *
     * @param snapshot 来源主项的校验快照
     * @param selected true=本次勾选了主项，false=本次未勾选主项
     * @return 用于提交弹窗的来源主项信息
     */
    private ObjectNode buildSourcePrimary(JsonNode snapshot, boolean selected) {
        // 1. 保留勾选状态，以及证券和 CRMW 的展示字段
        ObjectNode node = objectMapper.createObjectNode();
        node.put("selected", selected);
        if (snapshot.has("securityCode")) {
            node.set("securityCode", snapshot.get("securityCode"));
            node.set("securityShortName", snapshot.get("securityShortName"));
            node.set("securityName", snapshot.get("securityName"));
            node.set("crmwScode", snapshot.get("crmwScode"));
            node.set("crmwName", snapshot.get("crmwName"));
        }
        // 2. 仅未选中的主项需要返回默认流程的候选
        if (!selected) {
            node.set("flowOptions", snapshot.path("flowOptions"));
        }
        return node;
    }

    /**
     * 按勾选范围读取证券和主体的提交项
     *
     * 执行顺序：
     * 1. 核对勾选项，按索引分批取快照，旧版分页快照用原有提交确认条件过滤
     * 2. 只还原实际勾选的可调整项，改选的流程必须来自服务器候选
     * 3. 只选配套项时另取来源主项的默认流程，主项不进入提交列表
     *
     * @param batch 导入批次
     * @param summary 当前校验版本
     * @param req 跨页勾选和改选流程
     * @param defaults 按来源行存放未勾选主项的默认流程
     * @return 按原校验顺序排列的已选项
     */
    List<SecurityPoolExcelImportCheckItemDto> querySecuritySubmission(SysImpTmpBo batch, SnapshotSummary summary,
            SecurityPoolExcelImportReq req, Map<Long, SecurityPoolExcelImportCheckItemDto> defaults) {
        // 1. 勾选和排除列表都不能有重复项
        Set<String> ids = readSelectedIds(req);
        int expected = req.isSelectAllResults() ? summary.getCheckPassCount() - ids.size() : ids.size();
        List<SysImpTmpChkDetlBo> items;
        if (summary.getSecurityPageIndex() != null) {
            List<Long> selected = summary.getSecurityPageIndex().selectedIds(ids, req.isSelectAllResults());
            // 按已选主键分段读取，避免大量排除项进入 SQL
            items = querySecurityRows(batch, summary, selected);
        } else {
            // 旧版分页快照没有位置索引，提交不受弹窗搜索条件影响
            SecurityPoolExcelImportReq scope = new SecurityPoolExcelImportReq();
            scope.setFlowConfirmation(true);
            scope.setSelectAllResults(req.isSelectAllResults());
            scope.setSelectionResultIds(req.getSelectionResultIds());
            items = excelImportCheckSnapshotMapper.queryCheckItemList(batch.getId(), summary.getCheckVersion(),
                    summary.getFirstResultId(), summary.getLastResultId(), scope, false);
        }
        if (items.size() != expected) {
            throw new BizException("提交项与当前校验结果不一致，请重新校验");
        }
        // 2. 只应用勾选项的流程改选，保留服务器校验顺序
        Map<String, ExcelImportCheckReq.FlowChoice> choices = readFlowChoices(req);
        List<SecurityPoolExcelImportCheckItemDto> result = new ArrayList<>(items.size());
        Set<Long> missing = new HashSet<>();
        for (SysImpTmpChkDetlBo row : items) {
            // 从服务器快照还原校验项和主键
            SecurityPoolExcelImportCheckItemDto item = objectMapper.convertValue(toResultNode(row),
                    SecurityPoolExcelImportCheckItemDto.class);
            if (!item.isCanAdjust()) {
                throw new BizException("提交项未通过本次校验，请重新选择");
            }
            ExcelImportCheckReq.FlowChoice choice = choices.remove(item.getCheckResultId());
            // 改选流程必须匹配当前项的有效候选
            result.add(choice == null ? item : applySecurityFlowChoice(item, choice));
            if (!row.isFlowPrimary()) {
                missing.add(row.getSourceItemId());
            }
        }
        if (!choices.isEmpty()) {
            // 旧页面会连同取消勾选前的改选一起发送，核对其归属后忽略
            if (summary.getSecurityPageIndex() == null) {
                throw new BizException("提交项与当前校验结果不一致，请重新校验");
            }
            summary.getSecurityPageIndex().selectedIds(choices.keySet(), false);
        }
        // 3. 已选主项无需再次读取，补查的主项仅用于取默认流程
        if (!missing.isEmpty()) {
            for (SysImpTmpChkDetlBo row : items) {
                if (row.isFlowPrimary()) {
                    missing.remove(row.getSourceItemId());
                }
            }
            // 配套项只沿用相同来源行的流程
            for (SysImpTmpChkDetlBo primary : querySourcePrimaries(batch, summary, items, missing)) {
                defaults.put(primary.getSourceItemId(), objectMapper.convertValue(toResultNode(primary),
                        SecurityPoolExcelImportCheckItemDto.class));
            }
        }
        return result;
    }

    /**
     * 按勾选范围读取 CRMW 的提交项
     *
     * 执行顺序：
     * 1. 核对勾选项，按索引分批取快照，旧版分页快照用原有提交确认条件过滤
     * 2. 只还原实际勾选的可调整项，改选的流程必须来自服务器候选
     * 3. 只选配套项时另取来源主项的默认流程，主项不进入提交列表
     *
     * @param batch 导入批次
     * @param summary 当前校验版本
     * @param req 跨页勾选和改选流程
     * @param defaults 按来源行存放未勾选主项的默认流程
     * @return 按原校验顺序排列的已选项
     */
    List<CrmwPoolExcelImportCheckItemDto> queryCrmwSubmission(SysImpTmpBo batch, SnapshotSummary summary,
            CrmwPoolExcelImportReq req, Map<Long, CrmwPoolExcelImportCheckItemDto> defaults) {
        // 1. 勾选和排除列表都不能有重复项
        Set<String> ids = readSelectedIds(req);
        int expected = req.isSelectAllResults() ? summary.getCheckPassCount() - ids.size() : ids.size();
        List<SysImpTmpChkDetlBo> items;
        if (summary.getSecurityPageIndex() != null) {
            List<Long> selected = summary.getSecurityPageIndex().selectedIds(ids, req.isSelectAllResults());
            // 按已选主键分段读取，避免大量排除项进入 SQL
            items = querySecurityRows(batch, summary, selected);
        } else {
            // 旧版分页快照没有位置索引，提交不受弹窗搜索条件影响
            CrmwPoolExcelImportReq scope = new CrmwPoolExcelImportReq();
            scope.setFlowConfirmation(true);
            scope.setSelectAllResults(req.isSelectAllResults());
            scope.setSelectionResultIds(req.getSelectionResultIds());
            items = excelImportCheckSnapshotMapper.queryCheckItemList(batch.getId(), summary.getCheckVersion(),
                    summary.getFirstResultId(), summary.getLastResultId(), scope, false);
        }
        if (items.size() != expected) {
            throw new BizException("提交项与当前校验结果不一致，请重新校验");
        }
        // 2. 只应用勾选项的流程改选，保留服务器校验顺序
        Map<String, ExcelImportCheckReq.FlowChoice> choices = readFlowChoices(req);
        List<CrmwPoolExcelImportCheckItemDto> result = new ArrayList<>(items.size());
        Set<Long> missing = new HashSet<>();
        for (SysImpTmpChkDetlBo row : items) {
            // 从服务器快照还原校验项和主键
            CrmwPoolExcelImportCheckItemDto item = objectMapper.convertValue(toResultNode(row),
                    CrmwPoolExcelImportCheckItemDto.class);
            if (!item.isCanAdjust()) {
                throw new BizException("提交项未通过本次校验，请重新选择");
            }
            ExcelImportCheckReq.FlowChoice choice = choices.remove(item.getCheckResultId());
            // 改选流程必须匹配当前项的有效候选
            result.add(choice == null ? item : applyCrmwFlowChoice(item, choice));
            if (!row.isFlowPrimary()) {
                missing.add(row.getSourceItemId());
            }
        }
        if (!choices.isEmpty()) {
            // 核对未勾选主项残留的改选归属，非法项直接拒绝
            if (summary.getSecurityPageIndex() == null) {
                throw new BizException("提交项与当前校验结果不一致，请重新校验");
            }
            summary.getSecurityPageIndex().selectedIds(choices.keySet(), false);
        }
        // 3. 已选主项无需再次读取，补查的主项仅用于取默认流程
        if (!missing.isEmpty()) {
            for (SysImpTmpChkDetlBo row : items) {
                if (row.isFlowPrimary()) {
                    missing.remove(row.getSourceItemId());
                }
            }
            // 配套项只沿用相同来源行的流程
            for (SysImpTmpChkDetlBo primary : querySourcePrimaries(batch, summary, items, missing)) {
                defaults.put(primary.getSourceItemId(), objectMapper.convertValue(toResultNode(primary),
                        CrmwPoolExcelImportCheckItemDto.class));
            }
        }
        return result;
    }

    /**
     * 批量读取提交所需的CRMW校验快照
     *
     * 执行顺序：
     * 1. 一次读取当前批次和版本的全部校验明细，没有明细时返回空列表
     * 2. 补齐校验项 ID 并还原为CRMW校验结果，供提交时复核
     *
     * @param batch 导入批次
     * @param summary 当前快照范围
     * @return 按原校验顺序排列的 CRMW 校验项，无明细时返回空列表
     */
    public List<CrmwPoolExcelImportCheckItemDto> queryCrmwSnapshot(SysImpTmpBo batch, SnapshotSummary summary) {
        // 1. 一次读取当前校验版本的全部明细
        List<SysImpTmpChkDetlBo> items = querySnapshotRows(batch, summary);
        List<CrmwPoolExcelImportCheckItemDto> result = new ArrayList<>(items.size());
        // 2. 还原CRMW校验结果并补上校验项 ID
        for (SysImpTmpChkDetlBo item : items) {
            // 从已保存结果中读取完整校验数据
            result.add(objectMapper.convertValue(toResultNode(item), CrmwPoolExcelImportCheckItemDto.class));
        }
        return result;
    }

    /**
     * 按勾选范围读取基金的提交项，并补齐未勾选主项的默认流程
     *
     * 执行顺序：
     * 1. 核对勾选项并按位图索引分批读取快照，旧版快照按确认范围查询
     * 2. 只还原实际勾选的可调整项并应用改选流程，核对未勾选主项残留改选的归属
     * 3. 补查仅选配套项时缺失的同组主项，存入 flowSources 供提交取默认流程
     *
     * @param batch 导入批次
     * @param summary 当前校验版本
     * @param req 跨页勾选和改选流程
     * @param flowSources 按调整组存放可调整主项（含未勾选但需沿用默认流程的主项）
     * @return 按原校验顺序排列的已选项
     */
    List<FundPoolExcelImportCheckItemDto> queryFundSubmission(SysImpTmpBo batch, SnapshotSummary summary,
            FundPoolExcelImportReq req, Map<String, FundPoolExcelImportCheckItemDto> flowSources) {
        // 1. 勾选和排除列表都不能有重复项
        Set<String> ids = readSelectedIds(req);
        int expected = req.isSelectAllResults() ? summary.getCheckPassCount() - ids.size() : ids.size();
        List<SysImpTmpChkDetlBo> items;
        if (summary.getSecurityPageIndex() != null) {
            List<Long> selected = summary.getSecurityPageIndex().selectedIds(ids, req.isSelectAllResults());
            // 按已选主键分段读取，避免全表读取整批快照
            items = querySecurityRows(batch, summary, selected);
        } else {
            ExcelImportCheckReq scope = new ExcelImportCheckReq();
            scope.setFlowConfirmation(true);
            scope.setSelectAllResults(req.isSelectAllResults());
            scope.setSelectionResultIds(req.getSelectionResultIds());
            items = excelImportCheckSnapshotMapper.queryCheckItemList(batch.getId(), summary.getCheckVersion(),
                    summary.getFirstResultId(), summary.getLastResultId(), scope, false);
        }
        if (items.size() != expected) {
            throw new BizException("提交项与当前校验结果不一致，请重新校验");
        }
        // 2. 还原已勾选的可调整项并应用流程改选
        Map<String, ExcelImportCheckReq.FlowChoice> choices = readFlowChoices(req);
        List<FundPoolExcelImportCheckItemDto> result = new ArrayList<>(items.size());
        Set<String> missingGroups = new HashSet<>();
        for (SysImpTmpChkDetlBo row : items) {
            // 从服务器快照还原校验项和主键
            FundPoolExcelImportCheckItemDto item = objectMapper.convertValue(toResultNode(row),
                    FundPoolExcelImportCheckItemDto.class);
            if (!item.isCanAdjust()) {
                throw new BizException("提交项未通过本次校验，请重新选择");
            }
            ExcelImportCheckReq.FlowChoice choice = choices.remove(item.getCheckResultId());
            if (choice != null && row.isFlowPrimary()) {
                // 改选流程必须来自服务器候选
                FundPoolExcelImportCheckItemDto applied = applyFundFlowChoice(item, choice);
                item.setSelectedFlowId(applied.getSelectedFlowId());
                item.setSelectedFlowKey(applied.getSelectedFlowKey());
                item.setSelectedFlowType(applied.getSelectedFlowType());
            }
            result.add(item);
            if (row.isFlowPrimary()) {
                flowSources.put(item.getAdjustGroupKey(), item);
            } else if (item.getAdjustGroupKey() != null) {
                missingGroups.add(item.getAdjustGroupKey());
            }
        }
        if (!choices.isEmpty()) {
            if (summary.getSecurityPageIndex() == null) {
                throw new BizException("提交项与当前校验结果不一致，请重新校验");
            }
            summary.getSecurityPageIndex().selectedIds(choices.keySet(), false);
        }
        // 3. 补查未勾选但配套项需要沿用默认流程的来源主项
        missingGroups.removeAll(flowSources.keySet());
        if (!missingGroups.isEmpty()) {
            // 按配套项备注或分组回退查询缺失的同组主项
            for (SysImpTmpChkDetlBo primary : queryGroupPrimaries(batch, summary, items, missingGroups)) {
                FundPoolExcelImportCheckItemDto dto = objectMapper.convertValue(toResultNode(primary),
                        FundPoolExcelImportCheckItemDto.class);
                flowSources.put(dto.getAdjustGroupKey(), dto);
            }
        }
        return result;
    }

    /**
     * 按勾选范围读取股票的提交项，并补齐未勾选主项的默认流程
     *
     * 执行顺序：
     * 1. 核对勾选项并按位图索引分批读取快照，旧版快照按确认范围查询
     * 2. 只还原实际勾选的可调整项并应用改选流程，核对未勾选主项残留改选的归属
     * 3. 补查仅选配套项时缺失的同组主项，存入 flowSources 供提交取默认流程
     *
     * @param batch 导入批次
     * @param summary 当前校验版本
     * @param req 跨页勾选和改选流程
     * @param flowSources 按调整组存放可调整主项（含未勾选但需沿用默认流程的主项）
     * @return 按原校验顺序排列的已选项
     */
    List<StockPoolExcelImportCheckItemDto> queryStockSubmission(SysImpTmpBo batch, SnapshotSummary summary,
            StockPoolExcelImportReq req, Map<String, StockPoolExcelImportCheckItemDto> flowSources) {
        // 1. 勾选和排除列表都不能有重复项
        Set<String> ids = readSelectedIds(req);
        int expected = req.isSelectAllResults() ? summary.getCheckPassCount() - ids.size() : ids.size();
        List<SysImpTmpChkDetlBo> items;
        if (summary.getSecurityPageIndex() != null) {
            List<Long> selected = summary.getSecurityPageIndex().selectedIds(ids, req.isSelectAllResults());
            // 按已选主键分段读取，避免全表读取整批快照
            items = querySecurityRows(batch, summary, selected);
        } else {
            ExcelImportCheckReq scope = new ExcelImportCheckReq();
            scope.setFlowConfirmation(true);
            scope.setSelectAllResults(req.isSelectAllResults());
            scope.setSelectionResultIds(req.getSelectionResultIds());
            items = excelImportCheckSnapshotMapper.queryCheckItemList(batch.getId(), summary.getCheckVersion(),
                    summary.getFirstResultId(), summary.getLastResultId(), scope, false);
        }
        if (items.size() != expected) {
            throw new BizException("提交项与当前校验结果不一致，请重新校验");
        }
        // 2. 还原已勾选的可调整项并应用流程改选
        Map<String, ExcelImportCheckReq.FlowChoice> choices = readFlowChoices(req);
        List<StockPoolExcelImportCheckItemDto> result = new ArrayList<>(items.size());
        Set<String> missingGroups = new HashSet<>();
        for (SysImpTmpChkDetlBo row : items) {
            // 从服务器快照还原校验项和主键
            StockPoolExcelImportCheckItemDto item = objectMapper.convertValue(toResultNode(row),
                    StockPoolExcelImportCheckItemDto.class);
            if (!item.isCanAdjust()) {
                throw new BizException("提交项未通过本次校验，请重新选择");
            }
            ExcelImportCheckReq.FlowChoice choice = choices.remove(item.getCheckResultId());
            if (choice != null && row.isFlowPrimary()) {
                // 改选流程必须来自服务器候选
                StockPoolExcelImportCheckItemDto applied = applyStockFlowChoice(item, choice);
                item.setSelectedFlowId(applied.getSelectedFlowId());
                item.setSelectedFlowKey(applied.getSelectedFlowKey());
                item.setSelectedFlowType(applied.getSelectedFlowType());
            }
            result.add(item);
            if (row.isFlowPrimary()) {
                flowSources.put(item.getAdjustGroupKey(), item);
            } else if (item.getAdjustGroupKey() != null) {
                missingGroups.add(item.getAdjustGroupKey());
            }
        }
        if (!choices.isEmpty()) {
            if (summary.getSecurityPageIndex() == null) {
                throw new BizException("提交项与当前校验结果不一致，请重新校验");
            }
            summary.getSecurityPageIndex().selectedIds(choices.keySet(), false);
        }
        // 3. 补查未勾选但配套项需要沿用默认流程的来源主项
        missingGroups.removeAll(flowSources.keySet());
        if (!missingGroups.isEmpty()) {
            // 按配套项备注或分组回退查询缺失的同组主项
            for (SysImpTmpChkDetlBo primary : queryGroupPrimaries(batch, summary, items, missingGroups)) {
                StockPoolExcelImportCheckItemDto dto = objectMapper.convertValue(toResultNode(primary),
                        StockPoolExcelImportCheckItemDto.class);
                flowSources.put(dto.getAdjustGroupKey(), dto);
            }
        }
        return result;
    }

    /**
     * 按调整组补查基金和股票缺少的来源主项
     *
     * 执行顺序：
     * 1. 新快照从配套项备注记录的主项序号还原主键并按主键查找
     * 2. 旧快照或备注未记录主项序号时回退按调整组批量查询
     *
     * @param batch 导入批次
     * @param summary 当前校验版本
     * @param items 已读取的勾选快照
     * @param groups 缺少主项的调整组标识
     * @return 可调整的来源主项列表
     */
    private List<SysImpTmpChkDetlBo> queryGroupPrimaries(SysImpTmpBo batch, SnapshotSummary summary,
            List<SysImpTmpChkDetlBo> items, Set<String> groups) {
        if (groups.isEmpty()) {
            return Collections.emptyList();
        }
        // 1. 新快照通过备注中的主项序号直接按主键查主项
        SecurityCheckPageIndex index = summary.getSecurityPageIndex();
        if (index != null) {
            Set<Long> primaryIds = new HashSet<>();
            boolean resolved = true;
            for (SysImpTmpChkDetlBo item : items) {
                if (!item.isFlowPrimary() && groups.contains(item.getAdjustGroupKey())) {
                    // 安全解析配套项备注中记录的主项序号
                    Integer sortNo = parsePrimarySortNo(item.getMemo());
                    if (sortNo == null) {
                        resolved = false;
                        break;
                    }
                    if (sortNo > 0) {
                        primaryIds.add(index.resultId(sortNo - 1));
                    }
                }
            }
            if (resolved) {
                return querySecurityRows(batch, summary, new ArrayList<>(primaryIds));
            }
        }
        // 2. 旧版快照或备注缺失时按调整组查询主项
        return excelImportCheckSnapshotMapper.queryAssetFlowPrimaryList(batch.getId(), summary.getCheckVersion(),
                summary.getFirstResultId(), summary.getLastResultId(), new ArrayList<>(groups));
    }

    /**
     * 批量读取提交所需的基金校验快照
     *
     * 执行顺序：
     * 1. 一次读取当前批次和版本的全部校验明细，没有明细时返回空列表
     * 2. 补齐校验项 ID 并还原为基金校验结果，供提交时复核
     *
     * @param batch 导入批次
     * @param summary 当前快照范围
     * @return 按原校验顺序排列的基金校验项，无明细时返回空列表
     */
    public List<FundPoolExcelImportCheckItemDto> queryFundSnapshot(SysImpTmpBo batch, SnapshotSummary summary) {
        // 1. 一次读取当前校验版本的全部明细
        List<SysImpTmpChkDetlBo> items = querySnapshotRows(batch, summary);
        List<FundPoolExcelImportCheckItemDto> result = new ArrayList<>(items.size());
        // 2. 还原基金校验结果并补上校验项 ID
        for (SysImpTmpChkDetlBo item : items) {
            // 从已保存结果中读取完整校验数据
            result.add(objectMapper.convertValue(toResultNode(item), FundPoolExcelImportCheckItemDto.class));
        }
        return result;
    }

    /**
     * 批量读取提交所需的股票校验快照
     *
     * 执行顺序：
     * 1. 一次读取当前批次和版本的全部校验明细，没有明细时返回空列表
     * 2. 补齐校验项 ID 并还原为股票校验结果，供提交时复核
     *
     * @param batch 导入批次
     * @param summary 当前快照范围
     * @return 按原校验顺序排列的股票校验项，无明细时返回空列表
     */
    public List<StockPoolExcelImportCheckItemDto> queryStockSnapshot(SysImpTmpBo batch, SnapshotSummary summary) {
        // 1. 一次读取当前校验版本的全部明细
        List<SysImpTmpChkDetlBo> items = querySnapshotRows(batch, summary);
        List<StockPoolExcelImportCheckItemDto> result = new ArrayList<>(items.size());
        // 2. 还原股票校验结果并补上校验项 ID
        for (SysImpTmpChkDetlBo item : items) {
            // 从已保存结果中读取完整校验数据
            result.add(objectMapper.convertValue(toResultNode(item), StockPoolExcelImportCheckItemDto.class));
        }
        return result;
    }

    /**
     * 一次性读取当前版本的持久化校验明细
     *
     * 执行顺序：
     * 1. 当前版本没有校验项时返回空列表，否则按批次、版本和主键范围查询整批明细
     *
     * @param batch 导入批次
     * @param summary 当前快照范围
     * @return 当前版本的校验明细，没有校验项时返回空列表
     */
    private List<SysImpTmpChkDetlBo> querySnapshotRows(SysImpTmpBo batch, SnapshotSummary summary) {
        if (summary.getFirstResultId() == 0) {
            return Collections.emptyList();
        }
        return excelImportCheckSnapshotMapper.queryCheckItemList(batch.getId(),
                summary.getCheckVersion(), summary.getFirstResultId(), summary.getLastResultId(), null, false);
    }

    /**
     * 按校验顺序分批读取勾选项或来源主项
     *
     * @param batch 导入批次
     * @param summary 当前校验版本
     * @param ids 按校验顺序排列的快照主键
     * @return 当前批次和版本下的匹配项
     */
    private List<SysImpTmpChkDetlBo> querySecurityRows(SysImpTmpBo batch, SnapshotSummary summary, List<Long> ids) {
        List<SysImpTmpChkDetlBo> rows = new ArrayList<>(ids.size());
        for (int offset = 0; offset < ids.size(); offset += QUERY_BATCH_SIZE) {
            rows.addAll(excelImportCheckSnapshotMapper.queryCheckItemListByIds(batch.getId(), summary.getCheckVersion(),
                    ids.subList(offset, Math.min(offset + QUERY_BATCH_SIZE, ids.size()))));
        }
        return rows;
    }

    /**
     * 补查本页或本次提交缺少的来源主项
     *
     * 执行顺序：
     * 1. 新快照从配套项记录的主项序号还原主键，按主键查找
     * 2. 没有主项序号的历史快照和其他导入类型仍按来源行查询
     *
     * @param batch 导入批次
     * @param summary 当前校验版本
     * @param items 已读取的结果
     * @param sources 缺少主项的来源行
     * @return 可调整的来源主项
     */
    private List<SysImpTmpChkDetlBo> querySourcePrimaries(SysImpTmpBo batch, SnapshotSummary summary,
            List<SysImpTmpChkDetlBo> items, Set<Long> sources) {
        if (sources.isEmpty()) {
            return Collections.emptyList();
        }
        // 1. 序号为 0 表示该来源没有可调整主项，备注缺失或非数字时回退按来源行查询
        SecurityCheckPageIndex index = summary.getSecurityPageIndex();
        if (index != null) {
            Set<Long> primaryIds = new HashSet<>();
            boolean resolved = true;
            for (SysImpTmpChkDetlBo item : items) {
                if (sources.contains(item.getSourceItemId())) {
                    // 解析配套项备注中记录的主项序号
                    Integer sortNo = parsePrimarySortNo(item.getMemo());
                    if (sortNo == null) {
                        resolved = false;
                        break;
                    }
                    if (sortNo > 0) {
                        primaryIds.add(index.resultId(sortNo - 1));
                    }
                }
            }
            if (resolved) {
                // 每个来源只需读取一次主项
                return querySecurityRows(batch, summary, new ArrayList<>(primaryIds));
            }
        }
        // 2. 旧版快照或备注未记录主项位置时按来源行查询
        return excelImportCheckSnapshotMapper.queryCheckFlowPrimaryList(batch.getId(), summary.getCheckVersion(),
                summary.getFirstResultId(), summary.getLastResultId(), new ArrayList<>(sources));
    }

    /**
     * 安全解析配套项备注中的主项展示序号
     *
     * @param memo 配套项备注
     * @return 非负序号，空值或非数字备注返回 null
     */
    private Integer parsePrimarySortNo(String memo) {
        if (memo == null || memo.isEmpty()) {
            return null;
        }
        try {
            int sortNo = Integer.parseInt(memo);
            return sortNo >= 0 ? sortNo : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 根据服务器CRMW校验快照还原提交勾选和流程
     *
     * 执行顺序：
     * 1. 读取跨页勾选和改选的流程，遇到重复校验项或重复改选时拒绝提交
     * 2. 按服务器结果还原全选或逐项勾选，已选项的改选流程必须来自服务器候选
     * 3. 遇到不属于当前校验版本的勾选项或流程改选时拒绝提交
     *
     * @param stored 当前版本的完整服务器快照
     * @param req 跨页勾选和改选流程
     * @return 原提交入口使用的选择列表
     */
    public List<CrmwPoolExcelImportCheckItemDto> resolveCrmwSelection(
            List<CrmwPoolExcelImportCheckItemDto> stored, CrmwPoolExcelImportReq req) {
        // 1. 读取勾选项和改选流程，拒绝重复提交
        Set<String> selectedIds = readSelectedIds(req);
        // 读取按校验项 ID 保存的流程改选
        Map<String, ExcelImportCheckReq.FlowChoice> choices = readFlowChoices(req);
        // 2. 以当前服务器校验结果为准，逐项核对勾选和流程
        List<CrmwPoolExcelImportCheckItemDto> result = new ArrayList<>();
        for (CrmwPoolExcelImportCheckItemDto item : stored) {
            String id = item.getCheckResultId();
            boolean explicitlySelected = selectedIds.remove(id);
            if (explicitlySelected && !item.isCanAdjust()) {
                throw new BizException("提交项未通过本次校验，请重新选择");
            }
            ExcelImportCheckReq.FlowChoice choice = choices.remove(id);
            boolean selected = req.isSelectAllResults() != explicitlySelected;
            if (item.isCanAdjust() && selected) {
                // 改选流程只使用服务端校验时给出的候选
                result.add(choice == null ? item : applyCrmwFlowChoice(item, choice));
            }
        }
        // 3. 拒绝当前版本不存在的校验项及流程改选
        if (!selectedIds.isEmpty() || !choices.isEmpty()) {
            throw new BizException("提交项与当前校验结果不一致，请重新校验");
        }
        return result;
    }

    /**
     * 根据服务器基金校验快照解析改选的流程
     *
     * 执行顺序：
     * 1. 按结果 ID 整理勾选范围和流程改选，拒绝重复 ID
     * 2. 核对选择属于当前快照，只有仍可调整且已勾选的主项才应用候选流程改选
     * 3. 拒绝当前版本不存在的勾选项和流程改选，再返回实际改选结果
     *
     * @param stored 当前版本的完整服务器快照
     * @param req 跨页勾选和改选流程
     * @return 实际选中且改过流程的校验项，均未改选时返回空列表
     */
    public List<FundPoolExcelImportCheckItemDto> resolveFundSelection(
            List<FundPoolExcelImportCheckItemDto> stored, FundPoolExcelImportReq req) {
        // 1. 读取勾选项和改选流程，拒绝重复提交
        Set<String> selectedIds = readSelectedIds(req);
        // 读取按校验项 ID 保存的流程改选
        Map<String, ExcelImportCheckReq.FlowChoice> choices = readFlowChoices(req);
        // 2. 以当前服务器校验结果为准，逐项核对勾选和流程
        List<FundPoolExcelImportCheckItemDto> result = new ArrayList<>();
        for (FundPoolExcelImportCheckItemDto item : stored) {
            String id = item.getCheckResultId();
            boolean explicitlySelected = selectedIds.remove(id);
            if (explicitlySelected && !item.isCanAdjust()) {
                throw new BizException("提交项未通过本次校验，请重新选择");
            }
            ExcelImportCheckReq.FlowChoice choice = choices.remove(id);
            if (item.isCanAdjust() && req.isSelectAllResults() != explicitlySelected && choice != null) {
                // 改选流程只使用服务端校验时给出的候选
                result.add(applyFundFlowChoice(item, choice));
            }
        }
        // 3. 拒绝当前版本不存在的校验项及流程改选
        if (!selectedIds.isEmpty() || !choices.isEmpty()) {
            throw new BizException("提交项与当前校验结果不一致，请重新校验");
        }
        return result;
    }

    /**
     * 根据服务器股票校验快照解析改选的流程
     *
     * 执行顺序：
     * 1. 按结果 ID 整理勾选范围和流程改选，拒绝重复 ID
     * 2. 核对选择属于当前快照，只有仍可调整且已勾选的主项才应用候选流程改选
     * 3. 拒绝当前版本不存在的勾选项和流程改选，再返回实际改选结果
     *
     * @param stored 当前版本的完整服务器快照
     * @param req 跨页勾选和改选流程
     * @return 实际选中且改过流程的校验项，均未改选时返回空列表
     */
    public List<StockPoolExcelImportCheckItemDto> resolveStockSelection(
            List<StockPoolExcelImportCheckItemDto> stored, StockPoolExcelImportReq req) {
        // 1. 读取勾选项和改选流程，拒绝重复提交
        Set<String> selectedIds = readSelectedIds(req);
        // 读取按校验项 ID 保存的流程改选
        Map<String, ExcelImportCheckReq.FlowChoice> choices = readFlowChoices(req);
        // 2. 以当前服务器校验结果为准，逐项核对勾选和流程
        List<StockPoolExcelImportCheckItemDto> result = new ArrayList<>();
        for (StockPoolExcelImportCheckItemDto item : stored) {
            String id = item.getCheckResultId();
            boolean explicitlySelected = selectedIds.remove(id);
            if (explicitlySelected && !item.isCanAdjust()) {
                throw new BizException("提交项未通过本次校验，请重新选择");
            }
            ExcelImportCheckReq.FlowChoice choice = choices.remove(id);
            if (item.isCanAdjust() && req.isSelectAllResults() != explicitlySelected && choice != null) {
                // 改选流程只使用服务端校验时给出的候选
                result.add(applyStockFlowChoice(item, choice));
            }
        }
        // 3. 拒绝当前版本不存在的校验项及流程改选
        if (!selectedIds.isEmpty() || !choices.isEmpty()) {
            throw new BizException("提交项与当前校验结果不一致，请重新校验");
        }
        return result;
    }

    /**
     * 读取客户端勾选范围并拒绝重复行
     *
     * 执行顺序：
     * 1. 把页面传入的 ID 汇总为集合，遇到重复 ID 时拒绝提交
     *
     * @param req 校验分页及跨页选择参数
     * @return 用于与服务器快照逐项核对的校验项 ID
     */
    private Set<String> readSelectedIds(ExcelImportCheckReq req) {
        List<String> ids = req.getSelectionResultIds();
        Set<String> selected = ids == null ? new HashSet<>() : new HashSet<>(ids);
        if (ids != null && ids.size() != selected.size()) {
            throw new BizException("提交项重复，请重新选择");
        }
        return selected;
    }

    /**
     * 按校验项 ID 收集改选的流程
     *
     * 执行顺序：
     * 1. 按校验项 ID 整理改选记录，拒绝空记录或同一校验项的重复改选
     *
     * @param req 校验分页及跨页选择参数
     * @return 本次请求改选的流程
     */
    private Map<String, ExcelImportCheckReq.FlowChoice> readFlowChoices(ExcelImportCheckReq req) {
        Map<String, ExcelImportCheckReq.FlowChoice> choices = new HashMap<>();
        if (req.getFlowChoices() != null) {
            for (ExcelImportCheckReq.FlowChoice choice : req.getFlowChoices()) {
                if (choice == null || choices.putIfAbsent(choice.getResultId(), choice) != null) {
                    throw new BizException("流程选择与服务器校验结果不一致，请重新校验");
                }
            }
        }
        return choices;
    }

    /**
     * 批量更新基金提交后回显的流程选择
     *
     * 执行顺序：
     * 1. 有改选时整理改过流程的基金校验明细，没有改选时直接结束
     * 2. 按当前版本分批写回结果，供页面查看提交时选用的流程
     *
     * @param batch 当前批次
     * @param summary 当前版本
     * @param checks 已完成提交校验的结果
     * @param choices 本次改选的流程
     */
    public void saveFundSelectedFlows(SysImpTmpBo batch, SnapshotSummary summary,
            List<FundPoolExcelImportCheckItemDto> checks, List<ExcelImportCheckReq.FlowChoice> choices) {
        // 1. 仅整理本次改过流程的校验项
        if (choices == null || choices.isEmpty()) {
            return;
        }
        Set<String> edited = new HashSet<>();
        for (ExcelImportCheckReq.FlowChoice choice : choices) {
            edited.add(choice.getResultId());
        }
        List<SysImpTmpChkDetlBo> items = new ArrayList<>();
        for (FundPoolExcelImportCheckItemDto check : checks) {
            if (edited.contains(check.getCheckResultId())) {
                SysImpTmpChkDetlBo item = new SysImpTmpChkDetlBo();
                item.setId(Long.parseLong(check.getCheckResultId()));
                // 仅序列化本次改选流程的校验项
                item.setSnapshotJson(writeJson(objectMapper.valueToTree(check)));
                items.add(item);
            }
        }
        // 2. 按当前版本分批保存实际选用的流程
        updateSnapshotRows(batch, summary, items);
    }

    /**
     * 批量更新股票提交后回显的流程选择
     *
     * 执行顺序：
     * 1. 有改选时整理改过流程的股票校验明细，没有改选时直接结束
     * 2. 按当前版本分批写回结果，供页面查看提交时选用的流程
     *
     * @param batch 当前批次
     * @param summary 当前版本
     * @param checks 已完成提交校验的结果
     * @param choices 本次改选的流程
     */
    public void saveStockSelectedFlows(SysImpTmpBo batch, SnapshotSummary summary,
            List<StockPoolExcelImportCheckItemDto> checks, List<ExcelImportCheckReq.FlowChoice> choices) {
        // 1. 仅整理本次改过流程的校验项
        if (choices == null || choices.isEmpty()) {
            return;
        }
        Set<String> edited = new HashSet<>();
        for (ExcelImportCheckReq.FlowChoice choice : choices) {
            edited.add(choice.getResultId());
        }
        List<SysImpTmpChkDetlBo> items = new ArrayList<>();
        for (StockPoolExcelImportCheckItemDto check : checks) {
            if (edited.contains(check.getCheckResultId())) {
                SysImpTmpChkDetlBo item = new SysImpTmpChkDetlBo();
                item.setId(Long.parseLong(check.getCheckResultId()));
                // 仅序列化本次改选流程的校验项
                item.setSnapshotJson(writeJson(objectMapper.valueToTree(check)));
                items.add(item);
            }
        }
        // 2. 按当前版本分批保存实际选用的流程
        updateSnapshotRows(batch, summary, items);
    }

    /**
     * 分批更新当前版本的快照明细
     *
     * 执行顺序：
     * 1. 按当前批次和版本分批更新传入的校验明细
     *
     * @param batch 当前批次
     * @param summary 当前版本
     * @param items 需要更新的明细
     */
    private void updateSnapshotRows(SysImpTmpBo batch, SnapshotSummary summary, List<SysImpTmpChkDetlBo> items) {
        for (int offset = 0; offset < items.size(); offset += WRITE_BATCH_SIZE) {
            excelImportCheckSnapshotMapper.editCheckItemList(batch.getId(), summary.getCheckVersion(),
                    items.subList(offset, Math.min(offset + WRITE_BATCH_SIZE, items.size())));
        }
    }

    /**
     * 分批回写原始导入行的校验状态
     *
     * 执行顺序：
     * 1. 按批次号分批写回原始行的校验状态，CRMW 同时更新凭证和主体字段
     *
     * @param impId 导入批次号
     * @param items 已完成校验的原始行
     * @param crmw true=同时回写 CRMW 凭证和主体字段，false=仅回写通用字段
     */
    public void saveSourceChecks(String impId, List<SysImpTmpDetlBo> items, boolean crmw) {
        for (int offset = 0; offset < items.size(); offset += WRITE_BATCH_SIZE) {
            excelImportCheckSnapshotMapper.editSourceItemCheckList(impId,
                    items.subList(offset, Math.min(offset + WRITE_BATCH_SIZE, items.size())), crmw);
        }
    }

    /**
     * 按实际勾选范围分批读取基金或股票原始来源行
     *
     * @param impId 导入批次号
     * @param sourceIds 本次提交涉及的来源主键
     * @return 按主键索引的有效来源行
     */
    public Map<Long, SysImpTmpDetlBo> queryAssetSourceItems(String impId, Set<Long> sourceIds) {
        List<Long> ids = new ArrayList<>(sourceIds);
        Map<Long, SysImpTmpDetlBo> sources = new HashMap<>();
        for (int offset = 0; offset < ids.size(); offset += QUERY_BATCH_SIZE) {
            excelImportCheckSnapshotMapper.queryAssetSourceItemList(impId,
                    ids.subList(offset, Math.min(offset + QUERY_BATCH_SIZE, ids.size())))
                    .forEach(item -> sources.put(item.getId(), item));
        }
        return sources;
    }

    /**
     * 将实际提交来源及调库日志引用分批回写到原始行
     *
     * @param impId 导入批次号
     * @param refs 原始行到首条成功调库日志的对应关系
     */
    public void saveAssetSubmittedSources(String impId, Map<Long, Long> refs) {
        List<Long> ids = new ArrayList<>(refs.keySet());
        for (int offset = 0; offset < ids.size(); offset += WRITE_BATCH_SIZE) {
            Map<Long, Long> part = new LinkedHashMap<>();
            for (Long id : ids.subList(offset, Math.min(offset + WRITE_BATCH_SIZE, ids.size()))) {
                part.put(id, refs.get(id));
            }
            if (excelImportCheckSnapshotMapper.editAssetSourceItemSaveList(impId, part) != part.size()) {
                throw new BizException("已提交的 Excel 来源行已变化，请重新校验");
            }
        }
    }

    /**
     * 分批标记已提交的原始导入行
     *
     * 执行顺序：
     * 1. 整理已成功提交的来源行 ID，按批次号分批标记提交成功
     *
     * @param impId 导入批次号
     * @param sourceIds 已成功提交的原始行 ID
     */
    public void saveSubmittedSources(String impId, Set<Long> sourceIds) {
        // 按主键分片标记已提交的来源行
        List<Long> ids = new ArrayList<>(sourceIds);
        for (int offset = 0; offset < ids.size(); offset += QUERY_BATCH_SIZE) {
            excelImportCheckSnapshotMapper.editSourceItemSaveList(impId,
                    ids.subList(offset, Math.min(offset + QUERY_BATCH_SIZE, ids.size())));
        }
    }

    /**
     * 批量清除取消或重新编辑后失效的校验结果
     *
     * 执行顺序：
     * 1. 有版本且该版本存在校验明细时，按批次、版本和主键范围删除明细
     *
     * @param batch 当前批次
     * @param summary 需失效的版本范围
     */
    public void removeSnapshot(SysImpTmpBo batch, SnapshotSummary summary) {
        if (summary != null && summary.getFirstResultId() > 0) {
            excelImportCheckSnapshotMapper.removeCheckItemList(batch.getId(), summary.getCheckVersion(),
                    summary.getFirstResultId(), summary.getLastResultId());
        }
    }

    /**
     * 读取逐项存储版本的汇总，旧的整包快照交由原业务读取
     *
     * 执行顺序：
     * 1. 判断批次结果是否为分页校验摘要，未校验或仍保存旧格式时返回 null
     * 2. 只读取批次摘要字段，摘要无法解析时要求重新校验
     *
     * @param mapper JSON 转换器
     * @param batch 当前批次
     * @return 当前校验摘要，批次未校验或使用旧格式时返回 null
     */
    public static SnapshotSummary readSummary(ObjectMapper mapper, SysImpTmpBo batch) {
        // 1. 识别保存了校验版本的批次摘要
        String json = batch.getResultJson();
        if (json == null || !json.startsWith("{\"checkVersion\":")) {
            return null;
        }
        try {
            // 2. 只读取校验版本和统计，提交回显字段交由各导入服务处理
            return mapper.readerFor(SnapshotSummary.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(json);
        } catch (JsonProcessingException e) {
            throw new BizException("校验结果摘要读取失败，请重新校验");
        }
    }

    /**
     * 核对页面仍在操作当前这次校验
     *
     * 执行顺序：
     * 1. 核对批次摘要和页面版本，没有摘要或版本不同则要求重新查看校验结果
     *
     * @param summary 当前批次版本
     * @param version 页面版本
     */
    public void requireVersion(SnapshotSummary summary, String version) {
        if (summary == null || !Objects.equals(summary.getCheckVersion(), version)) {
            throw new BizException("校验结果已更新，请重新查看校验结果");
        }
    }

    /**
     * 返回带校验项 ID 的单项快照
     *
     * 执行顺序：
     * 1. 读取一条校验快照并附上数据库中的校验项 ID，解析失败时要求重新校验
     *
     * @param item 校验明细
     * @return 单项快照及行标识
     */
    private ObjectNode toResultNode(SysImpTmpChkDetlBo item) {
        try {
            ObjectNode node = (ObjectNode) objectMapper.readTree(item.getSnapshotJson());
            node.put("checkResultId", item.getId().toString());
            return node;
        } catch (JsonProcessingException e) {
            throw new BizException("校验结果读取失败，请重新校验");
        }
    }

    /**
     * 为证券提交项应用服务器允许的候选流程
     *
     * 执行顺序：
     * 1. 在当前校验项的可选候选中按流程 ID、Key 和类型匹配，未命中时拒绝提交
     * 2. 复制原校验项并写入候选流程，选中标识使用候选项标识
     *
     * @param item 原服务器校验项
     * @param choice 页面改选的流程
     * @return 替换了流程字段的提交项
     */
    private SecurityPoolExcelImportCheckItemDto applySecurityFlowChoice(
            SecurityPoolExcelImportCheckItemDto item, ExcelImportCheckReq.FlowChoice choice) {
        // 1. 在原有可选候选中按流程身份匹配
        List<SecurityPoolExcelImportCheckItemDto.FlowOptionDto> options = item.getFlowOptions();
        if (options != null) {
            for (SecurityPoolExcelImportCheckItemDto.FlowOptionDto option : options) {
                if (option.isSelectable() && Objects.equals(option.getFlowId(), choice.getFlowId())
                        && Objects.equals(option.getFlowKey(), choice.getFlowKey())
                        && Objects.equals(option.getFlowType(), choice.getFlowType())) {
                    // 2. 复制校验项后应用改选，保留服务器原结果
                    SecurityPoolExcelImportCheckItemDto selected = objectMapper.convertValue(item, SecurityPoolExcelImportCheckItemDto.class);
                    selected.setFlowId(option.getFlowId());
                    selected.setFlowKey(option.getFlowKey());
                    selected.setFlowType(option.getFlowType());
                    selected.setSelectedFlowKey(option.getOptionKey());
                    return selected;
                }
            }
        }
        throw new BizException("所选流程不在当前校验候选中，请重新选择");
    }

    /**
     * 为CRMW提交项应用服务器允许的候选流程
     *
     * 执行顺序：
     * 1. 在当前校验项的可选候选中按流程 ID、Key 和类型匹配，未命中时拒绝提交
     * 2. 复制原校验项并写入候选流程，选中标识使用候选项标识
     *
     * @param item 原服务器校验项
     * @param choice 页面改选的流程
     * @return 替换了流程字段的提交项
     */
    private CrmwPoolExcelImportCheckItemDto applyCrmwFlowChoice(
            CrmwPoolExcelImportCheckItemDto item, ExcelImportCheckReq.FlowChoice choice) {
        // 1. 在原有可选候选中按流程身份匹配
        List<CrmwPoolExcelImportCheckItemDto.FlowOptionDto> options = item.getFlowOptions();
        if (options != null) {
            for (CrmwPoolExcelImportCheckItemDto.FlowOptionDto option : options) {
                if (option.isSelectable() && Objects.equals(option.getFlowId(), choice.getFlowId())
                        && Objects.equals(option.getFlowKey(), choice.getFlowKey())
                        && Objects.equals(option.getFlowType(), choice.getFlowType())) {
                    // 2. 复制校验项后应用改选，保留服务器原结果
                    CrmwPoolExcelImportCheckItemDto selected = objectMapper.convertValue(item, CrmwPoolExcelImportCheckItemDto.class);
                    selected.setFlowId(option.getFlowId());
                    selected.setFlowKey(option.getFlowKey());
                    selected.setFlowType(option.getFlowType());
                    selected.setSelectedFlowKey(option.getOptionKey());
                    return selected;
                }
            }
        }
        throw new BizException("所选流程不在当前校验候选中，请重新选择");
    }

    /**
     * 为基金提交项应用服务器允许的候选流程
     *
     * 执行顺序：
     * 1. 在当前校验项的可选候选中按流程 ID、Key 和类型匹配，未命中时拒绝提交
     * 2. 复制原校验项并填写选中的流程 ID、Key 和类型
     *
     * @param item 原服务器校验项
     * @param choice 页面改选的流程
     * @return 替换了流程字段的提交项
     */
    private FundPoolExcelImportCheckItemDto applyFundFlowChoice(
            FundPoolExcelImportCheckItemDto item, ExcelImportCheckReq.FlowChoice choice) {
        // 1. 在原有可选候选中按流程身份匹配
        List<FundAdjustCheckDto.FlowOption> options = item.getFlowOptions();
        if (options != null) {
            for (FundAdjustCheckDto.FlowOption option : options) {
                if (option.isSelectable() && Objects.equals(option.getFlowId(), choice.getFlowId())
                        && Objects.equals(option.getFlowKey(), choice.getFlowKey())
                        && Objects.equals(option.getFlowType(), choice.getFlowType())) {
                    // 2. 复制校验项后应用改选，保留服务器原结果
                    FundPoolExcelImportCheckItemDto selected = objectMapper.convertValue(item, FundPoolExcelImportCheckItemDto.class);
                    selected.setSelectedFlowId(option.getFlowId());
                    selected.setSelectedFlowKey(option.getFlowKey());
                    selected.setSelectedFlowType(option.getFlowType());
                    return selected;
                }
            }
        }
        throw new BizException("所选流程不在当前校验候选中，请重新选择");
    }

    /**
     * 为股票提交项应用服务器允许的候选流程
     *
     * 执行顺序：
     * 1. 在当前校验项的可选候选中按流程 ID、Key 和类型匹配，未命中时拒绝提交
     * 2. 复制原校验项并填写选中的流程 ID、Key 和类型
     *
     * @param item 原服务器校验项
     * @param choice 页面改选的流程
     * @return 替换了流程字段的提交项
     */
    private StockPoolExcelImportCheckItemDto applyStockFlowChoice(
            StockPoolExcelImportCheckItemDto item, ExcelImportCheckReq.FlowChoice choice) {
        // 1. 在原有可选候选中按流程身份匹配
        List<StockAdjustCheckDto.FlowOption> options = item.getFlowOptions();
        if (options != null) {
            for (StockAdjustCheckDto.FlowOption option : options) {
                if (option.isSelectable() && Objects.equals(option.getFlowId(), choice.getFlowId())
                        && Objects.equals(option.getFlowKey(), choice.getFlowKey())
                        && Objects.equals(option.getFlowType(), choice.getFlowType())) {
                    // 2. 复制校验项后应用改选，保留服务器原结果
                    StockPoolExcelImportCheckItemDto selected = objectMapper.convertValue(item, StockPoolExcelImportCheckItemDto.class);
                    selected.setSelectedFlowId(option.getFlowId());
                    selected.setSelectedFlowKey(option.getFlowKey());
                    selected.setSelectedFlowType(option.getFlowType());
                    return selected;
                }
            }
        }
        throw new BizException("所选流程不在当前校验候选中，请重新选择");
    }

    /**
     * 序列化单项快照或批次摘要
     *
     * 执行顺序：
     * 1. 将校验项或批次摘要写成 JSON，转换失败时提示重新校验
     *
     * @param value 需保存的内容
     * @return 数据库使用的 JSON
     */
    private String writeJson(JsonNode value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new BizException("保存校验结果失败，请重新校验");
        }
    }

    /**
     * 当前校验版本的范围和计数，保存在原批次结果字段
     */
    @Data
    @JsonPropertyOrder({"checkVersion"})
    public static class SnapshotSummary {

        /** 校验版本 */
        private String checkVersion;

        /** 当前校验实际写入的最小 ID */
        private long firstResultId;

        /** 当前校验实际写入的最大 ID */
        private long lastResultId;

        /** 可调整项数 */
        private int checkPassCount;

        /** 不可调整项数 */
        private int checkFailCount;

        /** 可调整的流程主项数 */
        private int checkPrimaryCount;

        /** 有可调整项携带提示 */
        private boolean hasAdjustTips;

        /** 仍需选择流程的主项 ID */
        private List<String> missingFlowIds = new ArrayList<>();

        /** 证券和主体新快照的状态分页索引，仅保存在服务端 */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private SecurityCheckPageIndex securityPageIndex;
    }
}
