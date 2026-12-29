package com.znty.rrs.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.znty.rrs.entity.bo.SysScheduledTaskBo;
import com.znty.rrs.entity.schedule.BondReminderDto;
import com.znty.rrs.entity.schedule.ScheduledReminderMessageDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.BondReminderMapper;
import com.znty.rrs.mapper.ScheduledTaskMapper;
import com.znty.rrs.schedule.RrsScheduledTask;
import com.znty.rrs.schedule.ScheduledTaskResult;
import com.znty.rrs.schedule.TaskDetailLog;
import com.znty.rrs.schedule.TaskParamResolver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 主体库内债券主体不在池债邮件提醒（仅债券）
 *
 * 执行顺序：
 * 1. 读取债券池和主体池的对应关系，合并同池及跨池配置
 * 2. 扫描已生效的债券在池记录，找出发行主体不在对应主体池的债券并记录候选明细
 * 3. 通过 {@link ScheduledReminderDeliveryService} 提交提醒，通知通道未接入时记录待投递状态和明细
 */
@Slf4j
@Service
public class BondIssuerNotInCompanyPoolReminderService implements RrsScheduledTask {

    /** 任务编码 */
    public static final String TASK_CODE = "bond_issuer_not_in_company_pool_reminder";

    /** 任务名称 */
    public static final String TASK_NAME = "主体库内债券主体不在池债邮件提醒（含ABS债，排除crmw类型）（ip_pool_status）（仅债券）";

    /** 解析债券池和主体池的映射参数 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** 定时任务页面展示的扫描范围与映射参数说明 */
    private static final String PARAM_HELP =
            "参数格式：JSON 对象。同池示例 <code>{\"poolIds\":[15]}</code>；跨池示例 "
                    + "<code>{\"mappings\":[{\"bondPoolId\":15,\"companyPoolId\":15}]}</code>\n"
                    + "poolIds（同池扫描范围）：可选；每个 ID 同时作为债券池和主体池，未配置参数时默认 [15]\n"
                    + "mappings（跨池扫描映射）：可选；用于债券所在池与主体应在池不一致的场景，可配置多组\n"
                    + "bondPoolId（债券当前所在池）：mappings 子字段，指定扫描的债券池\n"
                    + "companyPoolId（主体应在池）：mappings 子字段，指定检查发行主体是否所在的池\n"
                    + "扫描内容：债券池内 audit_status=20、发行主体不在主体池的债券；排除 CRMW 及受 Excel 入池保护的记录\n"
                    + "消息投递：当前通知通道未接入，仅生成候选明细并写执行过程日志";

    /** 提醒查询 Mapper */
    @Resource
    private BondReminderMapper bondReminderMapper;

    /** 按当前在池记录识别 Excel 导入来源 */
    @Resource
    private ExcelPoolExclusionService excelPoolExclusionService;

    /** 定时任务配置 Mapper */
    @Resource
    private ScheduledTaskMapper scheduledTaskMapper;

    /** 统一通知投递服务 */
    @Resource
    private ScheduledReminderDeliveryService reminderDeliveryService;

    /**
     * 返回主体库内债券主体不在池债邮件提醒任务编码
     *
     * 执行顺序：
     * 1. 返回当前任务定义的固定编码
     *
     * @return 任务编码
     */
    @Override
    public String getTaskCode() {
        return TASK_CODE;
    }

    /**
     * 返回主体库内债券主体不在池债邮件提醒任务参数说明
     *
     * 执行顺序：
     * 1. 返回当前任务定义的参数说明
     *
     * @return 任务参数说明
     */
    @Override
    public String getParamHelp() {
        return PARAM_HELP;
    }

    /**
     * 执行主体库内债券主体不在池债邮件提醒
     *
     * 执行顺序：
     * 1. 读取同池或跨池的债券池、主体池映射
     * 2. 按映射扫描债券池内审批通过且发行主体不在主体池的普通债
     * 3. 合并候选、记录债券和发行主体明细并调用统一通知投递服务
     * 4. 返回本轮候选数量、通知状态和过程日志
     *
     * @return 本轮任务执行结果
     */
    @Override
    public ScheduledTaskResult execute() {
        Date startTime = new Date();
        long begin = System.currentTimeMillis();
        TaskDetailLog detail = new TaskDetailLog();
        detail.line("任务开始：【" + TASK_NAME + "】");
        try {
            // 1. 解析债券池与主体池映射
            List<long[]> mappings = resolveMappings();
            detail.line("扫描条件：ip_pool_status.is_deleted=0、audit_status=20、category_type=bond、"
                    + "security_type!=crmw；债券在 bondPoolId，发行主体不在对应 companyPoolId 的生效主体记录中");
            detail.line("扫描范围：池映射 " + mappings.size() + " 组");
            Set<Long> bondPoolIds = mappings.stream().map(mapping -> mapping[0]).collect(Collectors.toSet());
            Set<Long> protectedIds = excelPoolExclusionService.loadProtectedStatusIds(bondPoolIds, true);
            List<BondReminderDto> rows = new ArrayList<BondReminderDto>();
            for (long[] mapping : mappings) {
                // 2. 按单个池映射扫描主体不在池债券
                List<BondReminderDto> current = bondReminderMapper.queryIssuerNotInCompanyPoolBondList(
                        mapping[0], mapping[1]);
                int startCount = rows.size();
                if (current != null) {
                    for (BondReminderDto row : current) {
                        if (!protectedIds.contains(row.getRecordId())) {
                            rows.add(row);
                        }
                    }
                }
                int hitCount = rows.size() - startCount;
                detail.line("映射 bondPoolId=" + mapping[0] + "，companyPoolId=" + mapping[1]
                        + "，命中 " + hitCount + " 条，排除 Excel 入池保护记录 "
                        + (current == null ? 0 : current.size() - hitCount) + " 条");
            }
            detail.line("扫描完成：主体不在池债券候选 " + rows.size() + " 条");
            // 3. 生成消息及执行历史中的可追溯明细
            ScheduledReminderMessageDto reminder = buildReminder(rows);
            // 将候选明细写入过程日志，通知未接入时仍可人工核对
            appendDetail(rows, detail);
            // 4. 调用统一投递边界；当前实现明确返回未接入
            ScheduledReminderDeliveryService.DeliveryResult delivery = reminderDeliveryService.send(reminder);
            detail.line("消息投递状态=" + (delivery.isDelivered() ? "已发送" : "待接入")
                    + "，说明=" + delivery.getMessage());
            String message = "本轮发现 " + rows.size() + " 条主体不在池债券；" + delivery.getMessage();
            long duration = System.currentTimeMillis() - begin;
            detail.line("任务结束（成功）：扫描映射 " + mappings.size()
                    + " 组，候选 " + rows.size() + " 条，通知状态="
                    + (delivery.isDelivered() ? "已发送" : "待接入")
                    + "，耗时 " + duration + " 毫秒");
            return ScheduledTaskResult.success(TASK_CODE, TASK_NAME, message, rows.size(), startTime,
                    duration, detail.build());
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - begin;
            log.error("{}执行异常", TASK_NAME, e);
            detail.line("ERROR", "执行异常：" + e.getMessage());
            detail.line("ERROR", "任务结束（失败）：提醒扫描或组装过程异常，耗时 " + duration + " 毫秒");
            return ScheduledTaskResult.failure(TASK_CODE, TASK_NAME, "执行异常: " + e.getMessage(),
                    startTime, duration, detail.build());
        }
    }

    /**
     * 读取并解析债券池、主体池映射
     *
     * poolIds 表示同池关系，mappings 表示可不同的债券池和主体池，重复关系只扫描一次
     *
     * 执行顺序：
     * 1. poolIds 表示债券池与主体池相同
     * 2. mappings 表示债券池与主体池可不同
     *
     * @return 去重后的债券池与主体池映射
     */
    private List<long[]> resolveMappings() {
        SysScheduledTaskBo conf = scheduledTaskMapper.queryTaskByCode(TASK_CODE);
        String paramJson = TaskParamResolver.resolve(TASK_CODE, conf == null ? null : conf.getParamJson());
        if (!StringUtils.hasText(paramJson)) {
            return Collections.singletonList(new long[]{15L, 15L});
        }
        JsonNode root;
        try {
            root = OBJECT_MAPPER.readTree(paramJson);
        } catch (Exception e) {
            throw new BizException("扩展参数 JSON 解析失败: " + e.getMessage());
        }
        if (root == null || !root.isObject()) {
            throw new BizException("扩展参数须为 JSON 对象");
        }
        List<long[]> result = new ArrayList<long[]>();
        Set<String> keys = new LinkedHashSet<String>();
        // 1. poolIds 表示债券池与主体池相同
        appendSamePoolMappings(root.get("poolIds"), result, keys);
        // 2. mappings 表示债券池与主体池可不同
        appendCrossPoolMappings(root.get("mappings"), result, keys);
        if (result.isEmpty()) {
            throw new BizException("poolIds 与 mappings 不能同时为空");
        }
        return result;
    }

    /**
     * 解析同池映射
     *
     * 执行顺序：
     * 1. 检查poolIds 须为数字数组
     * 2. 逐项添加去重后的池映射
     *
     * @param node 流程节点
     * @param result 本次操作的结果对象
     * @param keys 文本集合
     */
    private void appendSamePoolMappings(JsonNode node, List<long[]> result, Set<String> keys) {
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isArray()) {
            throw new BizException("poolIds 须为数字数组");
        }
        for (JsonNode item : node) {
            // 1. 校验同池配置 ID
            long id = requirePositiveId(item, "poolIds");
            // 2. 对同一映射去重
            addMapping(id, id, result, keys);
        }
    }

    /**
     * 解析跨池映射
     *
     * 执行顺序：
     * 1. 检查mappings 须为对象数组
     * 2. 逐项添加去重后的池映射
     *
     * @param node 流程节点
     * @param result 本次操作的结果对象
     * @param keys 文本集合
     */
    private void appendCrossPoolMappings(JsonNode node, List<long[]> result, Set<String> keys) {
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isArray()) {
            throw new BizException("mappings 须为对象数组");
        }
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                throw new BizException("mappings 元素须为对象");
            }
            // 1. 校验债券池和主体池 ID
            long bondPoolId = requirePositiveId(item.get("bondPoolId"), "bondPoolId");
            // 校验并读取正整数池 ID
            long companyPoolId = requirePositiveId(item.get("companyPoolId"), "companyPoolId");
            // 2. 对同一映射去重
            addMapping(bondPoolId, companyPoolId, result, keys);
        }
    }

    /**
     * 校验并读取正整数池 ID
     *
     * 执行顺序：
     * 1. 节点缺失、非数字或转为整数后不大于 0 时，抛出包含字段名的错误，否则返回 Long 值
     *
     * @param node 流程节点
     * @param fieldName 字段名称
     * @return 本次处理记录的 ID
     */
    private long requirePositiveId(JsonNode node, String fieldName) {
        if (node == null || !node.isNumber() || node.asLong() <= 0) {
            throw new BizException(fieldName + " 须为正整数，非法值: " + node);
        }
        return node.asLong();
    }

    /**
     * 添加去重后的池映射
     *
     * 执行顺序：
     * 1. 用债券池和主体池 ID 组成去重键，仅第一次出现时把这两个 ID 加入结果
     *
     * @param bondPoolId 债券投资池 ID
     * @param companyPoolId 主体投资池 ID
     * @param result 本次操作的结果对象
     * @param keys 文本集合
     */
    private void addMapping(long bondPoolId, long companyPoolId,
                            List<long[]> result, Set<String> keys) {
        String key = bondPoolId + "-" + companyPoolId;
        if (keys.add(key)) {
            result.add(new long[]{bondPoolId, companyPoolId});
        }
    }

    /**
     * 构建后续通知通道可直接消费的消息
     *
     * 执行顺序：
     * 1. 写入任务编码、标题和本轮提醒明细
     * 2. 按是否有命中记录生成对应的消息正文
     *
     * @param rows 行列表
     * @return 提醒
     */
    private ScheduledReminderMessageDto buildReminder(List<BondReminderDto> rows) {
        ScheduledReminderMessageDto message = new ScheduledReminderMessageDto();
        message.setTaskCode(TASK_CODE);
        message.setTitle(TASK_NAME);
        message.setItems(rows);
        message.setContent(rows.isEmpty() ? "本轮未发现主体不在池债券"
                : "本轮发现主体不在池债券 " + rows.size() + " 条");
        return message;
    }

    /**
     * 将候选明细写入过程日志，通知未接入时仍可人工核对
     *
     * 执行顺序：
     * 1. 候选为空时记录本轮未发现相关债券
     * 2. 有候选时逐条写入债券名称和代码、发行主体及目标池
     *
     * @param rows 行列表
     * @param detail 过程日志
     */
    private void appendDetail(List<BondReminderDto> rows, TaskDetailLog detail) {
        if (rows.isEmpty()) {
            detail.line("本轮无主体不在池债券");
            return;
        }
        for (BondReminderDto row : rows) {
            // 1. 将可空主体字段格式化为可读文本
            detail.line("提醒候选：债券=" + row.getSecurityShortName() + "(" + row.getSecurityCode() + ")"
                    // 将空字符串字段安全输出到过程日志
                    + "，发行主体=" + nullToEmpty(row.getIssuerName())
                    // 将空字符串字段安全输出到过程日志
                    + "(" + nullToEmpty(row.getIssuerCode()) + ")"
                    + "，债券所在池=" + row.getTargetPoolName());
        }
    }

    /**
     * 将缺失文本转换成日志可用的空字符串
     *
     * 执行顺序：
     * 1. 输入为 null 时返回空字符串，有值时原样返回
     *
     * @param value 待统一空值的文本
     * @return 有值时返回原文本，空值时返回空字符串
     */
    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
