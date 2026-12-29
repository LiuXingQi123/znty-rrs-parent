package com.znty.rrs.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.bo.SysScheduledTaskBo;
import com.znty.rrs.entity.schedule.ScheduledTaskInfoDto;
import com.znty.rrs.entity.schedule.ScheduledTaskReq;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.ScheduledTaskMapper;
import com.znty.rrs.schedule.DynamicTaskScheduler;
import com.znty.rrs.schedule.RrsScheduledTask;
import com.znty.rrs.schedule.ScheduledTaskResult;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 定时任务服务单元测试。
 */
public class ScheduledTaskServiceTest {

    /** 只收集统一执行入口的日志 */
    private final Logger logger = (Logger) LoggerFactory.getLogger(ScheduledTaskService.class);

    /** 本次测试打印的日志 */
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    /** 手动触发定期日志回调，测试无需等待 10 秒 */
    private final TaskScheduler taskScheduler = mock(TaskScheduler.class);

    /** 用于验证执行结束后取消定期日志 */
    private final ScheduledFuture<?> heartbeat = mock(ScheduledFuture.class);

    /** 模拟日志调度并收集服务器输出 */
    @Before
    public void captureRunLogs() {
        when(taskScheduler.scheduleWithFixedDelay(any(Runnable.class), any(Date.class), eq(10000L)))
                .thenAnswer(invocation -> heartbeat);
        logs.start();
        logger.addAppender(logs);
    }

    /** 移除本次测试的日志收集器 */
    @After
    public void stopCapturingRunLogs() {
        logger.detachAppender(logs);
        logs.stop();
    }

    @Test
    public void queryTaskListShouldReturnDbRows() {
        RrsScheduledTask task = mockTask("a");
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        SysScheduledTaskBo bo = new SysScheduledTaskBo();
        bo.setTaskCode("a");
        bo.setTaskName("任务A");
        bo.setCronExpression("0 0 2 * * ?");
        bo.setScheduleEnabled(1);
        when(mapper.queryTaskList()).thenReturn(Collections.singletonList(bo));
        when(scheduler.isScheduled("a")).thenReturn(true);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);

        List<ScheduledTaskInfoDto> list = service.queryTaskList();
        assertThat(list).hasSize(1);
        assertThat(list.get(0).isCodeRegistered()).isTrue();
    }

    /** 已有库表名称按任务编码标注，保留自定义文字和混合任务名称 */
    @Test
    public void queryTaskListShouldLabelCompanyAndBondScopes() {
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        SysScheduledTaskBo observer = new SysScheduledTaskBo();
        observer.setTaskCode(CompanyObserverPoolSyncService.TASK_CODE);
        observer.setTaskName("自定义观察名单");
        SysScheduledTaskBo bonds = new SysScheduledTaskBo();
        bonds.setTaskCode(CompanyNewBondAutoInService.TASK_CODE);
        bonds.setTaskName("补债（仅债券）");
        SysScheduledTaskBo expiry = new SysScheduledTaskBo();
        expiry.setTaskCode(AutoAdjustService.TASK_CODE);
        expiry.setTaskName("到期证券自动出池");
        SysScheduledTaskBo bondOutbound = new SysScheduledTaskBo();
        bondOutbound.setTaskCode(CompanyNotInPoolBondAutoOutService.TASK_CODE);
        bondOutbound.setTaskName("出池主体旗下债券自动出池");
        SysScheduledTaskBo absInbound = new SysScheduledTaskBo();
        absInbound.setTaskCode(CompanyAbsBondAutoInService.TASK_CODE);
        absInbound.setTaskName(CompanyAbsBondAutoInService.DEFAULT_TASK_NAME);
        when(mapper.queryTaskList()).thenReturn(Arrays.asList(observer, bonds, expiry, bondOutbound, absInbound));
        ScheduledTaskService service = new ScheduledTaskService(Collections.emptyList());
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", mock(DynamicTaskScheduler.class));

        assertThat(service.queryTaskList()).extracting(ScheduledTaskInfoDto::getTaskName)
                .containsExactly("自定义观察名单（仅主体）", "补债（仅债券）", "到期证券自动出池",
                        "出池主体旗下债券自动出池（仅债券）", CompanyAbsBondAutoInService.DEFAULT_TASK_NAME);
    }

    @Test
    public void queryTaskPageShouldReturnPagedRows() {
        RrsScheduledTask task = new HsPoolFullExcelExportService();
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        SysScheduledTaskBo bo = new SysScheduledTaskBo();
        bo.setTaskCode(task.getTaskCode());
        bo.setTaskName("任务A");
        bo.setCronExpression("0 0 2 * * ?");
        bo.setScheduleEnabled(1);
        when(mapper.queryTaskPage(any(ScheduledTaskReq.class))).thenReturn(Collections.singletonList(bo));
        when(scheduler.isScheduled(task.getTaskCode())).thenReturn(true);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setKeyword("任务");
        req.setScheduleEnabled(Boolean.TRUE);
        req.setPageIndex(1);
        req.setPageSize(10);
        PageResult<ScheduledTaskInfoDto> page = service.queryTaskPage(req);
        assertThat(page.getRecords()).hasSize(1);
        assertThat(page.getRecords().get(0).isCodeRegistered()).isTrue();
        assertThat(page.getRecords().get(0).getParamJson()).isNull();
        assertThat(page.getRecords().get(0).getParamDefaults()).hasSize(4)
                .containsEntry("poolIds", Collections.emptyList())
                .containsEntry("exportEmptyPool", true)
                .containsEntry("exportPoolWithoutHsName", false)
                .containsEntry("outputDir", null);
        assertThat(page.getPageIndex()).isEqualTo(1);
        assertThat(page.getPageSize()).isEqualTo(10);
        verify(mapper).queryTaskPage(any(ScheduledTaskReq.class));
    }

    @Test
    public void queryTaskPageShouldAcceptNullReq() {
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        when(mapper.queryTaskPage(any(ScheduledTaskReq.class))).thenReturn(Collections.<SysScheduledTaskBo>emptyList());

        ScheduledTaskService service = new ScheduledTaskService(Collections.<RrsScheduledTask>emptyList());
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);

        PageResult<ScheduledTaskInfoDto> page = service.queryTaskPage(null);
        assertThat(page.getRecords()).isEmpty();
        assertThat(page.getPageIndex()).isEqualTo(1);
        assertThat(page.getPageSize()).isEqualTo(20);
    }

    /** 验证两个全量任务使用相同的预填参数，增量额外提供首次起点占位 */
    @Test
    public void hsPoolTasksShouldExposeAllConfigDefaults() {
        HsPoolFullExcelExportService full = new HsPoolFullExcelExportService();
        HsPoolFullIncludingExpiredExcelExportService includingExpired =
                new HsPoolFullIncludingExpiredExcelExportService();
        HsPoolIncrementExcelExportService increment = new HsPoolIncrementExcelExportService();

        assertThat(includingExpired.getParamDefaults()).isEqualTo(full.getParamDefaults());
        assertThat(increment.getParamDefaults()).hasSize(5).containsAllEntriesOf(full.getParamDefaults())
                .containsEntry("repeatExportDays", 14);
    }

    @Test
    public void addTaskShouldPersist() {
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        when(scheduler.isValidCron(anyString())).thenReturn(true);
        SysScheduledTaskBo saved = new SysScheduledTaskBo();
        saved.setTaskCode("new_task");
        saved.setTaskName("新任务");
        saved.setCronExpression("0 0 1 * * ?");
        saved.setScheduleEnabled(0);
        when(mapper.queryTaskByCode("new_task")).thenReturn(null).thenReturn(saved);
        when(mapper.addTask(any(SysScheduledTaskBo.class))).thenReturn(1);

        ScheduledTaskService service = new ScheduledTaskService(Collections.<RrsScheduledTask>emptyList());
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode("new_task");
        req.setTaskName("新任务");
        req.setCronExpression("0 0 1 * * ?");
        req.setOperatorId("1");
        service.addTask(req);

        verify(mapper).addTask(any(SysScheduledTaskBo.class));
        // 无实现不挂载调度
        verify(scheduler, never()).schedule(anyString(), anyString(), any(Runnable.class));
    }

    @Test
    public void addTaskShouldRejectTaskCodeLongerThan50Chars() {
        ScheduledTaskService service = new ScheduledTaskService(Collections.<RrsScheduledTask>emptyList());
        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode(buildTaskCode(51));
        req.setTaskName("新任务");
        req.setCronExpression("0 0 1 * * ?");

        assertThatThrownBy(() -> service.addTask(req))
                .isInstanceOf(BizException.class)
                .hasMessage("任务编码须以字母开头，仅含字母数字下划线，长度 2~50");
    }

    @Test
    public void addTaskWithImplShouldScheduleWhenEnabled() {
        RrsScheduledTask task = mockTask("job_a");
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        when(scheduler.isValidCron(anyString())).thenReturn(true);
        SysScheduledTaskBo saved = new SysScheduledTaskBo();
        saved.setTaskCode("job_a");
        saved.setTaskName("任务");
        saved.setCronExpression("0 0 2 * * ?");
        saved.setScheduleEnabled(1);
        when(mapper.queryTaskByCode("job_a")).thenReturn(null).thenReturn(saved);
        when(mapper.addTask(any(SysScheduledTaskBo.class))).thenReturn(1);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode("job_a");
        req.setTaskName("任务");
        req.setCronExpression("0 0 2 * * ?");
        req.setScheduleEnabled(true);
        service.addTask(req);

        verify(scheduler).schedule(eq("job_a"), eq("0 0 2 * * ?"), any(Runnable.class));
    }

    @Test
    public void deleteTaskShouldSoftDelete() {
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        SysScheduledTaskBo existing = new SysScheduledTaskBo();
        existing.setTaskCode("a");
        existing.setTaskName("A");
        when(mapper.queryTaskByCode("a")).thenReturn(existing);

        ScheduledTaskService service = new ScheduledTaskService(Collections.<RrsScheduledTask>emptyList());
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode("a");
        req.setOperatorId("1");
        service.deleteTask(req);

        verify(scheduler).cancel("a");
        verify(mapper).deleteTaskSoft("a");
    }

    @Test
    public void editTaskShouldUpdate() {
        RrsScheduledTask task = mockTask("a");
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        when(scheduler.isValidCron(anyString())).thenReturn(true);
        SysScheduledTaskBo existing = new SysScheduledTaskBo();
        existing.setTaskCode("a");
        existing.setTaskName("旧名");
        existing.setCronExpression("0 0 2 * * ?");
        when(mapper.queryTaskByCode("a")).thenReturn(existing);
        when(mapper.editTask(any(SysScheduledTaskBo.class))).thenReturn(1);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode("a");
        req.setTaskName("新名");
        req.setCronExpression("0 0 3 * * ?");
        req.setScheduleEnabled(true);
        service.editTask(req);

        verify(mapper).editTask(any(SysScheduledTaskBo.class));
        verify(scheduler).schedule(eq("a"), eq("0 0 3 * * ?"), any(Runnable.class));
    }

    @Test
    public void executeTaskShouldRequireImpl() {
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        SysScheduledTaskBo conf = new SysScheduledTaskBo();
        conf.setTaskCode("a");
        when(mapper.queryTaskByCode("a")).thenReturn(conf);

        ScheduledTaskService service = new ScheduledTaskService(Collections.<RrsScheduledTask>emptyList());
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode("a");
        assertThatThrownBy(() -> service.executeTask(req))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("业务实现");
    }

    @Test
    public void executeTaskShouldRunImplWhenScheduleIsDisabled() {
        String taskCode = CompanyObserverPoolSyncService.TASK_CODE;
        RrsScheduledTask task = mockTask(taskCode);
        when(task.execute()).thenAnswer(invocation -> {
            assertThat(ScheduledAdjustLogHelper.taskLabel("默认任务名")).isEqualTo("【任务名称：自定义任务名（仅主体）】");
            return ScheduledTaskResult.success(taskCode, "默认任务名（仅主体）", "ok", 1, new Date(), 1L);
        });
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        SysScheduledTaskBo conf = new SysScheduledTaskBo();
        conf.setTaskCode(taskCode);
        conf.setTaskName("自定义任务名");
        conf.setScheduleEnabled(0);
        when(mapper.queryTaskByCode(taskCode)).thenReturn(conf);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);
        JobLockService jobLockService = executeTaskJobLock();
        ReflectionTestUtils.setField(service, "jobLockService", jobLockService);
        ReflectionTestUtils.setField(service, "taskScheduler", taskScheduler);

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode(taskCode);
        ScheduledTaskResult result = service.executeTask(req);
        assertThat(result.isSuccess()).isTrue();
        assertThat(ScheduledAdjustLogHelper.labelCurrentTask("人工调整")).isEqualTo("人工调整");
        verify(task, times(1)).execute();
        verify(mapper).addRunLog(any());
        verify(heartbeat).cancel(false);
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .filteredOn(line -> line.contains("trigger=manual"))
                .hasSize(2)
                .anyMatch(line -> line.contains("定时任务执行成功") && line.contains("影响条数=1"));
    }

    /** 长任务只按时间打印运行状态，失败后停止打印，服务器日志不展开业务明细 */
    @Test
    public void longTaskShouldLogElapsedTimeUntilFailure() {
        RrsScheduledTask task = mockTask("long_task");
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        SysScheduledTaskBo config = new SysScheduledTaskBo();
        config.setTaskCode("long_task");
        config.setTaskName("长任务");
        when(mapper.queryTaskByCode("long_task")).thenReturn(config);
        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "jobLockService", executeTaskJobLock());
        ReflectionTestUtils.setField(service, "taskScheduler", taskScheduler);
        long before = System.currentTimeMillis();
        when(task.execute()).thenAnswer(invocation -> {
            ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
            ArgumentCaptor<Date> firstRun = ArgumentCaptor.forClass(Date.class);
            verify(taskScheduler).scheduleWithFixedDelay(callback.capture(), firstRun.capture(), eq(10000L));
            assertThat(firstRun.getValue().getTime()).isBetween(before + 10000L, System.currentTimeMillis() + 10000L);
            verify(heartbeat, never()).cancel(false);
            callback.getValue().run();
            callback.getValue().run();
            return ScheduledTaskResult.failure("long_task", "长任务", "失败摘要", new Date(), 65000L, "逐条明细");
        });

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode("long_task");
        assertThat(service.executeTask(req).isSuccess()).isFalse();
        verify(heartbeat).cancel(false);
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(line -> line.contains("逐条明细"))
                .filteredOn(line -> line.contains("长任务 (long_task) trigger=manual"))
                .satisfiesExactly(
                        line -> assertThat(line).contains("定时任务开始执行"),
                        line -> assertThat(line).contains("定时任务仍在执行", "已用时="),
                        line -> assertThat(line).contains("定时任务仍在执行", "已用时="),
                        line -> assertThat(line).contains("定时任务执行失败", "耗时=", "影响条数=0"));
    }

    @Test
    public void cronTaskShouldSkipWithoutHistoryWhenLockIsHeldByAnotherNode() {
        RrsScheduledTask task = mockTask("a");
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "jobLockService", unavailableJobLock());

        ScheduledTaskResult result = ReflectionTestUtils.invokeMethod(service, "runTask",
                "a", "cron", "0", "系统", true);
        assertThat(result).isNull();
        verify(task, never()).execute();
        verify(mapper, never()).queryTaskByCode("a");
        verify(mapper, never()).addRunLog(any());
        verify(mapper, never()).editTaskLastRun(any(SysScheduledTaskBo.class));
    }

    @Test
    public void cronCallbackShouldOnlyRunWhenCurrentConfigIsEnabled() {
        RrsScheduledTask task = mockTask("a");
        when(task.execute()).thenReturn(ScheduledTaskResult.success("a", "任务A", "ok", 1, new Date(), 1L));
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        SysScheduledTaskBo enabled = new SysScheduledTaskBo();
        enabled.setTaskCode("a");
        enabled.setTaskName("任务A");
        enabled.setCronExpression("0 0 2 * * ?");
        enabled.setScheduleEnabled(1);
        when(mapper.queryTaskList()).thenReturn(Collections.singletonList(enabled));

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);
        ReflectionTestUtils.setField(service, "jobLockService", executeTaskJobLock());
        ReflectionTestUtils.setField(service, "taskScheduler", taskScheduler);
        service.initAfterStartup();

        ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(eq("a"), eq(enabled.getCronExpression()), callback.capture());
        SysScheduledTaskBo disabled = new SysScheduledTaskBo();
        disabled.setScheduleEnabled(0);
        when(mapper.queryTaskByCode("a")).thenReturn(disabled).thenReturn(null)
                .thenThrow(new IllegalStateException("读取任务配置失败")).thenReturn(enabled);

        callback.getValue().run();
        callback.getValue().run();
        callback.getValue().run();
        verify(task, never()).execute();
        verify(mapper, never()).addRunLog(any());
        verify(mapper, never()).editTaskLastRun(any(SysScheduledTaskBo.class));
        verify(taskScheduler, never()).scheduleWithFixedDelay(any(Runnable.class), any(Date.class), eq(10000L));

        callback.getValue().run();
        verify(task).execute();
        verify(heartbeat).cancel(false);
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(line -> line.contains("定时任务执行成功 任务A (a) trigger=cron"));
        verify(mapper).addRunLog(any());
        verify(mapper).editTaskLastRun(any(SysScheduledTaskBo.class));
    }

    @Test
    public void manualTaskShouldRejectWhenLockIsHeldByAnotherNode() {
        RrsScheduledTask task = mockTask("a");
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        SysScheduledTaskBo conf = new SysScheduledTaskBo();
        conf.setTaskCode("a");
        conf.setTaskName("任务A");
        when(mapper.queryTaskByCode("a")).thenReturn(conf);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);
        ReflectionTestUtils.setField(service, "jobLockService", unavailableJobLock());

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode("a");
        assertThatThrownBy(() -> service.executeTask(req))
                .isInstanceOf(BizException.class)
                .hasMessage("任务正在其他节点执行");
        verify(task, never()).execute();
        verify(mapper, never()).addRunLog(any());
    }

    @Test
    public void executeTaskShouldPersistFailureAndRethrowUnhandledException() {
        RrsScheduledTask task = mockTask("a");
        when(task.execute()).thenThrow(new IllegalStateException("测试异常"));
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);
        SysScheduledTaskBo conf = new SysScheduledTaskBo();
        conf.setTaskCode("a");
        conf.setTaskName("任务A");
        when(mapper.queryTaskByCode("a")).thenReturn(conf);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);
        ReflectionTestUtils.setField(service, "jobLockService", executeTaskJobLock());
        ReflectionTestUtils.setField(service, "taskScheduler", taskScheduler);

        ScheduledTaskReq req = new ScheduledTaskReq();
        req.setTaskCode("a");
        assertThatThrownBy(() -> service.executeTask(req))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("测试异常");
        verify(heartbeat).cancel(false);
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(line -> line.contains("定时任务执行失败 任务A (a) trigger=manual"));
        assertThat(ScheduledAdjustLogHelper.labelCurrentTask("人工调整")).isEqualTo("人工调整");
        verify(mapper).addRunLog(any());
        verify(mapper).editTaskLastRun(any(SysScheduledTaskBo.class));
    }

    @Test
    public void buildLockNameShouldUseReadablePrefixAndTaskCode() {
        ScheduledTaskService service = new ScheduledTaskService(Collections.<RrsScheduledTask>emptyList());
        String taskCode = buildTaskCode(50);

        String lockName = ReflectionTestUtils.invokeMethod(service, "buildLockName", taskCode);
        assertThat(lockName).isEqualTo("rrs_scheduled_" + taskCode);
        assertThat(lockName).hasSize(64);
    }

    /** 关闭本地调度后启动不挂载任务，但仍可查询已注册编码 */
    @Test
    public void initAfterStartupShouldSkipLocalMountWhenLocalScheduleDisabled() {
        RrsScheduledTask task = mockTask("a");
        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        DynamicTaskScheduler scheduler = mock(DynamicTaskScheduler.class);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", scheduler);
        ReflectionTestUtils.setField(service, "localScheduleEnabled", false);

        service.initAfterStartup();

        verify(mapper, never()).queryTaskList();
        verify(scheduler, never()).schedule(anyString(), anyString(), any(Runnable.class));
        assertThat(service.queryRegisteredTaskCodes()).containsExactly("a");
    }

    /** XXL-JOB 回调应跳过本地 schedule_enabled 校验，避免调度中心接管后误跳过 */
    @Test
    public void executeFromXxlJobShouldRunEvenWhenLocalScheduleDisabled() {
        RrsScheduledTask task = mockTask("a");
        Date startTime = new Date();
        ScheduledTaskResult expected = ScheduledTaskResult.success("a", "任务A", "完成", 3, startTime, 50L, "过程日志");
        when(task.execute()).thenReturn(expected);

        ScheduledTaskMapper mapper = mock(ScheduledTaskMapper.class);
        SysScheduledTaskBo config = new SysScheduledTaskBo();
        config.setTaskCode("a");
        config.setTaskName("任务A");
        config.setScheduleEnabled(0);
        when(mapper.queryTaskByCode("a")).thenReturn(config);

        ScheduledTaskService service = new ScheduledTaskService(Collections.singletonList(task));
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "dynamicTaskScheduler", mock(DynamicTaskScheduler.class));
        ReflectionTestUtils.setField(service, "jobLockService", executeTaskJobLock());
        ReflectionTestUtils.setField(service, "taskScheduler", taskScheduler);
        ReflectionTestUtils.setField(service, "localScheduleEnabled", false);

        ScheduledTaskResult result = service.executeFromXxlJob("a");

        assertThat(result).isSameAs(expected);
        verify(task).execute();
        verify(mapper).addRunLog(any());
        verify(mapper).editTaskLastRun(any(SysScheduledTaskBo.class));
    }

    private JobLockService executeTaskJobLock() {
        JobLockService jobLockService = mock(JobLockService.class);
        when(jobLockService.executeWithLock(anyString(), eq(0), any(Runnable.class))).thenAnswer(invocation -> {
            ((Runnable) invocation.getArguments()[2]).run();
            return true;
        });
        return jobLockService;
    }

    private JobLockService unavailableJobLock() {
        JobLockService jobLockService = mock(JobLockService.class);
        when(jobLockService.executeWithLock(anyString(), eq(0), any(Runnable.class))).thenReturn(false);
        return jobLockService;
    }

    private String buildTaskCode(int length) {
        StringBuilder taskCode = new StringBuilder("a");
        while (taskCode.length() < length) {
            taskCode.append('a');
        }
        return taskCode.toString();
    }

    private RrsScheduledTask mockTask(String code) {
        RrsScheduledTask task = mock(RrsScheduledTask.class);
        when(task.getTaskCode()).thenReturn(code);
        return task;
    }
}
