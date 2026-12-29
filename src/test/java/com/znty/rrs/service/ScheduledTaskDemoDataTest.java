package com.znty.rrs.service;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** 定时任务 Demo 数据契约测试 */
public class ScheduledTaskDemoDataTest {

    /** 验证三个恒生池导出任务在 Demo 配置中预置所有扩展参数，增量保留首次起点 */
    @Test
    public void hsPoolTasksShouldProvideEditableExportPoolWithoutHsName() throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", "rrs_scheduled_task_demo_data.sql")),
                StandardCharsets.UTF_8);
        for (String taskCode : Arrays.asList(HsPoolFullExcelExportService.TASK_CODE,
                HsPoolFullIncludingExpiredExcelExportService.TASK_CODE, HsPoolIncrementExcelExportService.TASK_CODE)) {
            String row = Arrays.stream(sql.split("\\R"))
                    .filter(line -> line.contains("'" + taskCode + "'"))
                    .findFirst().orElse("");
            assertThat(row).contains("\"poolIds\": []", "\"exportEmptyPool\": true", "\"exportPoolWithoutHsName\": false",
                    "\"outputDir\": null", "exportPoolWithoutHsName 默认 false");
            if (HsPoolIncrementExcelExportService.TASK_CODE.equals(taskCode)) {
                assertThat(row).contains("\"repeatExportDays\": 14");
            }
        }
    }

    /** 到期出池任务的 Demo 默认不配置 maturityOffsetDays，仅按状态 D 判定并保留参数说明 */
    @Test
    public void expiredTasksShouldConfigureDelistDateOffset() throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", "rrs_scheduled_task_demo_data.sql")),
                StandardCharsets.UTF_8);
        for (String taskCode : new String[]{"security_expired_auto_out", "crmw_expired_auto_out"}) {
            String row = Arrays.stream(sql.split("\\R"))
                    .filter(line -> line.contains("'" + taskCode + "'"))
                    .findFirst().orElse("");
            assertThat(row).contains("摘牌日", "maturityOffsetDays")
                    .doesNotContain("\"maturityOffsetDays\":");
        }
    }

    /** 普通债和 ABS 自动补入默认不配置 maturityOffsetDays，与到期出池口径一致 */
    @Test
    public void companyInboundTasksShouldOmitMaturityOffsetDaysByDefault() throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", "rrs_scheduled_task_demo_data.sql")),
                StandardCharsets.UTF_8);
        for (String taskCode : new String[]{"company_inpool_bond_auto_in", "company_abs_bond_auto_in"}) {
            String row = Arrays.stream(sql.split("\\r?\\n"))
                    .filter(line -> line.contains("'" + taskCode + "'"))
                    .findFirst().orElse("");
            assertThat(row).contains("摘牌日", "maturityOffsetDays")
                    .doesNotContain("\"maturityOffsetDays\":")
                    .doesNotContain("minDaysToMaturity");
        }
    }

    /** 校验任务顺序、名称、Cron 与默认关闭状态 */
    @Test
    public void demoTasksShouldMatchConfirmedSchedule() throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", "rrs_scheduled_task_demo_data.sql")),
                StandardCharsets.UTF_8);
        List<TaskConfig> configs = Arrays.asList(
                new TaskConfig("bond_temp_code_replace", "债券临时代码替换（ip_pool_status、ip_pool_status_crmw）（仅债券）", "0 40 4,8,9,13,18,22 * * ?"),
                new TaskConfig("fund_temp_code_replace", "基金临时代码替换（ip_pool_status_fund）（仅基金）", "0 45 4,8,9,13,18,22 * * ?"),
                new TaskConfig("bond_security_type_change", "债券类型变更（ip_pool_status、ip_pool_status_crmw）（仅债券）", "0 0 22 * * ?"),
                new TaskConfig("security_expired_auto_out", "到期证券自动出池（含ABS债，默认排除crmw类型）（ip_pool_status）（仅债券）", "0 0 23 * * ?"),
                new TaskConfig("crmw_expired_auto_out", "CRMW到期自动出池（仅CRMW组合，含ABS债标的）（ip_pool_status_crmw）", "0 5 23 * * ?"),
                new TaskConfig("company_outer_rating_not_aa_minus_auto_out", "外评非AA-及以下主体自动出池（ip_pool_status）（仅主体）", "0 10 23 * * ?"),
                new TaskConfig("company_outer_rating_aa_minus_auto_in", "外评AA-及以下主体自动入池（ip_pool_status）（仅主体）", "0 15 23 * * ?"),
                new TaskConfig("company_inpool_bond_auto_in", "在池主体旗下债券自动入池（排除ABS债，默认排除crmw类型）（ip_pool_status）（仅债券）", "0 1/10 * * * ?"),
                new TaskConfig("company_not_in_pool_bond_auto_out", "出池主体旗下债券自动出池（排除ABS债，默认排除crmw类型）（ip_pool_status）（仅债券）", "0 3/10 * * * ?"),
                new TaskConfig("bond_grade_inconformity_alert",
                        "不符合主体债入池规则提醒（含ABS债，担保债取快照担保人内评）（ip_pool_status）（仅债券）", "0 0 1 * * ?"),
                new TaskConfig("hs_pool_full_excel_export", "恒生池全量数据导出（不含已到期，含非主体证券、CRMW组合）（ip_pool_status、ip_pool_status_crmw）", "0 10 1 * * ?"),
                new TaskConfig("hs_pool_full_including_expired_excel_export", "恒生池全量数据导出（含已到期，含非主体证券、CRMW组合）（ip_pool_status、ip_pool_status_crmw）", "0 20 1 * * ?"),
                new TaskConfig("company_observer_pool_sync", "主体观察名单同步（ip_pool_status）（仅主体）", "0 0 6 * * ?"),
                new TaskConfig("pledge_blacklist_daily_increment_reminder", "质押黑名单库每日增量提醒（含债券、主体）（ip_adjust_log）", "0 0 9 * * ?"),
                new TaskConfig("bond_issuer_not_in_company_pool_reminder", "主体库内债券主体不在池债邮件提醒（含ABS债，排除crmw类型）（ip_pool_status）（仅债券）", "0 0 9 * * ?"),
                new TaskConfig("crmw_rule_alert", "CRMW规则提醒（仅CRMW组合）（ip_pool_status_crmw）", "0 13 9 * * ?"),
                new TaskConfig("hs_pool_increment_excel_export", "恒生池增量数据导出（含非主体证券、CRMW组合）（ip_pool_status、ip_pool_status_crmw）", "0 */6 * * * ?"),
                new TaskConfig("wind_code_sync", "Wind代码变更同步（ip_pool_status、ip_pool_status_crmw）（仅债券）", "0 2/10 * * * ?"),
                new TaskConfig("company_abs_bond_auto_in",
                        "主体下ABS债券自动入库（仅ABS债，区分已确认发行人和未确认发行人，默认排除crmw类型）（ip_pool_status）（仅债券）", "0 5/10 * * * ?"),
                new TaskConfig("crmw_forbidden_auto_out", "CRMW关联禁投自动出库（仅CRMW组合）（ip_pool_status_crmw）", "0 7/10 * * * ?")
        );

        int previousIndex = -1;
        for (TaskConfig config : configs) {
            int currentIndex = sql.indexOf("'" + config.taskCode + "'");
            assertThat(currentIndex).as(config.taskCode + " 应存在且顺序正确").isGreaterThan(previousIndex);
            previousIndex = currentIndex;

            String taskPattern = "\\(\\d+,\\s*'" + Pattern.quote(config.taskCode)
                    + "',\\s*'" + Pattern.quote(config.taskName)
                    + "',.*?'" + Pattern.quote(config.cronExpression) + "',\\s*0,";
            assertThat(Pattern.compile(taskPattern, Pattern.DOTALL).matcher(sql).find())
                    .as(config.taskCode + " 的名称、Cron 和默认关闭状态应一致")
                    .isTrue();
        }

        Pattern descriptionPattern = Pattern.compile(
                "\\(\\d+,\\s*'([^']+)',\\s*'[^']+',\\s*'(.*?)',\\s*'[^']+',\\s*0,",
                Pattern.DOTALL);
        Pattern stepPattern = Pattern.compile("(?:^|\\\\n)(\\d+)\\. ");
        Matcher descriptionMatcher = descriptionPattern.matcher(sql);
        int descriptionCount = 0;
        while (descriptionMatcher.find()) {
            descriptionCount++;
            String taskCode = descriptionMatcher.group(1);
            String description = descriptionMatcher.group(2);
            assertThat(description.length()).as(taskCode + " 的任务说明不能超过 500 字").isLessThanOrEqualTo(500);
            assertThat(description).as(taskCode + " 的任务说明应从第 1 条开始").startsWith("1. ");
            Matcher stepMatcher = stepPattern.matcher(description);
            int stepCount = 0;
            while (stepMatcher.find()) {
                stepCount++;
                assertThat(stepMatcher.group(1)).as(taskCode + " 的任务说明编号应连续")
                        .isEqualTo(String.valueOf(stepCount));
            }
            assertThat(stepCount).as(taskCode + " 的任务说明应分条填写").isGreaterThan(1);
            if ("company_outer_rating_not_aa_minus_auto_out".equals(taskCode)) {
                assertThat(description).contains("AA-及以下不出池")
                        .contains("空评级/近一年无认可外评不出池");
            }
            if ("company_outer_rating_aa_minus_auto_in".equals(taskCode)) {
                assertThat(description).contains("AA-及以下因评级入池")
                        .contains("空评级/近一年无认可外评不因评级入池")
                        .contains("命中禁止库 15 或重点观察 23 时仍按相应条件入池");
            }
            if ("company_not_in_pool_bond_auto_out".equals(taskCode)) {
                assertThat(description).contains("目标池最新的 Excel 调出决定已生效",
                        "所有依据池均无有效留池依据", "调出限制池、调出互斥池或在途流程",
                        "主体 Excel 调出触发时跳过三条件复核", "最后一条有效在池记录");
            }
        }
        assertThat(descriptionCount).isEqualTo(configs.size());
    }

    /** 默认观察池映射放在可编辑的任务参数内，不依赖执行实现中的固定池ID。 */
    @Test
    public void observerTaskShouldProvideDefaultPoolMappingsInParameters() throws Exception {
        String sql = new String(Files.readAllBytes(Paths.get("sql", "rrs_scheduled_task_demo_data.sql")),
                StandardCharsets.UTF_8);
        String row = Arrays.stream(sql.split("\\R"))
                .filter(line -> line.startsWith("(17, 'company_observer_pool_sync'"))
                .findFirst().orElse("");
        assertThat(row).contains("'0 0 6 * * ?', 0, '{\\n  \"observePoolId\": 16,\\n  \"keyObservePoolId\": 23\\n}'");
    }

    /** 校验全部 Demo 定时任务的执行实现均输出扫描条件。 */
    @Test
    public void everyScheduledTaskShouldWriteScanCondition() throws Exception {
        Map<String, String> taskSources = new LinkedHashMap<String, String>();
        taskSources.put("bond_temp_code_replace", "BondTempCodeReplaceService.java");
        taskSources.put("bond_security_type_change", "BondSecurityTypeChangeService.java");
        taskSources.put("company_observer_pool_sync", "CompanyObserverPoolSyncService.java");
        taskSources.put("security_expired_auto_out", "AutoAdjustService.java");
        taskSources.put("crmw_expired_auto_out", "CrmwExpiredAutoOutService.java");
        taskSources.put("company_outer_rating_not_aa_minus_auto_out",
                "CompanyOuterRatingNotAaMinusAutoOutService.java");
        taskSources.put("company_outer_rating_aa_minus_auto_in",
                "CompanyOuterRatingAaMinusAutoInService.java");
        taskSources.put("company_inpool_bond_auto_in", "CompanyNewBondAutoInService.java");
        taskSources.put("company_not_in_pool_bond_auto_out", "CompanyNotInPoolBondAutoOutService.java");
        taskSources.put("bond_grade_inconformity_alert", "GradeRuleAlertService.java");
        taskSources.put("crmw_rule_alert", "CrmwRuleAlertTaskService.java");
        taskSources.put("hs_pool_full_excel_export", "AbstractHsPoolExcelExportService.java");
        taskSources.put("hs_pool_full_including_expired_excel_export", "AbstractHsPoolExcelExportService.java");
        taskSources.put("pledge_blacklist_daily_increment_reminder",
                "PledgeBlacklistDailyIncrementReminderService.java");
        taskSources.put("bond_issuer_not_in_company_pool_reminder",
                "BondIssuerNotInCompanyPoolReminderService.java");
        taskSources.put("hs_pool_increment_excel_export", "AbstractHsPoolExcelExportService.java");
        taskSources.put("wind_code_sync", "WindCodeSyncService.java");
        taskSources.put("company_abs_bond_auto_in", "CompanyAbsBondAutoInService.java");
        taskSources.put("crmw_forbidden_auto_out", "CrmwForbiddenAutoOutService.java");
        taskSources.put("fund_temp_code_replace", "FundTempCodeReplaceService.java");

        assertThat(taskSources).hasSize(20);
        for (Map.Entry<String, String> entry : taskSources.entrySet()) {
            String source = new String(Files.readAllBytes(Paths.get("src", "main", "java", "com", "znty",
                    "rrs", "service", entry.getValue())), StandardCharsets.UTF_8);
            assertThat(source).as(entry.getKey() + " 应输出扫描条件").contains("扫描条件：");
        }
    }

    /** Demo 任务配置 */
    private static class TaskConfig {
        /** 任务编码 */
        private final String taskCode;
        /** 任务名称 */
        private final String taskName;
        /** Cron 表达式 */
        private final String cronExpression;

        /** 创建 Demo 任务配置 */
        private TaskConfig(String taskCode, String taskName, String cronExpression) {
            this.taskCode = taskCode;
            this.taskName = taskName;
            this.cronExpression = cronExpression;
        }
    }
}
