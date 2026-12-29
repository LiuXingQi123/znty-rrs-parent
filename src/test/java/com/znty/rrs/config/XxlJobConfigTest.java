package com.znty.rrs.config;

import com.xxl.job.core.context.XxlJobContext;
import com.xxl.job.core.executor.XxlJobExecutor;
import com.xxl.job.core.handler.IJobHandler;
import com.znty.rrs.schedule.ScheduledTaskResult;
import com.znty.rrs.schedule.TaskDetailLog;
import com.znty.rrs.schedule.TaskParamResolver;
import com.znty.rrs.service.ScheduledTaskService;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * XXL-JOB 桥接配置与处理器单元测试
 */
public class XxlJobConfigTest {

    /** 临时目录，用于验证实时写入 XXL-JOB 日志文件 */
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    /** 每个测试使用的模拟 XXL-JOB 上下文 */
    private XxlJobContext context;

    /** 初始化线程上下文，便于断言回调码和消息 */
    @Before
    public void setUp() {
        context = new XxlJobContext(1L, "{}", "", 0, 1);
        XxlJobContext.setXxlJobContext(context);
    }

    /** 清理线程上下文，避免影响其他用例 */
    @After
    public void tearDown() {
        TaskParamResolver.setActiveTaskCode(null);
        XxlJobContext.setXxlJobContext(null);
    }

    /** 验证启动注册会为全部任务编码挂载同名 JobHandler */
    @Test
    public void registerTaskHandlersShouldRegisterAllTaskCodes() {
        ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
        when(scheduledTaskService.queryRegisteredTaskCodes())
                .thenReturn(Arrays.asList("task_alpha", "task_beta"));

        XxlJobConfig config = new XxlJobConfig();
        ReflectionTestUtils.setField(config, "scheduledTaskService", scheduledTaskService);

        List<String> registered = config.registerTaskHandlers();

        assertThat(registered).containsExactly("task_alpha", "task_beta");
        assertThat(XxlJobExecutor.loadJobHandler("task_alpha")).isInstanceOf(XxlJobConfig.RrsXxlJobHandler.class);
        assertThat(XxlJobExecutor.loadJobHandler("task_beta")).isInstanceOf(XxlJobConfig.RrsXxlJobHandler.class);
    }

    /** 验证执行成功时回调 200 并透传结果说明 */
    @Test
    public void handlerShouldReportSuccessWhenTaskSucceeds() throws Exception {
        ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
        ScheduledTaskResult result = ScheduledTaskResult.success("task_ok", "成功任务", "执行完成", 2, new Date(), 10L, "明细");
        when(scheduledTaskService.executeFromXxlJob("task_ok")).thenReturn(result);

        IJobHandler handler = new XxlJobConfig.RrsXxlJobHandler("task_ok", scheduledTaskService);
        handler.execute();

        verify(scheduledTaskService).executeFromXxlJob("task_ok");
        assertThat(context.getHandleCode()).isEqualTo(XxlJobContext.HANDLE_CODE_SUCCESS);
        assertThat(context.getHandleMsg()).isEqualTo("执行完成");
    }

    /** 验证执行失败时回调 500 并透传失败原因 */
    @Test
    public void handlerShouldReportFailWhenTaskFails() throws Exception {
        ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
        ScheduledTaskResult result = ScheduledTaskResult.failure("task_fail", "失败任务", "参数非法", new Date(), 10L, "明细");
        when(scheduledTaskService.executeFromXxlJob("task_fail")).thenReturn(result);

        IJobHandler handler = new XxlJobConfig.RrsXxlJobHandler("task_fail", scheduledTaskService);
        handler.execute();

        assertThat(context.getHandleCode()).isEqualTo(XxlJobContext.HANDLE_CODE_FAIL);
        assertThat(context.getHandleMsg()).isEqualTo("参数非法");
    }

    /** 验证其他节点持锁跳过时回调 200，不误报失败告警 */
    @Test
    public void handlerShouldReportSuccessSkipWhenResultIsNull() throws Exception {
        ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
        when(scheduledTaskService.executeFromXxlJob("task_skip")).thenReturn(null);

        IJobHandler handler = new XxlJobConfig.RrsXxlJobHandler("task_skip", scheduledTaskService);
        handler.execute();

        assertThat(context.getHandleCode()).isEqualTo(XxlJobContext.HANDLE_CODE_SUCCESS);
        assertThat(context.getHandleMsg()).contains("跳过");
    }

    /** 验证未捕获异常时回调 500 并保留异常摘要 */
    @Test
    public void handlerShouldReportFailWhenTaskThrows() throws Exception {
        ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
        when(scheduledTaskService.executeFromXxlJob("task_err")).thenThrow(new IllegalStateException("数据库异常"));

        IJobHandler handler = new XxlJobConfig.RrsXxlJobHandler("task_err", scheduledTaskService);
        handler.execute();

        assertThat(context.getHandleCode()).isEqualTo(XxlJobContext.HANDLE_CODE_FAIL);
        assertThat(context.getHandleMsg()).contains("数据库异常");
    }

    /** 验证 TaskDetailLog 在 XXL-JOB 上下文中会实时写入执行日志文件，且不影响本地汇总文本 */
    @Test
    public void taskDetailLogShouldStreamToXxlJobLogImmediately() throws Exception {
        Path logFile = temporaryFolder.newFile("stream-test.log").toPath();
        XxlJobContext streamContext = new XxlJobContext(1L, "{}", logFile.toString(), 0, 1);
        XxlJobContext.setXxlJobContext(streamContext);

        TaskDetailLog detailLog = new TaskDetailLog();
        detailLog.line("第一步：开始扫描");
        detailLog.line("WARN", "发现一条待处理记录");

        String fileContent = new String(Files.readAllBytes(logFile), StandardCharsets.UTF_8);
        assertThat(fileContent).contains("第一步：开始扫描");
        assertThat(fileContent).contains("[WARN] 发现一条待处理记录");
        assertThat(detailLog.build()).contains("第一步：开始扫描").contains("[WARN] 发现一条待处理记录");
    }

    /** 验证非 XXL-JOB 上下文时 TaskDetailLog 仍正常收集本地过程日志 */
    @Test
    public void taskDetailLogShouldKeepLocalBufferWithoutXxlJobContext() {
        XxlJobContext.setXxlJobContext(null);

        TaskDetailLog detailLog = new TaskDetailLog();
        detailLog.line("仅本地日志");

        assertThat(detailLog.build()).contains("仅本地日志");
    }

    /** 验证 XXL-JOB 透传参数优先覆盖库表 param_json，空参或任务编码不匹配时回退库表 */
    @Test
    public void taskParamResolverShouldPreferXxlJobParamForActiveTaskOnly() {
        XxlJobContext paramContext = new XxlJobContext(1L, " {\"poolIds\":[16]} ", "", 0, 1);
        XxlJobContext.setXxlJobContext(paramContext);
        TaskParamResolver.setActiveTaskCode("task_a");

        assertThat(TaskParamResolver.resolve("task_a", "{\"poolIds\":[15]}"))
                .isEqualTo("{\"poolIds\":[16]}");
        // 跨任务读取配置时不能被当前任务透传参数覆盖
        assertThat(TaskParamResolver.resolve("task_b", "{\"poolIds\":[17]}"))
                .isEqualTo("{\"poolIds\":[17]}");

        // XXL-JOB 参数为空白时回退库表参数
        XxlJobContext blankContext = new XxlJobContext(1L, "   ", "", 0, 1);
        XxlJobContext.setXxlJobContext(blankContext);
        assertThat(TaskParamResolver.resolve("task_a", " {\"poolIds\":[15]} "))
                .isEqualTo("{\"poolIds\":[15]}");
    }

    /** 验证桥接处理器执行结束后会清理任务编码上下文，避免线程复用串参 */
    @Test
    public void handlerShouldClearActiveTaskCodeAfterExecution() throws Exception {
        ScheduledTaskService scheduledTaskService = mock(ScheduledTaskService.class);
        XxlJobContext paramContext = new XxlJobContext(1L, "{\"poolIds\":[16]}", "", 0, 1);
        XxlJobContext.setXxlJobContext(paramContext);
        when(scheduledTaskService.executeFromXxlJob("task_clean")).thenAnswer(inv -> {
            assertThat(TaskParamResolver.resolve("task_clean", "{\"poolIds\":[15]}"))
                    .isEqualTo("{\"poolIds\":[16]}");
            return ScheduledTaskResult.success("task_clean", "清理测试", "完成", 1, new Date(), 5L, null);
        });

        IJobHandler handler = new XxlJobConfig.RrsXxlJobHandler("task_clean", scheduledTaskService);
        handler.execute();

        // 执行结束已清理上下文，再解析应回退库表参数
        assertThat(TaskParamResolver.resolve("task_clean", "{\"poolIds\":[15]}"))
                .isEqualTo("{\"poolIds\":[15]}");
    }
}
