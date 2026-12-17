package com.znty.rrs.service;

import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.securitypooladjust.SecurityInfoDetailDto;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 证券池单笔手工调库审批通过回写证券主档测试
 */
public class SecurityPoolAdjustMasterSyncTest {

    /** 单笔手工调库审批通过时应按证券代码去重回写分析文本、转换价值与转股溢价率，Excel 与批量不回写 */
    @Test
    public void applyPoolStatusChangesShouldSyncManualSnapshotToMaster() {
        SecurityPoolAdjustMapper mapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService service = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", mapper);

        IpAdjustLogBo manualIn = new IpAdjustLogBo();
        manualIn.setId(21L);
        manualIn.setSecurityCode("CB001.SH");
        manualIn.setAdjustType("手工调整");
        manualIn.setAdjustMode("调入");
        manualIn.setTargetPoolName("信用债一级库");

        IpAdjustLogBo mutexOut = new IpAdjustLogBo();
        mutexOut.setId(22L);
        mutexOut.setSecurityCode("CB001.SH");
        mutexOut.setAdjustType("互斥调整");
        mutexOut.setAdjustMode("调出");
        mutexOut.setTargetPoolId(2L);
        mutexOut.setTargetPoolName("信用债二级库");

        SecurityInfoDetailDto snapshot = new SecurityInfoDetailDto();
        snapshot.setWindCode("CB001.SH");
        snapshot.setValueAnalysis("可转债价值分析");
        snapshot.setConvertValue(new BigDecimal("106.2500"));
        snapshot.setConvertPremiumRate(new BigDecimal("12.3500"));
        snapshot.setFundUse("补充流动资金");
        snapshot.setPromptReason("观察下修条款");
        snapshot.setIssuerAnalysis("主体分析正文");
        snapshot.setSecurityAnalysis("证券分析正文");
        when(mapper.querySecuritySnapshotDetailByAdjustLogId(21L, "CB001.SH")).thenReturn(snapshot);
        when(mapper.addPoolStatus(manualIn)).thenReturn(1);
        when(mapper.deletePoolStatusSoft("CB001.SH", 2L)).thenReturn(1);

        service.applyPoolStatusChanges(Arrays.asList(manualIn, mutexOut));
        verify(mapper, times(1)).editSecurityInfoAnalysisFromSnapshot(snapshot);

        // Excel 导入不应覆盖主档的分析内容和转股信息
        SecurityPoolAdjustMapper excelMapper = mock(SecurityPoolAdjustMapper.class);
        SecurityPoolAdjustService excelService = AbsIdentityTestSupport.withIdentity(new SecurityPoolAdjustService());
        ReflectionTestUtils.setField(excelService, "securityPoolAdjustMapper", excelMapper);
        IpAdjustLogBo excelLog = new IpAdjustLogBo();
        excelLog.setId(23L);
        excelLog.setSecurityCode("CB001.SH");
        excelLog.setAdjustType("Excel导入");
        excelLog.setAdjustMode("调入");
        when(excelMapper.addPoolStatus(excelLog)).thenReturn(1);

        excelService.applyPoolStatusChanges(Collections.singletonList(excelLog));
        verify(excelMapper, never()).editSecurityInfoAnalysisFromSnapshot(any());
    }
}
