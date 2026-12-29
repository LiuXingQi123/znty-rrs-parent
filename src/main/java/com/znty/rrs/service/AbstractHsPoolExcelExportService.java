package com.znty.rrs.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.znty.rrs.common.enums.HsMarketCode;
import com.znty.rrs.entity.bo.SysScheduledTaskBo;
import com.znty.rrs.entity.commonfile.CommonFileDto;
import com.znty.rrs.entity.schedule.HsPoolExportPoolDto;
import com.znty.rrs.entity.schedule.HsPoolExportRowDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.HsPoolExcelExportMapper;
import com.znty.rrs.mapper.ScheduledTaskMapper;
import com.znty.rrs.schedule.RrsScheduledTask;
import com.znty.rrs.schedule.ScheduledTaskResult;
import com.znty.rrs.schedule.TaskDetailLog;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;

import javax.annotation.Resource;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 提供恒生池定时导出 Excel 的共用处理
 *
 * 统一承载三个恒生池导出任务的参数解析、池范围处理、市场转换、工作簿生成和文件备份
 * 1. 全量任务按当前生效池状态导出，普通证券按任务配置决定是否排除主档状态为 D 的数据
 * 2. 增量任务主查询按 export_flag 导出未导出记录，并按 repeatExportDays 重复导出临时代码变动、新发债上市及 CRMW 在池记录
 * 3. 所有任务按叶子池生成 Sheet，支持空池 Sheet、恒生池名称拆分和同名 Sheet 合并
 * 4. 主文件按日期分目录并使用固定名称，每次执行同步备份至 bak 目录，定时增量主文件成功后回填实际写入 Excel 行的 export_flag=1
 */
public abstract class AbstractHsPoolExcelExportService implements RrsScheduledTask {
    /** 统一证券市场查询组件 */
    @Resource
    private SecurityMarketService securityMarketService;

    /** JSON 参数解析组件 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** Excel 固定表头，与老系统恒生定时导出格式一致 */
    private static final String[] TITLES = {"证券名称", "证券代码", "操作类型", "市场名称", "备注"};

    /** Excel 每列固定宽度，单位为字符 */
    private static final int COLUMN_WIDTH = 25;

    /** 流式工作簿在内存中保留的行数 */
    private static final int ROW_ACCESS_WINDOW_SIZE = 500;

    /** 默认保留没有数据的投资池 Sheet */
    private static final boolean DEFAULT_EXPORT_EMPTY_POOL = true;

    /** 是否导出恒生池名称为空的池的参数名 */
    private static final String EXPORT_POOL_WITHOUT_HS_NAME = "exportPoolWithoutHsName";

    /** 默认只导出配置了恒生池名称的池 */
    private static final boolean DEFAULT_EXPORT_POOL_WITHOUT_HS_NAME = false;

    /** 增量导出重复导出回溯天数参数名 */
    private static final String REPEAT_EXPORT_DAYS = "repeatExportDays";

    /** 增量导出默认重复导出回溯天数（14 天） */
    private static final int DEFAULT_REPEAT_EXPORT_DAYS = 14;

    /** 回填 ip_adjust_log.export_flag 的每批 ID 数量上限 */
    private static final int EXPORT_FLAG_BATCH_SIZE = 500;

    /** CRMW 凭证导出时固定使用的恒生市场编码 */
    private static final String CRMW_EXPORT_MARKET_CODE = "300";

    /** 上市日期比较格式（与 rrs_securityinfo.list_date 一致） */
    private static final DateTimeFormatter LIST_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 北京时区，用于按自然日零点计算重复导出起始时间 */
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");

    /** 恒生池 Excel 默认导出目录 */
    @Value("${rrs.hs-pool-export.storage-path:D:/uploads/znty_rrs/hs-pool-export}")
    private String defaultOutputDir;

    /** 恒生池 Excel 导出数据访问组件 */
    @Resource
    private HsPoolExcelExportMapper hsPoolExcelExportMapper;

    /** 定时任务配置与执行历史数据访问组件 */
    @Resource
    private ScheduledTaskMapper scheduledTaskMapper;

    /**
     * 返回配置页预填的扩展参数，null 表示继承系统配置或待填写
     *
     * 执行顺序：
     * 1. 写入默认扫描池、空池导出开关、无恒生名配置及系统导出目录选项
     * 2. 增量任务另外预填默认重复导出天数（14 天），返回配置页预填参数
     *
     * @return 任务扩展参数的默认值映射
     */
    @Override
    public Map<String, Object> getParamDefaults() {
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("poolIds", Collections.emptyList());
        defaults.put("exportEmptyPool", DEFAULT_EXPORT_EMPTY_POOL);
        defaults.put(EXPORT_POOL_WITHOUT_HS_NAME, DEFAULT_EXPORT_POOL_WITHOUT_HS_NAME);
        defaults.put("outputDir", null);
        if (isIncrement()) {
            defaults.put(REPEAT_EXPORT_DAYS, DEFAULT_REPEAT_EXPORT_DAYS);
        }
        return defaults;
    }

    /**
     * 判断当前任务是否为增量导出
     *
     * @return true=增量导出，false=全量导出
     */
    protected abstract boolean isIncrement();

    /**
     * 判断全量任务是否包含已到期普通证券
     *
     * 执行顺序：
     * 1. 按此任务的固定设置返回 false，表示全量导出排除已到期普通证券
     *
     * @return true=全量导出包含已到期普通证券，false=全量导出排除已到期普通证券
     */
    protected boolean includeExpiredForFullExport() {
        return false;
    }

    /**
     * 获取导出文件名前缀
     *
     * @return 文件名前缀
     */
    protected abstract String filePrefix();

    /**
     * 按页面指定条件生成恒生格式 Excel（默认不限制 export_flag、重复导出天数 14），不写服务器目录且不回填 export_flag
     *
     * 执行顺序：
     * 1. 委托给支持 export_flag 与重复导出天数控制的手动导出重载方法
     *
     * @param poolIds 指定叶子投资池；为空时导出全部叶子池
     * @param startTime 增量开始时间；全量模式仅用于参数统一
     * @param endTime 增量结束时间和文件时间
     * @return 可供前端下载的 Excel 文件
     * @throws Exception 查询或工作簿生成失败
     */
    public CommonFileDto exportManual(List<Long> poolIds, Date startTime, Date endTime) throws Exception {
        return exportManual(poolIds, startTime, endTime, false, DEFAULT_REPEAT_EXPORT_DAYS);
    }

    /**
     * 按页面指定条件生成恒生格式 Excel，不写服务器目录且不回填 export_flag
     *
     * 执行顺序：
     * 1. 查询导出投资池列表
     * 2. 按页面指定条件生成恒生格式 Excel，保留空池和恒生池名称为空的池
     * 3. 返回 Base64 编码的 Excel 文件供前端下载
     *
     * @param poolIds 指定叶子投资池；为空时导出全部叶子池
     * @param startTime 增量开始时间；全量模式仅用于参数统一
     * @param endTime 增量结束时间和文件时间
     * @param onlyUnexported 增量主查询是否仅查未导出记录（export_flag IS NULL OR export_flag <> 1）
     * @param repeatExportDays 重复导出回溯天数，填负数关闭重复导出
     * @return 可供前端下载的 Excel 文件
     * @throws Exception 查询或工作簿生成失败
     */
    public CommonFileDto exportManual(List<Long> poolIds, Date startTime, Date endTime,
                                      boolean onlyUnexported, int repeatExportDays) throws Exception {
        List<HsPoolExportPoolDto> pools = hsPoolExcelExportMapper.queryExportPoolList(poolIds);
        TaskDetailLog detail = new TaskDetailLog();
        SXSSFWorkbook workbook = new SXSSFWorkbook(ROW_ACCESS_WINDOW_SIZE);
        workbook.setCompressTempFiles(true);
        try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            // 1. 手动导出保留空池和恒生池名称为空的池，不回填 export_flag
            populateWorkbook(workbook, pools, startTime, endTime, onlyUnexported, repeatExportDays,
                    true, true, detail);
            workbook.write(outputStream);
            byte[] bytes = outputStream.toByteArray();
            CommonFileDto result = new CommonFileDto();
            result.setFileName(filePrefix() + "_" + new SimpleDateFormat("yyyyMMdd_HHmmss").format(endTime) + ".xlsx");
            result.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            result.setFileSize((long) bytes.length);
            result.setContentBase64(Base64.getEncoder().encodeToString(bytes));
            return result;
        } finally {
            try {
                workbook.close();
            } finally {
                workbook.dispose();
            }
        }
    }

    /**
     * 执行恒生池 Excel 导出任务
     *
     * 执行顺序：
     * 1. 读取任务名称和扩展参数，确定池范围、名称和空池规则、目录及重复导出天数
     * 2. 按叶子池批量查询数据（增量主查询按 export_flag 过滤，并按 repeatExportDays 叠加 3 类重复导出）
     * 3. 生成恒生格式 Excel，写入临时文件、同步备份至 bak 并原子替换主文件
     * 4. 增量任务在主文件替换成功后分批回填实际写入 Excel 行的来源日志 export_flag=1，记录日志并返回任务结果
     *
     * @return 定时任务执行结果
     */
    @Override
    public ScheduledTaskResult execute() {
        Date startTime = new Date();
        long beginTime = System.currentTimeMillis();
        TaskDetailLog detail = new TaskDetailLog();
        String taskName = getTaskCode();
        try {
            SysScheduledTaskBo taskConfig = scheduledTaskMapper.queryTaskByCode(getTaskCode());
            taskName = taskConfig == null || !StringUtils.hasText(taskConfig.getTaskName())
                    ? getTaskCode() : taskConfig.getTaskName();
            // 1. 解析当前任务的池范围、空池、目录和重复导出天数参数
            ExportParams params = parseParams(taskConfig);
            detail.line("任务开始：【" + taskName + "】");
            String poolScope = params.poolIds == null || params.poolIds.isEmpty()
                    ? "全部叶子池" : params.poolIds.toString();
            if (isIncrement()) {
                detail.line("扫描条件：poolIds=" + poolScope
                        + "；主查询=ip_adjust_log(is_deleted=0, audit_status=20, adjust_mode IN (调入,调出), export_flag IS NULL OR <> 1)"
                        + "；重复导出天数=" + (params.repeatExportDays >= 0 ? params.repeatExportDays : "已关闭"));
            } else {
                detail.line("扫描条件：poolIds=" + poolScope
                        + "；ip_pool_status/ip_pool_status_crmw.is_deleted=0、audit_status=20、"
                        + "category_type!=company；普通证券包含已到期（主档状态为 D）=" + includeExpiredForFullExport());
            }
            // 2. 预留增量任务交易日过滤入口，交易日数据源和非交易日策略确认后再启用
            if (isIncrement() && shouldSkipByTradeDay(startTime)) {
                detail.line("INFO", "当前日期不满足交易日执行条件，本次增量导出不执行");
                return ScheduledTaskResult.failure(getTaskCode(), taskName, "交易日校验未通过，增量导出未执行", startTime,
                        System.currentTimeMillis() - beginTime, detail.build());
            }
            // 3. 按参数筛选叶子池；未指定 poolIds 时查询全部叶子池
            List<HsPoolExportPoolDto> pools = hsPoolExcelExportMapper.queryExportPoolList(params.poolIds);
            // 4. 解析并创建按执行日期划分的绝对导出目录
            Path outputDir = resolveOutputDir(params.outputDir, startTime);
            // 5. 逐池生成恒生 Excel，写入主文件并同步备份至 bak 目录，成功后增量任务回填 export_flag=1
            ExportResult result = writeWorkbook(pools, startTime, params, outputDir, detail);
            String scope = isIncrement() ? "增量" : "全量";
            detail.line("INFO", scope + "导出完成，文件=" + result.filePath
                    + "，历史备份=" + result.backupPath
                    + "，Sheet=" + result.sheetCount + "，证券行=" + result.rowCount
                    + (isIncrement() ? "，回填export_flag=" + result.updatedFlagCount : ""));
            return ScheduledTaskResult.success(getTaskCode(), taskName, scope + "导出完成：" + result.filePath,
                    result.rowCount, startTime, System.currentTimeMillis() - beginTime, detail.build());
        } catch (Exception e) {
            detail.line("ERROR", "导出失败：" + e.getMessage());
            return ScheduledTaskResult.failure(getTaskCode(), taskName, "导出失败：" + e.getMessage(), startTime,
                    System.currentTimeMillis() - beginTime, detail.build());
        }
    }

    /**
     * 按北京时间自然日零点往前推指定天数计算重复导出开始时间
     *
     * 执行顺序：
     * 1. 将当前执行时间转为北京时区日期，减去 days 天后取当天 00:00:00
     *
     * @param executeTime 本次任务开始时间
     * @param days 回溯天数（非负整数，0 表示当天 00:00:00）
     * @return 回溯起始时间
     */
    private Date resolveLookbackStartTime(Date executeTime, int days) {
        return Date.from(executeTime.toInstant()
                .atZone(SHANGHAI_ZONE)
                .toLocalDate()
                .minusDays(days)
                .atStartOfDay(SHANGHAI_ZONE)
                .toInstant());
    }

    /**
     * 按北京时间自然日往前推指定天数计算上市日期下界（yyyyMMdd）
     *
     * 执行顺序：
     * 1. 将当前执行时间转为北京时区日期，减去 days 天后格式化为 yyyyMMdd
     *
     * @param executeTime 本次任务开始时间
     * @param days 回溯天数（非负整数）
     * @return yyyyMMdd 格式的上市日期下界
     */
    private String resolveListDateCutoff(Date executeTime, int days) {
        LocalDate cutoffDate = executeTime.toInstant()
                .atZone(SHANGHAI_ZONE)
                .toLocalDate()
                .minusDays(days);
        return cutoffDate.format(LIST_DATE_FORMATTER);
    }

    /**
     * 判断本次增量任务是否应因交易日条件跳过
     *
     * 执行顺序：
     * 1. 查询当前执行时间对应的交易日列表，无数据时继续导出
     * 2. 交易日列表没有执行当天时跳过本轮导出
     *
     * @param executeTime 本次任务开始时间
     * @return true=按任务的交易日条件跳过本轮导出，false=继续本轮导出
     */
    private boolean shouldSkipByTradeDay(Date executeTime) {
        // 1. 查询结果为空表示交易日过滤尚未启用，本次不做拦截
        List<Date> tradeDays = queryTradeDayList(executeTime);
        if (tradeDays == null || tradeDays.isEmpty()) {
            return false;
        }
        String executeDate = new SimpleDateFormat("yyyyMMdd").format(executeTime);
        for (Date tradeDay : tradeDays) {
            if (tradeDay != null && executeDate.equals(new SimpleDateFormat("yyyyMMdd").format(tradeDay))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 查询用于校验的交易日日期
     *
     * 执行顺序：
     * 1. 返回空列表
     *
     * @param executeTime 本次任务开始时间
     * @return 交易日日期；当前返回空集合，表示暂不启用交易日过滤
     */
    protected List<Date> queryTradeDayList(Date executeTime) {
        // 1. TODO 待确认交易日数据源、查询异常处理和非交易日强制执行配置后接入正式查询
        return Collections.emptyList();
    }

    /**
     * 批量查询多个投资池本次应导出的证券或调库事件，并按投资池分组
     *
     * 执行顺序：
     * 1. 目标池列表为空时直接返回空映射，避免无意义查询
     * 2. 全量模式查当前在池状态；增量模式先查主查询记录
     * 3. 增量模式在 repeatExportDays >= 0 时追加临时代码变动、新发债上市、CRMW 在池三类重复导出并按池+代码+操作类型去重
     * 4. 一次性批量查询所有涉及证券的原始市场并回填，按所属投资池 ID 分组返回
     *
     * @param poolIds 目标投资池 ID 列表
     * @param windowStart 审核时间下界（定时增量传 null）
     * @param endTime 审核时间上界（定时增量传 null）
     * @param onlyUnexported 增量主查询是否限定 export_flag IS NULL OR != 1
     * @param repeatExportDays 重复导出回溯天数（填负数关闭重复导出）
     * @param detail 任务过程日志
     * @return 按投资池 ID 分组的待导出数据
     */
    private Map<Long, List<HsPoolExportRowDto>> queryRowsByPoolIds(List<Long> poolIds, Date windowStart,
                                                                   Date endTime, boolean onlyUnexported,
                                                                   int repeatExportDays,
                                                                   TaskDetailLog detail) {
        if (poolIds == null || poolIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<HsPoolExportRowDto> rows;
        if (!isIncrement()) {
            // 1. 全量模式查询当前在池有效记录
            rows = hsPoolExcelExportMapper.queryFullExportRowList(poolIds, includeExpiredForFullExport());
        } else {
            // 2. 增量主查询（保留全部调入/调出事件）
            rows = new ArrayList<>();
            List<HsPoolExportRowDto> mainRows = hsPoolExcelExportMapper.queryIncrementMainRowList(
                    poolIds, windowStart, endTime, onlyUnexported);
            Set<String> seenKeys = new HashSet<>();
            int mainCount = 0;
            if (mainRows != null) {
                for (HsPoolExportRowDto row : mainRows) {
                    rows.add(row);
                    mainCount++;
                    seenKeys.add(buildRepeatDedupKey(row));
                }
            }
            // 3. repeatExportDays >= 0 时执行 3 类重复导出并去重
            int tempCount = 0;
            int newBondCount = 0;
            int crmwCount = 0;
            if (repeatExportDays >= 0) {
                Date referenceTime = endTime != null ? endTime : new Date();
                // 计算重复导出时间下界和上市日期下界
                Date repeatStartTime = resolveLookbackStartTime(referenceTime, repeatExportDays);
                String listDateCutoff = resolveListDateCutoff(referenceTime, repeatExportDays);
                // 依次追加三类重复导出行并按池+代码+操作类型去重
                tempCount = appendDeduplicatedRows(rows, seenKeys,
                        hsPoolExcelExportMapper.queryIncrementTempChangedRowList(poolIds, repeatStartTime));
                newBondCount = appendDeduplicatedRows(rows, seenKeys,
                        hsPoolExcelExportMapper.queryIncrementNewBondRowList(poolIds, listDateCutoff));
                crmwCount = appendDeduplicatedRows(rows, seenKeys,
                        hsPoolExcelExportMapper.queryIncrementCrmwLatestRowList(poolIds, repeatStartTime));
            }
            detail.line("INFO", "增量查询统计：主查询=" + mainCount
                    + "，临时代码变动=" + tempCount
                    + "，新发债上市=" + newBondCount
                    + "，CRMW在池=" + crmwCount
                    + "，合并后=" + rows.size());
        }
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyMap();
        }
        // 4. 一次性批量查询所有涉及证券的原始市场并回填
        List<String> codes = new ArrayList<>(rows.size());
        for (HsPoolExportRowDto row : rows) {
            codes.add(row.getSecurityCode());
        }
        Map<String, String> markets = securityMarketService.queryRawMarketCodeMap(codes);
        // 5. 按所属投资池 ID 分组
        Map<Long, List<HsPoolExportRowDto>> rowsByPoolId = new HashMap<>();
        for (HsPoolExportRowDto row : rows) {
            row.setMarketCode(markets.get(row.getSecurityCode()));
            rowsByPoolId.computeIfAbsent(row.getPoolId(), key -> new ArrayList<>()).add(row);
        }
        return rowsByPoolId;
    }

    /**
     * 按池、证券代码和操作类型去重追加重复导出记录
     *
     * 执行顺序：
     * 1. 候选列表为空时直接返回 0
     * 2. 逐条生成去重键，未出现过的记录追加到目标集合并计数
     *
     * @param target 目标结果集合
     * @param seenKeys 已存在记录键集合
     * @param candidates 待追加的重复导出候选行
     * @return 实际追加的新增行数
     */
    private int appendDeduplicatedRows(List<HsPoolExportRowDto> target, Set<String> seenKeys,
                                       List<HsPoolExportRowDto> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return 0;
        }
        int added = 0;
        for (HsPoolExportRowDto row : candidates) {
            // 按池+代码+操作类型去重，避免重复写入同一份工作簿
            if (seenKeys.add(buildRepeatDedupKey(row))) {
                target.add(row);
                added++;
            }
        }
        return added;
    }

    /**
     * 生成重复导出合并去重键
     *
     * 执行顺序：
     * 1. 用竖线拼接投资池 ID、证券代码、操作类型和 CRMW 凭证标识
     *
     * @param row 导出原始行
     * @return poolId|securityCode|operationType|crmwCredential
     */
    private String buildRepeatDedupKey(HsPoolExportRowDto row) {
        return row.getPoolId() + "|" + emptyIfNull(row.getSecurityCode()) + "|" + emptyIfNull(row.getOperationType())
                + "|" + Boolean.TRUE.equals(row.getCrmwCredential());
    }

    /**
     * 解析任务扩展参数
     *
     * 执行顺序：
     * 1. 先设置默认导出目录和开关，扩展参数未配置时直接使用默认值
     * 2. 有扩展参数时将其解析为 JSON 对象
     * 3. 读取自定义导出目录、空池导出开关和无恒生池名称导出开关，后者须配置布尔值
     * 4. 解析可选的叶子投资池 ID 数组
     * 5. 解析可选的重复导出回溯天数（缺省或 null 默认 14，填负数关闭重复导出）
     *
     * @param taskConfig 当前任务配置
     * @return 规范化导出参数
     * @throws Exception JSON 解析失败
     */
    private ExportParams parseParams(SysScheduledTaskBo taskConfig) throws Exception {
        // 1. 先设置默认导出目录和开关，扩展参数未配置时直接使用默认值
        ExportParams params = new ExportParams();
        params.outputDir = defaultOutputDir;
        if (taskConfig == null || !StringUtils.hasText(taskConfig.getParamJson())) {
            return params;
        }
        // 2. 有扩展参数时将其解析为 JSON 对象
        JsonNode node = OBJECT_MAPPER.readTree(taskConfig.getParamJson());
        if (!node.isObject()) {
            throw new BizException("任务参数必须是 JSON 对象");
        }
        // 3. 读取自定义导出目录、空池导出开关和无恒生池名称导出开关，后者须配置布尔值
        if (node.hasNonNull("outputDir") && StringUtils.hasText(node.get("outputDir").asText())) {
            params.outputDir = node.get("outputDir").asText().trim();
        }
        if (node.has("exportEmptyPool") && !node.get("exportEmptyPool").isNull()) {
            params.exportEmptyPool = node.get("exportEmptyPool").asBoolean(DEFAULT_EXPORT_EMPTY_POOL);
        }
        JsonNode exportPoolWithoutHsName = node.get(EXPORT_POOL_WITHOUT_HS_NAME);
        if (exportPoolWithoutHsName != null) {
            if (!exportPoolWithoutHsName.isBoolean()) {
                throw new BizException("exportPoolWithoutHsName 必须为布尔值 true 或 false");
            }
            params.exportPoolWithoutHsName = exportPoolWithoutHsName.booleanValue();
        }
        // 4. 解析可选的叶子投资池 ID 数组
        params.poolIds = parsePoolIds(node.get("poolIds"));
        // 5. 配置了重复导出天数时校验整数格式，未配置或 null 默认 14 天
        JsonNode repeatExportDaysNode = node.get(REPEAT_EXPORT_DAYS);
        if (repeatExportDaysNode != null && !repeatExportDaysNode.isNull()) {
            if (!repeatExportDaysNode.isIntegralNumber() || !repeatExportDaysNode.canConvertToInt()) {
                throw new BizException("repeatExportDays 必须为整数，例如 14 或 -1");
            }
            params.repeatExportDays = repeatExportDaysNode.intValue();
        }
        return params;
    }

    /**
     * 解析投资池 ID 数组
     *
     * 执行顺序：
     * 1. 检查poolIds 必须使用数组格式，例如 [15,16]
     * 2. 解析投资池 ID 数组
     *
     * @param poolIdsNode poolIds JSON 节点
     * @return 投资池 ID；未配置或空数组时返回 null
     */
    private List<Long> parsePoolIds(JsonNode poolIdsNode) {
        if (poolIdsNode == null || poolIdsNode.isNull()) {
            return null;
        }
        if (!poolIdsNode.isArray()) {
            throw new BizException("poolIds 必须使用数组格式，例如 [15,16]");
        }
        List<Long> poolIds = new ArrayList<>();
        for (JsonNode poolIdNode : poolIdsNode) {
            if (!poolIdNode.canConvertToLong()) {
                throw new BizException("poolIds 只能包含数字 ID");
            }
            poolIds.add(poolIdNode.asLong());
        }
        return poolIds.isEmpty() ? null : poolIds;
    }

    /**
     * 解析并创建“根目录/执行日期”导出目录
     *
     * 执行顺序：
     * 1. 把导出根目录转为规范化的绝对路径
     * 2. 追加本次执行日期，创建目录并返回该路径
     *
     * @param outputDir 配置的导出根目录
     * @param startTime 本次执行开始时间
     * @return 已创建的日期目录
     * @throws Exception 目录创建失败
     */
    private Path resolveOutputDir(String outputDir, Date startTime) throws Exception {
        Path rootPath = Paths.get(outputDir).toAbsolutePath().normalize();
        Path datePath = rootPath.resolve(new SimpleDateFormat("yyyyMMdd").format(startTime)).normalize();
        Files.createDirectories(datePath);
        return datePath;
    }

    /**
     * 按投资池生成流式 Excel 工作簿，同名 Sheet 合并追加，并在增量主文件替换成功后回填 export_flag
     *
     * 执行顺序：
     * 1. 创建压缩临时文件的流式工作簿，按池填充工作表并合并同名表
     * 2. 将工作簿先写入临时文件，同步备份到 bak 目录后再替换主文件
     * 3. 增量任务在主文件替换成功后按批回填实际写入 Excel 行的来源日志 export_flag=1，最后清理临时资源
     *
     * @param pools 待处理叶子投资池
     * @param executeTime 本次任务开始时间
     * @param params 任务导出参数
     * @param outputDir 按日期划分的绝对导出目录
     * @param detail 任务过程日志
     * @return 工作簿写入结果
     * @throws Exception 文件写入失败
     */
    private ExportResult writeWorkbook(List<HsPoolExportPoolDto> pools, Date executeTime,
                                       ExportParams params, Path outputDir,
                                       TaskDetailLog detail) throws Exception {
        SXSSFWorkbook workbook = new SXSSFWorkbook(ROW_ACCESS_WINDOW_SIZE);
        workbook.setCompressTempFiles(true);
        try {
            // 1. 按导出参数逐池写入数据并记录跳过原因（定时增量主查询限定未导出，并传入重复导出天数）
            WorkbookSummary summary = populateWorkbook(workbook, pools, null, executeTime, isIncrement(),
                    params.repeatExportDays, params.exportEmptyPool, params.exportPoolWithoutHsName, detail);
            Path filePath = outputDir.resolve(filePrefix() + ".xlsx");
            Path temporaryPath = Files.createTempFile(outputDir, filePrefix() + "_", ".tmp");
            try {
                // 2. 先完整写入新工作簿，生成失败时保留当天已有的主文件
                try (OutputStream outputStream = Files.newOutputStream(temporaryPath)) {
                    workbook.write(outputStream);
                }
                // 3. 将本次生成的工作簿同步备份至 bak 目录，同一秒的备份重名时追加序号
                Path backupDir = Files.createDirectories(outputDir.resolve("bak"));
                String historyStem = filePrefix() + "_"
                        + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
                Path historyPath = backupDir.resolve(historyStem + ".xlsx");
                for (int suffix = 1; Files.exists(historyPath); suffix++) {
                    historyPath = backupDir.resolve(historyStem + "_" + suffix + ".xlsx");
                }
                Files.copy(temporaryPath, historyPath);
                String backupPath = historyPath.toString();
                // 4. 用新工作簿替换固定名称的主文件
                Files.move(temporaryPath, filePath, StandardCopyOption.REPLACE_EXISTING);
                // 5. 增量任务在主文件替换成功后按每批 500 条回填实际写入 Excel 行的来源日志 export_flag=1
                int updatedFlagCount = isIncrement() ? updateExportFlagsInBatches(summary.exportedAdjustLogIds) : 0;
                // TODO 后续接入公司 FTP 配置，将主文件上传至恒生接收目录
                return new ExportResult(filePath.toString(), backupPath, summary.sheetCount,
                        summary.rowCount, updatedFlagCount);
            } finally {
                Files.deleteIfExists(temporaryPath);
            }
        } finally {
            try {
                workbook.close();
            } finally {
                workbook.dispose();
            }
        }
    }

    /**
     * 按每批 500 条回填实际写入 Excel 的增量记录来源调库日志 export_flag=1
     *
     * 执行顺序：
     * 1. ID 列表为空时直接返回 0
     * 2. 按每批 500 条拆分并调用 Mapper 批量更新，累加更新条数
     *
     * @param adjustLogIds 待回填的调库日志 ID 列表
     * @return 实际更新的记录数
     */
    private int updateExportFlagsInBatches(List<Long> adjustLogIds) {
        if (adjustLogIds == null || adjustLogIds.isEmpty()) {
            return 0;
        }
        int updated = 0;
        for (int offset = 0; offset < adjustLogIds.size(); offset += EXPORT_FLAG_BATCH_SIZE) {
            List<Long> batch = adjustLogIds.subList(offset, Math.min(offset + EXPORT_FLAG_BATCH_SIZE, adjustLogIds.size()));
            updated += hsPoolExcelExportMapper.updateAdjustLogExportFlag(batch);
        }
        return updated;
    }

    /**
     * 查询各投资池并写入工作簿
     *
     * 执行顺序：
     * 1. 按导出设置先过滤掉未配置恒生池名称的投资池并收集目标池 ID
     * 2. 一次性批量查询全部目标池的导出记录与市场并按池分组
     * 3. 遍历目标池按设置跳过空池，解析工作表名称，新建工作表时写入固定表头并设置列宽，同名工作表合并数据
     * 4. 写入记录并累计行数，全量去重，增量保留同一证券的多次调库事件
     * 5. 没有生成任何工作表时创建带表头的空池工作表
     *
     * @param workbook 工作簿
     * @param pools 待处理叶子投资池
     * @param windowStart 审核时间下界（定时增量传 null）
     * @param endTime 审核时间上界或执行基准时间
     * @param onlyUnexported 增量主查询是否限定 export_flag IS NULL OR <> 1
     * @param repeatExportDays 重复导出回溯天数（填负数关闭重复导出）
     * @param exportEmptyPool 是否为没有可导出记录的池保留工作表
     * @param exportPoolWithoutHsName 是否导出未配置恒生池名称的投资池
     * @param detail 任务过程日志
     * @return 导出工作簿中的工作表数、写入的总行数及主查询待回填日志 ID
     */
    private WorkbookSummary populateWorkbook(SXSSFWorkbook workbook, List<HsPoolExportPoolDto> pools,
                                               Date windowStart, Date endTime, boolean onlyUnexported,
                                               int repeatExportDays, boolean exportEmptyPool,
                                               boolean exportPoolWithoutHsName, TaskDetailLog detail) {
        int rowCount = 0;
        Map<String, Sheet> sheets = new HashMap<>();
        Map<String, String> sheetOwners = new HashMap<>();
        Set<Long> exportedAdjustLogIds = new LinkedHashSet<>();
        // 1. 先过滤出本次需要导出的投资池并收集池 ID
        List<HsPoolExportPoolDto> targetPools = new ArrayList<>();
        List<Long> targetPoolIds = new ArrayList<>();
        for (HsPoolExportPoolDto pool : pools) {
            if (!exportPoolWithoutHsName && !StringUtils.hasText(pool.getHsPoolName())) {
                detail.line("INFO", "投资池 " + pool.getPoolId() + "-" + pool.getPoolName()
                        + "：恒生池名称为空，已跳过导出");
                continue;
            }
            targetPools.add(pool);
            targetPoolIds.add(pool.getPoolId());
        }
        // 2. 一次性批量查询全部目标池的导出记录和市场，避免逐池循环查库
        Map<Long, List<HsPoolExportRowDto>> rowsByPoolId = queryRowsByPoolIds(
                targetPoolIds, windowStart, endTime, onlyUnexported, repeatExportDays, detail);
        for (HsPoolExportPoolDto pool : targetPools) {
            List<HsPoolExportRowDto> poolRows = rowsByPoolId.get(pool.getPoolId());
            if (!exportEmptyPool && (poolRows == null || poolRows.isEmpty())) {
                detail.line("INFO", "投资池 " + pool.getPoolId() + "-" + pool.getPoolName() + " 为空，已跳过 Sheet");
                continue;
            }
            // 3. 解析工作表名称，新建工作表时写入固定表头并设置列宽，同名工作表合并数据
            for (String sheetName : resolveSheetNames(pool)) {
                String sheetKey = sheetName.toLowerCase(Locale.ROOT);
                Sheet sheet = sheets.get(sheetKey);
                if (sheet == null) {
                    sheet = workbook.createSheet(sheetName);
                    sheets.put(sheetKey, sheet);
                    sheetOwners.put(sheetKey, pool.getPoolId() + "-" + pool.getPoolName());
                    // 新建 Sheet 时写入固定表头并设置列宽
                    createHeader(sheet);
                } else {
                    detail.line("WARN", "Sheet 名称重复，已合并追加：" + sheetName + "；原池="
                            + sheetOwners.get(sheetKey) + "，当前池=" + pool.getPoolId() + "-" + pool.getPoolName());
                }
                // 4. 写入记录并累计行数，实际写入 Excel 的增量行收集其来源日志 ID 供成功后回填 export_flag
                rowCount += writePoolRows(sheet, poolRows, !isIncrement(), exportedAdjustLogIds, detail);
            }
        }
        // 5. 没有生成任何工作表时创建带表头的空池工作表
        if (sheets.isEmpty()) {
            Sheet emptySheet = workbook.createSheet("（空池）");
            // 写入固定五列表头，并将全部列宽设置为 25 个字符
            createHeader(emptySheet);
            sheets.put("（空池）", emptySheet);
        }
        return new WorkbookSummary(sheets.size(), rowCount, new ArrayList<>(exportedAdjustLogIds));
    }

    /**
     * 生成投资池对应的 Sheet 名称列表
     *
     * 执行顺序：
     * 1. 优先取恒生池名称，缺失时按投资池全路径或简称生成
     * 2. 按竖线拆分多个名称并处理非法字符或空名称
     *
     * @param pool 当前投资池
     * @return Sheet 名称列表
     */
    private List<String> resolveSheetNames(HsPoolExportPoolDto pool) {
        boolean usePoolFullName = !StringUtils.hasText(pool.getHsPoolName());
        String configuredName = usePoolFullName ? pool.getPoolFullName() : pool.getHsPoolName();
        if (!StringUtils.hasText(configuredName)) {
            configuredName = pool.getPoolName();
        }
        if (usePoolFullName) {
            configuredName = configuredName.replaceAll("[\\\\/:*?\"<>|]", "_");
        }
        List<String> sheetNames = new ArrayList<>();
        for (String name : configuredName.split("\\|")) {
            if (!StringUtils.hasText(name)) {
                continue;
            }
            String truncatedName = name.trim().length() > 31 ? name.trim().substring(0, 31) : name.trim();
            String safeName = WorkbookUtil.createSafeSheetName(truncatedName);
            if (StringUtils.hasText(safeName)) {
                sheetNames.add(safeName);
            }
        }
        if (sheetNames.isEmpty()) {
            sheetNames.add("（空池）");
        }
        return sheetNames;
    }

    /**
     * 写入固定五列表头，并将全部列宽设置为 25 个字符
     *
     * 执行顺序：
     * 1. 在工作表首行创建表头，按固定顺序写入五列并设置各列宽度
     *
     * @param sheet 当前工作表
     */
    private void createHeader(Sheet sheet) {
        Row header = sheet.createRow(0);
        for (int index = 0; index < TITLES.length; index++) {
            header.createCell(index).setCellValue(TITLES[index]);
            sheet.setColumnWidth(index, COLUMN_WIDTH * 256);
        }
    }

    /**
     * 写入市场拆分后的证券或调库事件行
     *
     * 执行顺序：
     * 1. 从工作表最后一行之后开始写入，为每个证券或事件展开实际市场
     * 2. 按展开后的记录去重并填写单元格，统计新增行数
     *
     * @param sheet 当前工作表
     * @param rows 当前投资池原始数据
     * @param deduplicate 是否按市场和证券代码去重
     * @param exportedAdjustLogIds 输出集合：记录实际写入 Excel 行的来源 ip_adjust_log.id
     * @param detail 任务过程日志
     * @return 实际写入行数
     */
    private int writePoolRows(Sheet sheet, List<HsPoolExportRowDto> rows, boolean deduplicate,
                              Set<Long> exportedAdjustLogIds, TaskDetailLog detail) {
        if (rows == null) {
            return 0;
        }
        int rowIndex = sheet.getLastRowNum() + 1;
        int startIndex = rowIndex;
        Set<String> seen = new HashSet<>();
        for (HsPoolExportRowDto row : rows) {
            // 1. 按当前记录所属市场生成恒生行
            List<String[]> marketRows = markets(row, detail);
            for (String[] market : marketRows) {
                if (deduplicate && !seen.add(market[0] + "|" + market[1])) {
                    continue;
                }
                Row line = sheet.createRow(rowIndex++);
                // 将空字符串规范化为空白单元格
                line.createCell(0).setCellValue(emptyIfNull(row.getSecurityShortName()));
                line.createCell(1).setCellValue(market[1]);
                // 将空字符串规范化为空白单元格
                line.createCell(2).setCellValue(emptyIfNull(row.getOperationType()));
                line.createCell(3).setCellValue(market[0]);
                line.createCell(4).setCellValue("");
                // 2. 实际写入 Excel 行后收集来源调库日志 ID，供定时任务成功后统一回填 export_flag=1
                if (row.getAdjustLogId() != null) {
                    exportedAdjustLogIds.add(row.getAdjustLogId());
                }
            }
        }
        return rowIndex - startIndex;
    }

    /**
     * 将当前证券代码转换为恒生导出市场编码与无后缀代码组合
     *
     * 执行顺序：
     * 1. 若当前行为 CRMW 凭证，直接按 300 导出并去掉代码后缀
     * 2. 先将平台市场编码映射到恒生基础市场枚举，缺失或未知时兜底为 UNKNOWN 并记告警日志
     * 3. 再按老系统恒生导出规则转为 Excel 实际写入的市场值并去掉代码后缀
     *
     * @param row 证券原始行
     * @param detail 任务过程日志
     * @return 市场拆分行
     */
    private List<String[]> markets(HsPoolExportRowDto row, TaskDetailLog detail) {
        List<String[]> result = new ArrayList<>();
        // 1. CRMW 凭证固定导出市场编码 300，不再按原始市场转换
        if (Boolean.TRUE.equals(row.getCrmwCredential())) {
            addMarket(result, CRMW_EXPORT_MARKET_CODE, row.getSecurityCode());
            return result;
        }
        String rawMarket = row.getMarketCode();
        HsMarketCode hsMarket;
        if (!StringUtils.hasText(rawMarket)) {
            hsMarket = HsMarketCode.UNKNOWN;
            if (detail != null) {
                detail.line("WARN", "证券市场缺失，已按 0 导出：代码=" + row.getSecurityCode());
            }
        } else {
            switch (rawMarket.trim()) {
                case "SSE":
                    hsMarket = HsMarketCode.SHANGHAI_STOCK_EXCHANGE;
                    break;
                case "SZSE":
                    hsMarket = HsMarketCode.SHENZHEN_STOCK_EXCHANGE;
                    break;
                case "NIB":
                    hsMarket = HsMarketCode.INTERBANK_MARKET;
                    break;
                case "BSE":
                    hsMarket = HsMarketCode.BEIJING_STOCK_EXCHANGE;
                    break;
                case "HKEX":
                    hsMarket = HsMarketCode.HONG_KONG_STOCK_EXCHANGE;
                    break;
                case "OTC":
                    hsMarket = HsMarketCode.OTC_MARKET;
                    break;
                case "JWCW":
                    hsMarket = HsMarketCode.JWCW_MARKET;
                    break;
                case "QDII":
                case "OTHER":
                    hsMarket = HsMarketCode.OTHER_QDII_MARKET;
                    break;
                default:
                    hsMarket = HsMarketCode.UNKNOWN;
                    if (detail != null) {
                        detail.line("WARN", "证券市场未知，已按 0 导出：代码=" + row.getSecurityCode() + "，原始市场=" + rawMarket);
                    }
                    break;
            }
        }
        // 2. 按老系统恒生导出规则转为 Excel 实际写入的市场值
        String exportMarketCode = toHsExportMarketCode(hsMarket);
        // 3. 按当前记录唯一市场写出代码
        addMarket(result, exportMarketCode, row.getSecurityCode());
        return result;
    }

    /**
     * 将恒生基础市场枚举转为恒生 Excel 实际写入的市场编码
     *
     * 沿用老系统恒生导出的二次转换口径：3 --> o（港交所）、4 --> 5（银行间）、5 --> 6（场外）、6 --> r（北交所），其余原样输出
     * TODO: j 是 nq 新三板，r 北交所，o 港股
     *
     * @param marketCode 恒生基础市场枚举
     * @return 写入 Excel 市场名称列的最终值
     */
    private String toHsExportMarketCode(HsMarketCode marketCode) {
        switch (marketCode) {
            case HONG_KONG_STOCK_EXCHANGE:
                // 3 --> o
                return "o";
            case INTERBANK_MARKET:
                // 4 --> 5
                return "5";
            case OTC_MARKET:
                // 5 --> 6
                return "6";
            case BEIJING_STOCK_EXCHANGE:
                // 6 --> r
                return "r";
            default:
                return marketCode.getCode();
        }
    }

    /**
     * 添加非空市场代码
     *
     * 执行顺序：
     * 1. 证券代码已填写时去掉市场后缀，去掉后仍有代码才追加市场与证券代码
     *
     * @param markets 市场拆分行集合
     * @param exportMarketCode 写入 Excel 的恒生市场编码
     * @param code 证券代码
     */
    private void addMarket(List<String[]> markets, String exportMarketCode, String code) {
        if (StringUtils.hasText(code)) {
            // 1. 去掉 Wind 证券代码中的市场后缀
            String securityCode = removeSecurityCodeSuffix(code);
            if (StringUtils.hasText(securityCode)) {
                markets.add(new String[]{exportMarketCode, securityCode});
            }
        }
    }

    /**
     * 去掉证券代码首个点号及其后的市场后缀
     *
     * 执行顺序：
     * 1. 去掉输入首尾空白，再以第一个点号为分界取证券代码主体
     *
     * @param code 原始证券代码
     * @return 无市场后缀的证券代码
     */
    private String removeSecurityCodeSuffix(String code) {
        String securityCode = code.trim();
        int suffixIndex = securityCode.indexOf('.');
        return suffixIndex < 0 ? securityCode : securityCode.substring(0, suffixIndex);
    }

    /**
     * 将缺失文本转换为空白单元格可用的值
     *
     * 执行顺序：
     * 1. 输入为 null 时返回空字符串，有值时原样返回
     *
     * @param value 原始值
     * @return 输入为 null 时返回空字符串，有值时返回原文本
     */
    private String emptyIfNull(String value) {
        return value == null ? "" : value;
    }

    /**
     * 保存恒生导出任务解析后的扩展参数
     *
     * 记录指定的叶子池、空池和无恒生名称池的导出选择、输出目录及重复导出回溯天数
     */
    private static class ExportParams {
        /** 指定叶子投资池；为空时导出全部叶子池 */
        private List<Long> poolIds;

        /** 是否生成没有数据的投资池 Sheet */
        private boolean exportEmptyPool = DEFAULT_EXPORT_EMPTY_POOL;

        /** 是否导出恒生池名称为空的投资池 */
        private boolean exportPoolWithoutHsName = DEFAULT_EXPORT_POOL_WITHOUT_HS_NAME;

        /** 导出根目录 */
        private String outputDir;

        /** 增量任务重复导出回溯天数（默认 14；填负数关闭重复导出） */
        private int repeatExportDays = DEFAULT_REPEAT_EXPORT_DAYS;
    }

    /**
     * 记录一次恒生工作簿的写入结果
     *
     * 返回导出文件路径、本次备份文件路径、工作表和数据行数以及回填 export_flag 数量
     */
    private static class ExportResult {
        /** 导出文件绝对路径 */
        private final String filePath;

        /** 本次导出文件的历史备份绝对路径 */
        private final String backupPath;

        /** 工作簿 Sheet 数量 */
        private final int sheetCount;

        /** 实际导出证券行数 */
        private final int rowCount;

        /** 回填 export_flag=1 的调库日志条数 */
        private final int updatedFlagCount;

        /**
         * 构造工作簿写入结果
         *
         * 执行顺序：
         * 1. 保存输出文件、备份文件路径及写入的工作表、数据行和回填数量
         *
         * @param filePath 导出文件绝对路径
         * @param backupPath 本次导出文件的历史备份绝对路径
         * @param sheetCount 工作表数量
         * @param rowCount 数据行数量
         * @param updatedFlagCount 回填 export_flag=1 的记录数
         */
        private ExportResult(String filePath, String backupPath, int sheetCount, int rowCount, int updatedFlagCount) {
            this.filePath = filePath;
            this.backupPath = backupPath;
            this.sheetCount = sheetCount;
            this.rowCount = rowCount;
            this.updatedFlagCount = updatedFlagCount;
        }
    }

    /**
     * 记录恒生工作簿的内容统计
     *
     * 累计本次创建的工作表、实际写入的数据行以及实际写入 Excel 行的来源调库日志 ID
     */
    private static class WorkbookSummary {
        /** Sheet 数量 */
        private final int sheetCount;

        /** 实际数据行数 */
        private final int rowCount;

        /** 增量主查询涉及的 ip_adjust_log.id 列表（已去重） */
        private final List<Long> exportedAdjustLogIds;

        /**
         * 构造工作簿统计
         *
         * 执行顺序：
         * 1. 保存工作簿的工作表数、数据行数和待回填日志 ID
         *
         * @param sheetCount 工作表数量
         * @param rowCount 数据行数量
         * @param exportedAdjustLogIds 主查询涉及的日志 ID 列表
         */
        private WorkbookSummary(int sheetCount, int rowCount, List<Long> exportedAdjustLogIds) {
            this.sheetCount = sheetCount;
            this.rowCount = rowCount;
            this.exportedAdjustLogIds = exportedAdjustLogIds;
        }
    }
}
