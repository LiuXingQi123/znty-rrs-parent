package com.znty.rrs.schedule;

import com.xxl.job.core.context.XxlJobContext;
import com.xxl.job.core.context.XxlJobHelper;
import org.springframework.util.StringUtils;

/**
 * 解析定时任务运行时使用的扩展参数 JSON
 *
 * 从 XXL-JOB 触发且传入了非空参数时，优先使用 XXL-JOB 透传的参数
 * 其他场景（本地 Cron、RRS 手动触发、XXL-JOB 参数留空）回退使用库表 sys_scheduled_task.param_json
 */
public final class TaskParamResolver {

    /** 当前线程正在由 XXL-JOB 驱动的任务编码，避免跨任务读取配置时误被覆盖 */
    private static final ThreadLocal<String> ACTIVE_XXL_JOB_TASK_CODE = new ThreadLocal<>();

    /** 工具类不允许实例化 */
    private TaskParamResolver() {
    }

    /**
     * 设置或清理当前线程由 XXL-JOB 驱动的任务编码
     *
     * 执行顺序：
     * 1. 任务编码为空时移除线程上下文
     * 2. 有值时写入线程上下文供参数解析核对
     *
     * @param taskCode 任务编码，传 null 表示清理
     */
    public static void setActiveTaskCode(String taskCode) {
        // 1. 为空时清理避免线程复用串参
        if (!StringUtils.hasText(taskCode)) {
            ACTIVE_XXL_JOB_TASK_CODE.remove();
            return;
        }
        // 2. 记录当前正在执行的任务编码
        ACTIVE_XXL_JOB_TASK_CODE.set(taskCode);
    }

    /**
     * 解析指定任务本次执行应使用的扩展参数 JSON
     *
     * 执行顺序：
     * 1. 若当前处于 XXL-JOB 上下文且任务编码匹配，优先读取并去空白返回 XXL-JOB 透传参数
     * 2. 未透传或非 XXL-JOB 触发时，回退返回库表参数（空白时返回 null）
     *
     * @param taskCode 当前任务编码
     * @param dbParamJson 库表 sys_scheduled_task.param_json 原值
     * @return 生效的扩展参数 JSON 原文，均为空时返回 null
     */
    public static String resolve(String taskCode, String dbParamJson) {
        // 1. 仅对当前 XXL-JOB 驱动的任务优先使用透传参数
        if (XxlJobContext.getXxlJobContext() != null
                && taskCode != null
                && taskCode.equals(ACTIVE_XXL_JOB_TASK_CODE.get())) {
            String jobParam = XxlJobHelper.getJobParam();
            if (StringUtils.hasText(jobParam)) {
                return jobParam.trim();
            }
        }
        // 2. 回退使用库表保存的扩展参数
        return StringUtils.hasText(dbParamJson) ? dbParamJson.trim() : null;
    }
}
