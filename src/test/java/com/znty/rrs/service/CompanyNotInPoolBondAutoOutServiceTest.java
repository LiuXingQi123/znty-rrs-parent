package com.znty.rrs.service;

import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.AuditStatus;
import com.znty.rrs.entity.bo.CompanyBondTypeScopeBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.schedule.ScheduledAdjustCandidateDto;
import com.znty.rrs.entity.schedule.PoolSecurityRowDto;
import com.znty.rrs.entity.bo.SysScheduledTaskBo;
import com.znty.rrs.mapper.AutoAdjustMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.ScheduledTaskMapper;
import com.znty.rrs.mapper.SecurityPoolAdjustMapper;
import com.znty.rrs.schedule.ScheduledTaskResult;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 主体不在池债券自动出池单元测试
 */
@RunWith(Parameterized.class)
public class CompanyNotInPoolBondAutoOutServiceTest {

    @Parameterized.Parameters
    public static Object[] independentStatusCases() {
        return new Object[]{false, true};
    }

    /** 撤销跟随记录后，目标池是否仍有其他有效入池依据 */
    @Parameterized.Parameter
    public boolean independentStatusRemains;

    /** 批量查询后保留在途债券，撤销最后一条入池依据时才记出池日志 */
    @Test
    public void execute_ShouldOutBondWhenCompanyNotInPool() {
        AutoAdjustMapper autoAdjustMapper = mock(AutoAdjustMapper.class);
        SecurityPoolAdjustMapper securityPoolAdjustMapper = mock(SecurityPoolAdjustMapper.class);
        InvestmentPoolMapper investmentPoolMapper = mock(InvestmentPoolMapper.class);
        ScheduledTaskMapper scheduledTaskMapper = mock(ScheduledTaskMapper.class);
        CompanyNotInPoolBondAutoOutService service = AbsIdentityTestSupport.withIdentity(new CompanyNotInPoolBondAutoOutService());
        ReflectionTestUtils.setField(service, "autoAdjustMapper", autoAdjustMapper);
        AutoAdjustTestSupport.bindExcelExclusion(service);
        ReflectionTestUtils.setField(service, "securityPoolAdjustMapper", securityPoolAdjustMapper);
        ReflectionTestUtils.setField(service, "investmentPoolMapper", investmentPoolMapper);
        ReflectionTestUtils.setField(service, "scheduledTaskMapper", scheduledTaskMapper);
        AutoAdjustTestSupport.bindPoolScope(service, autoAdjustMapper);
        CompanyNewBondAutoInService inbound = mock(CompanyNewBondAutoInService.class);
        ReflectionTestUtils.setField(service, "companyNewBondAutoInService", inbound);
        when(inbound.resolveInboundMappings(any())).thenReturn(Collections.singletonList(new long[]{16L, 15L}));

        SysScheduledTaskBo conf = new SysScheduledTaskBo();
        conf.setTaskName("主体不在池债券自动出池");
        conf.setParamJson("{\"poolIds\":[15]}");
        when(scheduledTaskMapper.queryTaskByCode(CompanyNotInPoolBondAutoOutService.TASK_CODE)).thenReturn(conf);
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(15L);
        pool.setPoolName("债券禁止库");
        pool.setPoolType("forbidden");
        when(investmentPoolMapper.queryPoolList()).thenReturn(Collections.singletonList(pool));

        ScheduledAdjustCandidateDto bond = new ScheduledAdjustCandidateDto();
        bond.setTargetPoolId(15L);
        bond.setSecurityCode("B001");
        bond.setPoolStatusId(123L);
        bond.setSecurityShortName("某债");
        bond.setIssuerCode("C001");
        bond.setIssuerName("测试集团");
        ScheduledAdjustCandidateDto pending = new ScheduledAdjustCandidateDto();
        pending.setTargetPoolId(15L);
        pending.setSecurityCode("B002");
        pending.setPoolStatusId(124L);
        when(autoAdjustMapper.queryCompanyFollowedBondsForAutoOut(Collections.singleton(15L)))
                .thenReturn(Arrays.asList(bond, pending));
        when(autoAdjustMapper.deleteCompanyFollowedBondStatus(123L)).thenReturn(1);
        PoolSecurityRowDto inPool = new PoolSecurityRowDto();
        inPool.setSecurityCode("B001");
        inPool.setPoolId(15L);
        when(autoAdjustMapper.queryActiveSecurityPoolRows(Arrays.asList("B001", "B002")))
                .thenReturn(independentStatusRemains ? Arrays.asList(inPool, inPool) : Collections.singletonList(inPool));
        when(autoAdjustMapper.queryPendingSecurityCodes(Arrays.asList("B001", "B002")))
                .thenReturn(Collections.singletonList("B002"));
        when(securityPoolAdjustMapper.addAdjustLog(any(IpAdjustLogBo.class))).thenReturn(1);

        ScheduledTaskResult result = service.execute();

        assertThat(result.isSuccess()).isTrue();
        verify(autoAdjustMapper).deleteCompanyFollowedBondStatus(123L);
        verify(autoAdjustMapper, never()).deleteCompanyFollowedBondStatus(124L);
        verify(autoAdjustMapper).queryActiveSecurityPoolRows(Arrays.asList("B001", "B002"));
        verify(autoAdjustMapper).queryPendingSecurityCodes(Arrays.asList("B001", "B002"));
        verify(securityPoolAdjustMapper, never()).querySecurityCurrentPoolIdList(any());
        if (independentStatusRemains) {
            assertThat(result.getAffectedCount()).isZero();
            verify(securityPoolAdjustMapper, never()).addAdjustLog(any());
            return;
        }
        assertThat(result.getAffectedCount()).isEqualTo(1);
        assertThat(result.getMessage()).contains("实际出池 1 条", "[15, 16]");
        assertThat(bond.getAdjustMode()).isEqualTo(AdjustMode.OUT.getCode());
        assertThat(bond.getAuditStatus()).isEqualTo(AuditStatus.APPROVED.getCode());
        assertThat(bond.getAdjustReason())
                .isEqualTo("【任务名称：主体不在池债券自动出池（仅债券）】（发行主体：测试集团/C001；主体未在任一依据池：[15, 16]）");
        assertThat(bond.getAdjustAdvice()).isNull();
        assertThat(bond.getAdjustBatchNo()).matches("BOND\\d{17}2001");
        assertThat(result.getDetailLog()).doesNotContain("批次号");
    }

    @Test
    public void parseParamMappings_ShouldAcceptPoolIdsAndMappings() {
        CompanyNotInPoolBondAutoOutService service = AbsIdentityTestSupport.withIdentity(new CompanyNotInPoolBondAutoOutService());
        assertThat(service.parseParamMappings("{\"poolIds\":[15]}")).hasSize(1);
        assertThat(service.parseParamMappings(
                "{\"mappings\":[{\"bondPoolId\":15,\"companyPoolId\":16}]}").get(0))
                .containsExactly(15L, 16L);
        assertThat(service.parseParamMappings("{}")).isEmpty();
    }
}
