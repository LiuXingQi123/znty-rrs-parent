package com.znty.rrs.common.util;

import com.znty.rrs.common.enums.AdjustMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * 基金和股票 Excel 校验、提交及终审共用的在池和在途规则
 */
public final class AssetExcelAdjustRules {

    private AssetExcelAdjustRules() {
    }

    /**
     * 从完整校验结果中移出普通业务提示
     *
     * @param asset 调整对象名称，用于匹配现有校验文案
     * @param failures 原规则生成的原因，处理后仅保留硬拦截
     * @param warnings 汇总普通业务提示的列表
     */
    public static void moveWarnings(String asset, List<String> failures, List<String> warnings) {
        Iterator<String> reasons = failures.iterator();
        while (reasons.hasNext()) {
            String reason = reasons.next();
            if (!isBlockingStateFailure(asset, reason) && !"调整方向不合法".equals(reason)) {
                warnings.add(reason);
                reasons.remove();
            }
        }
    }

    /**
     * 判断该原因是否会阻断整个 Excel 来源组
     *
     * @param asset 调整对象名称
     * @param reason 完整校验产生的原因
     * @return true=已有在途流程或重复调入，false=其他原因
     */
    public static boolean isBlockingStateFailure(String asset, String reason) {
        if (reason == null) {
            return false;
        }
        return (asset + "已在目标投资池中").equals(reason)
                || reason.startsWith("该" + asset + "在目标投资池存在待处理流程");
    }

    /**
     * 提交和终审时核对调库方向、重复调入和在途流程
     *
     * @param asset 调整对象名称
     * @param mode 调库方向
     * @param currentlyIn 调整对象当前是否在目标池中
     * @param hasPending 检查是否存在其他待处理流程
     * @return 需要阻止提交或审批的原因
     */
    public static List<String> validateState(String asset, String mode, boolean currentlyIn, BooleanSupplier hasPending) {
        if (!AdjustMode.IN.getCode().equals(mode) && !AdjustMode.OUT.getCode().equals(mode)) {
            return Collections.singletonList("调整方向不合法");
        }
        List<String> failures = new ArrayList<>();
        if (AdjustMode.IN.getCode().equals(mode) && currentlyIn) {
            failures.add(asset + "已在目标投资池中");
        }
        if (hasPending.getAsBoolean()) {
            failures.add("该" + asset + "在目标投资池存在待处理流程");
        }
        return failures;
    }

    /**
     * 判断主项日志是否来自 Excel 导入或 Excel 清空
     *
     * @param adjustType 日志调整类型
     * @return true=Excel 导入或清空，false=其他调整来源
     */
    public static boolean isExcelType(String adjustType) {
        return "Excel导入".equals(adjustType) || "Excel清空".equals(adjustType);
    }
}
