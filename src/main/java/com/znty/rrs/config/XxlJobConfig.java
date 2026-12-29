package com.znty.rrs.config;

import com.xxl.job.core.context.XxlJobHelper;
import com.xxl.job.core.executor.XxlJobExecutor;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import com.xxl.job.core.handler.IJobHandler;
import com.znty.rrs.schedule.ScheduledTaskResult;
import com.znty.rrs.schedule.TaskParamResolver;
import com.znty.rrs.service.ScheduledTaskService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import javax.annotation.Resource;
import java.util.List;

/**
 * XXL-JOB 执行器配置（桥接模式）
 *
 * 仅在 xxl.job.enabled=true 时启用，启动后按 {@link ScheduledTaskService#queryRegisteredTaskCodes()}
 * 为全部已注册的定时任务自动注册同名 JobHandler，统一回调 {@link ScheduledTaskService#executeFromXxlJob(String)}
 */
@Slf4j
@Configuration
@ConditionalOnProperty(prefix = "xxl.job", name = "enabled", havingValue = "true")
public class XxlJobConfig {

    /** 调度中心地址，多个地址用逗号分隔 */
    @Value("${xxl.job.admin.addresses}")
    private String adminAddresses;

    /** 调度中心与执行器通信令牌 */
    @Value("${xxl.job.admin.accessToken:}")
    private String accessToken;

    /** 调度中心回调超时时间（秒） */
    @Value("${xxl.job.admin.timeout:3}")
    private int timeout;

    /** 执行器 AppName，需与调度中心执行器配置一致 */
    @Value("${xxl.job.executor.appname:znty-rrs}")
    private String appname;

    /** 执行器注册地址，为空时自动使用 IP 与端口拼接 */
    @Value("${xxl.job.executor.address:}")
    private String address;

    /** 执行器 IP，为空时自动获取 */
    @Value("${xxl.job.executor.ip:}")
    private String ip;

    /** 执行器内嵌服务端口 */
    @Value("${xxl.job.executor.port:9998}")
    private int port;

    /** 执行器日志文件目录 */
    @Value("${xxl.job.executor.logpath:D:/logs/znty_rrs/xxl-job/jobhandler}")
    private String logPath;

    /** 执行器日志文件保留天数 */
    @Value("${xxl.job.executor.logretentiondays:30}")
    private int logRetentionDays;

    /** 定时任务编排服务 */
    @Resource
    private ScheduledTaskService scheduledTaskService;

    /**
     * 注册 XXL-JOB Spring 执行器并完成全部 RRS 定时任务处理器桥接
     *
     * 执行顺序：
     * 1. 按当前已注册的任务编码批量注册桥接 JobHandler
     * 2. 组装并初始化 XxlJobSpringExecutor 配置，交给 Spring 管理启停
     *
     * @return 初始化后的 XXL-JOB Spring 执行器
     */
    @Bean
    public XxlJobSpringExecutor xxlJobExecutor() {
        // 1. 按 taskCode 批量注册桥接处理器，确保启动接收调度前已全部就绪
        List<String> taskCodes = registerTaskHandlers();
        log.info("XXL-JOB 执行器已启用，桥接注册任务数={}，admin={}，appname={}，port={}",
                taskCodes.size(), adminAddresses, appname, port);

        // 2. 创建并配置执行器实例
        XxlJobSpringExecutor executor = new XxlJobSpringExecutor();
        executor.setAdminAddresses(adminAddresses);
        executor.setAccessToken(accessToken);
        executor.setTimeout(timeout);
        executor.setAppname(appname);
        executor.setAddress(address);
        executor.setIp(ip);
        executor.setPort(port);
        executor.setLogPath(logPath);
        executor.setLogRetentionDays(logRetentionDays);
        return executor;
    }

    /**
     * 将全部已注册的 RRS 定时任务编码注册为同名 XXL-JOB 处理器
     *
     * 执行顺序：
     * 1. 获取全部已注册的任务编码
     * 2. 逐个注册 {@link RrsXxlJobHandler}，保证 JobHandler 与 task_code 一一对应
     *
     * @return 已注册的任务编码列表
     */
    List<String> registerTaskHandlers() {
        // 1. 读取已注册的 RRS 任务编码
        List<String> taskCodes = scheduledTaskService.queryRegisteredTaskCodes();
        // 2. 逐个注册桥接处理器
        for (String taskCode : taskCodes) {
            XxlJobExecutor.registJobHandler(taskCode, new RrsXxlJobHandler(taskCode, scheduledTaskService));
        }
        return taskCodes;
    }

    /**
     * RRS 定时任务到 XXL-JOB 的桥接处理器
     *
     * 收到调度请求后调用 {@link ScheduledTaskService#executeFromXxlJob(String)}，
     * 并将结果摘要与过程日志同步写入 XXL-JOB 执行日志
     */
    static class RrsXxlJobHandler extends IJobHandler {

        /** 对应的 RRS 任务编码 */
        private final String taskCode;

        /** 定时任务编排服务 */
        private final ScheduledTaskService scheduledTaskService;

        /**
         * 创建指定任务编码的桥接处理器
         *
         * @param taskCode 任务编码
         * @param scheduledTaskService 定时任务编排服务
         */
        RrsXxlJobHandler(String taskCode, ScheduledTaskService scheduledTaskService) {
            this.taskCode = taskCode;
            this.scheduledTaskService = scheduledTaskService;
        }

        /**
         * 执行一次桥接调度并回传结果给 XXL-JOB
         *
         * 执行顺序：
         * 1. 记录开始日志并调用统一执行入口
         * 2. 返回 null 表示其他节点正在执行，标记成功跳过
         * 3. 同步摘要与过程日志到 XXL-JOB，并按业务成败设置回调状态
         * 4. 捕获执行异常时写入异常堆栈并标记失败
         */
        @Override
        public void execute() {
            // 1. 标记当前线程由 XXL-JOB 驱动的任务编码并记录开始日志
            String jobParam = XxlJobHelper.getJobParam();
            if (StringUtils.hasText(jobParam)) {
                XxlJobHelper.log("使用 XXL-JOB 透传参数覆盖库表 param_json");
            }
            XxlJobHelper.log("开始执行 RRS 定时任务: taskCode={}", taskCode);
            TaskParamResolver.setActiveTaskCode(taskCode);
            try {
                ScheduledTaskResult result = scheduledTaskService.executeFromXxlJob(taskCode);
                // 2. 其他实例持锁跳过时不触发告警
                if (result == null) {
                    String skipMessage = "任务正在其他节点执行，本次跳过";
                    XxlJobHelper.log(skipMessage);
                    XxlJobHelper.handleSuccess(skipMessage);
                    return;
                }
                // 3. 同步摘要、耗时及影响条数（过程日志已由 TaskDetailLog 实时写入执行日志，避免重复输出），再回传成败状态
                XxlJobHelper.log("执行结束: success={}，耗时={}ms，影响条数={}，摘要={}",
                        result.isSuccess(), result.getDurationMs(), result.getAffectedCount(), result.getMessage());
                if (result.isSuccess()) {
                    XxlJobHelper.handleSuccess(result.getMessage());
                } else {
                    XxlJobHelper.handleFail(result.getMessage());
                }
            } catch (Exception e) {
                // 4. 异常时写堆栈并标记失败，供 XXL-JOB 告警或重试
                XxlJobHelper.log(e);
                String message = StringUtils.hasText(e.getMessage()) ? e.getMessage() : e.getClass().getSimpleName();
                XxlJobHelper.handleFail("执行异常: " + message);
            } finally {
                // 5. 执行结束务必清理线程上下文，避免线程复用串参
                TaskParamResolver.setActiveTaskCode(null);
            }
        }
    }
}
