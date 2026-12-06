package com.znty.rrs.service;

import com.znty.rrs.entity.bo.TempFundCodeBo;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.TempFundCodeMapper;
import com.znty.rrs.schedule.ScheduledTaskResult;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 基金临时代码定时自动替换任务测试 */
public class FundTempCodeReplaceServiceTest {

    private TempFundCodeMapper tempFundCodeMapper;
    private TempFundCodeService tempFundCodeService;
    private FundTempCodeReplaceService service;

    @Before
    public void setUp() {
        tempFundCodeMapper = mock(TempFundCodeMapper.class);
        tempFundCodeService = mock(TempFundCodeService.class);
        service = new FundTempCodeReplaceService();
        ReflectionTestUtils.setField(service, "tempFundCodeMapper", tempFundCodeMapper);
        ReflectionTestUtils.setField(service, "tempFundCodeService", tempFundCodeService);
    }

    /** 验证任务编码和说明文本非空且与注册编码一致 */
    @Test
    public void shouldExposeTaskCodeAndParamHelp() {
        assertThat(service.getTaskCode()).isEqualTo("fund_temp_code_replace");
        assertThat(service.getParamHelp()).contains("rrs_temp_fund_code").contains("adjuster_id=0");
    }

    /** 无候选记录时正常返回成功且处理数量为零 */
    @Test
    public void executeShouldSucceedWhenNoCandidates() {
        when(tempFundCodeMapper.queryJobReadyTempFundCodeList()).thenReturn(Collections.emptyList());

        ScheduledTaskResult result = service.execute();

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getAffectedCount()).isZero();
        assertThat(result.getMessage()).contains("0 条");
    }

    /** 多条候选全部替换成功时返回成功并逐条委托定时转正入口 */
    @Test
    public void executeShouldReplaceAllReadyCandidates() {
        TempFundCodeBo first = buildRow(1L, "TMP001", "000001.OF");
        TempFundCodeBo second = buildRow(2L, "TMP002", "000002.OF");
        when(tempFundCodeMapper.queryJobReadyTempFundCodeList()).thenReturn(Arrays.asList(first, second));

        ScheduledTaskResult result = service.execute();

        verify(tempFundCodeService).editTempFundCodeToUpdatedByJob(1L);
        verify(tempFundCodeService).editTempFundCodeToUpdatedByJob(2L);
        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getAffectedCount()).isEqualTo(2);
        assertThat(result.getDetailLog()).contains("TMP001").contains("TMP002");
    }

    /** 单条替换失败时继续处理其余候选并在汇总结果中标记失败 */
    @Test
    public void executeShouldContinueOnSingleFailureAndReturnFailureSummary() {
        TempFundCodeBo first = buildRow(1L, "TMP001", "000001.OF");
        TempFundCodeBo second = buildRow(2L, "TMP002", "000002.OF");
        when(tempFundCodeMapper.queryJobReadyTempFundCodeList()).thenReturn(Arrays.asList(first, second));
        doThrow(new BizException("正式基金已有调库操作记录")).when(tempFundCodeService).editTempFundCodeToUpdatedByJob(1L);

        ScheduledTaskResult result = service.execute();

        verify(tempFundCodeService).editTempFundCodeToUpdatedByJob(1L);
        verify(tempFundCodeService).editTempFundCodeToUpdatedByJob(2L);
        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getMessage()).contains("扫描 2 条，成功 1 条，失败 1 条");
        assertThat(result.getDetailLog()).contains("正式基金已有调库操作记录").contains("TMP002");
    }

    private TempFundCodeBo buildRow(Long id, String tempCode, String formalCode) {
        TempFundCodeBo row = new TempFundCodeBo();
        row.setId(id);
        row.setTempFundCode(tempCode);
        row.setFundCode(formalCode);
        return row;
    }
}
