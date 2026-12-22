package com.znty.rrs.service;

import com.znty.rrs.common.enums.RuleType;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.AutoAdjustMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.schedule.TaskDetailLog;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 自动调库扫描池并集解析单元测试。
 */
public class AutoAdjustPoolScopeHelperTest {

    /** 日期偏移省略时返回 null，显式配置支持零、正数和负数 */
    @Test
    public void maturityOffsetDaysShouldDefaultAndAcceptSignedIntegers() {
        assertThat(AutoAdjustPoolScopeHelper.parseMaturityOffsetDays(null)).isNull();
        assertThat(AutoAdjustPoolScopeHelper.parseMaturityOffsetDays(" ")).isNull();
        assertThat(AutoAdjustPoolScopeHelper.parseMaturityOffsetDays("{}")).isNull();
        assertThat(AutoAdjustPoolScopeHelper.parseMaturityOffsetDays("{\"poolIds\":[15]}")).isNull();
        for (int days : new int[]{0, 1, 3, -1, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            assertThat(AutoAdjustPoolScopeHelper.parseMaturityOffsetDays(
                    "{\"maturityOffsetDays\":" + days + "}")).isEqualTo(days);
        }
    }

    /** 非整数和超出 int 范围的配置必须明确失败，不能静默改成默认值 */
    @Test
    public void maturityOffsetDaysShouldRejectInvalidValues() {
        for (String value : new String[]{"null", "\"3\"", "true", "1.5", "1.0", "[]", "{}",
                "2147483648", "-2147483649"}) {
            assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseMaturityOffsetDays(
                    "{\"maturityOffsetDays\":" + value + "}"))
                    .isInstanceOf(BizException.class).hasMessageContaining("maturityOffsetDays");
        }
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseMaturityOffsetDays("[]"))
                .isInstanceOf(BizException.class).hasMessageContaining("JSON 对象");
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseMaturityOffsetDays("{broken}"))
                .isInstanceOf(BizException.class).hasMessageContaining("JSON 解析失败");
    }

    @Test
    public void parseOptionalPoolIdsShouldAllowEmpty() {
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalPoolIds(null)).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalPoolIds("{}")).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalPoolIds("{\"poolIds\":[]}")).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalPoolIds("{\"poolIds\":[15,16]}"))
                .containsExactly(15L, 16L);
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalPoolIds("15-15"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalPoolIds("{\"poolIds\":'123'}"))
                .isInstanceOf(BizException.class);
    }

    /** 排除池 ID 和排除证券类型支持省略、空数组和合法值，CRMW 池自动豁免 crmw 类型 */
    @Test
    public void parseExcludeParamsAndEffectiveCrmwRuleShouldWork() {
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds(null)).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds("{}")).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds("{\"excludePoolIds\":null}")).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds("{\"excludePoolIds\":[16,23,16]}"))
                .containsExactly(16L, 23L);
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds("{\"excludePoolIds\":16}"))
                .isInstanceOf(BizException.class).hasMessageContaining("excludePoolIds");
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds("{\"excludePoolIds\":[\"16\"]}"))
                .isInstanceOf(BizException.class).hasMessageContaining("excludePoolIds");

        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(null)).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes("{}")).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes("{\"excludeSecurityTypes\":null}")).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":[\" CRMW \",\"Treasury_Bond\",\"crmw\"]}")).containsExactly("crmw", "treasury_bond");
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":\"crmw\"}")).isInstanceOf(BizException.class)
                .hasMessageContaining("excludeSecurityTypes");
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":[\"\"]}")).isInstanceOf(BizException.class)
                .hasMessageContaining("excludeSecurityTypes");

        InvestmentPoolBo normalPool = new InvestmentPoolBo();
        normalPool.setPoolType("credit_bond");
        InvestmentPoolBo crmwPool = new InvestmentPoolBo();
        crmwPool.setPoolType("crmw");
        Set<String> types = AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":[\"crmw\",\"treasury_bond\"]}");
        assertThat(AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(types, normalPool))
                .containsExactly("crmw", "treasury_bond");
        assertThat(AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(types, crmwPool))
                .containsExactly("treasury_bond");
        assertThat(AutoAdjustPoolScopeHelper.isSecurityTypeExcluded("CRMW",
                AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(types, normalPool))).isTrue();
        assertThat(AutoAdjustPoolScopeHelper.isSecurityTypeExcluded("CRMW",
                AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(types, crmwPool))).isFalse();
        assertThat(AutoAdjustPoolScopeHelper.isSecurityTypeExcluded("treasury_bond",
                AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(types, crmwPool))).isTrue();

        Set<String> defaultCrmw = Collections.singleton("crmw");
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(null, defaultCrmw))
                .containsExactly("crmw");
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes("{\"poolIds\":[15]}", defaultCrmw))
                .containsExactly("crmw");
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":null}", defaultCrmw)).containsExactly("crmw");
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":[]}", defaultCrmw)).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":[\"treasury_bond\"]}", defaultCrmw)).containsExactly("treasury_bond");
    }

    @Test
    public void resolveUnionPoolIdsShouldMergeParamAndConfig() {
        AutoAdjustMapper mapper = mock(AutoAdjustMapper.class);
        AutoAdjustPoolScopeHelper helper = new AutoAdjustPoolScopeHelper();
        ReflectionTestUtils.setField(helper, "autoAdjustMapper", mapper);
        when(mapper.queryBoundPoolIds("security_expired_auto_out", RuleType.AUTO_OUT.getCode()))
                .thenReturn(Arrays.asList(10L, 16L));

        List<Long> union = helper.resolveUnionPoolIds("{\"poolIds\":[10,15]}",
                "security_expired_auto_out", RuleType.AUTO_OUT.getCode(), null);

        assertThat(union).containsExactly(10L, 15L, 16L);
    }

    @Test
    public void resolveUnionPoolIdsShouldUseConfigWhenParamEmpty() {
        AutoAdjustMapper mapper = mock(AutoAdjustMapper.class);
        AutoAdjustPoolScopeHelper helper = new AutoAdjustPoolScopeHelper();
        ReflectionTestUtils.setField(helper, "autoAdjustMapper", mapper);
        when(mapper.queryBoundPoolIds("security_expired_auto_out", RuleType.AUTO_OUT.getCode()))
                .thenReturn(Collections.singletonList(16L));

        List<Long> union = helper.resolveUnionPoolIds(null,
                "security_expired_auto_out", RuleType.AUTO_OUT.getCode(), null);

        assertThat(union).containsExactly(16L);
    }

    @Test
    public void resolveUnionPoolIdsShouldFailWhenBothEmpty() {
        AutoAdjustMapper mapper = mock(AutoAdjustMapper.class);
        AutoAdjustPoolScopeHelper helper = new AutoAdjustPoolScopeHelper();
        ReflectionTestUtils.setField(helper, "autoAdjustMapper", mapper);

        assertThatThrownBy(() -> helper.resolveUnionPoolIds("{}",
                "security_expired_auto_out", RuleType.AUTO_OUT.getCode(), null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("未配置扫描池");
    }

    @Test
    public void resolveUnionPoolIdsShouldFailOnInvalidJsonEvenIfConfigExists() {
        AutoAdjustMapper mapper = mock(AutoAdjustMapper.class);
        AutoAdjustPoolScopeHelper helper = new AutoAdjustPoolScopeHelper();
        ReflectionTestUtils.setField(helper, "autoAdjustMapper", mapper);
        when(mapper.queryBoundPoolIds("security_expired_auto_out", RuleType.AUTO_OUT.getCode()))
                .thenReturn(Collections.singletonList(16L));

        assertThatThrownBy(() -> helper.resolveUnionPoolIds("{\"poolIds\":'123'}",
                "security_expired_auto_out", RuleType.AUTO_OUT.getCode(), null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("JSON");
    }

    @Test
    public void unionSamePoolMappingsShouldAppendBoundPools() {
        AutoAdjustMapper mapper = mock(AutoAdjustMapper.class);
        AutoAdjustPoolScopeHelper helper = new AutoAdjustPoolScopeHelper();
        ReflectionTestUtils.setField(helper, "autoAdjustMapper", mapper);
        when(mapper.queryBoundPoolIds("company_inpool_bond_auto_in", RuleType.AUTO_IN.getCode()))
                .thenReturn(Arrays.asList(15L, 16L));

        List<long[]> param = Collections.singletonList(new long[]{15L, 100L});
        List<long[]> merged = helper.unionSamePoolMappings(param,
                "company_inpool_bond_auto_in", RuleType.AUTO_IN.getCode(), null);

        assertThat(merged).hasSize(3);
        assertThat(merged.get(0)).containsExactly(15L, 100L);
        assertThat(merged.get(1)).containsExactly(15L, 15L);
        assertThat(merged.get(2)).containsExactly(16L, 16L);
    }

    @Test
    public void resolveUnionPoolIdsShouldLogAllBoundPoolsIncludingEmptyScanPools() {
        AutoAdjustMapper mapper = mock(AutoAdjustMapper.class);
        InvestmentPoolMapper poolMapper = mock(InvestmentPoolMapper.class);
        AutoAdjustPoolScopeHelper helper = new AutoAdjustPoolScopeHelper();
        ReflectionTestUtils.setField(helper, "autoAdjustMapper", mapper);
        ReflectionTestUtils.setField(helper, "investmentPoolMapper", poolMapper);
        when(mapper.queryBoundPoolIds("security_expired_auto_out", RuleType.AUTO_OUT.getCode()))
                .thenReturn(Arrays.asList(3L, 15L));
        InvestmentPoolBo pool3 = new InvestmentPoolBo();
        pool3.setId(3L);
        pool3.setPoolName("信用债一级库");
        InvestmentPoolBo pool15 = new InvestmentPoolBo();
        pool15.setId(15L);
        pool15.setPoolName("债券禁止库");
        when(poolMapper.queryPoolList()).thenReturn(Arrays.asList(pool3, pool15));

        TaskDetailLog detail = new TaskDetailLog();
        helper.resolveUnionPoolIds("{\"poolIds\":[15]}",
                "security_expired_auto_out", RuleType.AUTO_OUT.getCode(), detail);

        String log = detail.build();
        assertThat(log).contains("关系配置 poolIds=[3(信用债一级库), 15(债券禁止库)]");
        assertThat(log).contains("扫描池并集 poolIds=[15, 3]");
    }

    @Test
    public void resolveUnionPoolIdsShouldLogEmptyRelationConfig() {
        AutoAdjustMapper mapper = mock(AutoAdjustMapper.class);
        AutoAdjustPoolScopeHelper helper = new AutoAdjustPoolScopeHelper();
        ReflectionTestUtils.setField(helper, "autoAdjustMapper", mapper);
        when(mapper.queryBoundPoolIds("security_expired_auto_out", RuleType.AUTO_OUT.getCode()))
                .thenReturn(Collections.<Long>emptyList());

        TaskDetailLog detail = new TaskDetailLog();
        helper.resolveUnionPoolIds("{\"poolIds\":[15]}",
                "security_expired_auto_out", RuleType.AUTO_OUT.getCode(), detail);

        assertThat(detail.build()).contains("关系配置 poolIds=[]");
    }

    /** 排除池 ID 和排除证券类型解析：支持省略、去重转小写，拒绝非法格式 */
    @Test
    public void parseExcludeParamsShouldValidateAndNormalize() {
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds(null)).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds("{}")).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds("{\"excludePoolIds\":[16,23,16]}"))
                .containsExactly(16L, 23L);
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds("{\"excludePoolIds\":16}"))
                .isInstanceOf(BizException.class).hasMessageContaining("excludePoolIds");
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalExcludePoolIds("{\"excludePoolIds\":[\"16\"]}"))
                .isInstanceOf(BizException.class).hasMessageContaining("excludePoolIds");

        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(null)).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes("{}")).isEmpty();
        assertThat(AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":[\" CRMW \",\"treasury_bond\",\"crmw\"]}"))
                .containsExactly("crmw", "treasury_bond");
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":\"crmw\"}"))
                .isInstanceOf(BizException.class).hasMessageContaining("excludeSecurityTypes");
        assertThatThrownBy(() -> AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":[\" \"]}"))
                .isInstanceOf(BizException.class).hasMessageContaining("excludeSecurityTypes");
    }

    /** 目标池为 pool_type=crmw 时，自动豁免 excludeSecurityTypes 中的 crmw，仅排除其余类型 */
    @Test
    public void effectiveExcludeSecurityTypesShouldExemptCrmwForCrmwPool() {
        Set<String> configured = AutoAdjustPoolScopeHelper.parseOptionalExcludeSecurityTypes(
                "{\"excludeSecurityTypes\":[\"crmw\",\"treasury_bond\"]}");
        InvestmentPoolBo normalPool = new InvestmentPoolBo();
        normalPool.setPoolType("forbidden");
        InvestmentPoolBo crmwPool = new InvestmentPoolBo();
        crmwPool.setPoolType("crmw");

        assertThat(AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(configured, normalPool))
                .containsExactly("crmw", "treasury_bond");
        assertThat(AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(configured, crmwPool))
                .containsExactly("treasury_bond");
        assertThat(AutoAdjustPoolScopeHelper.isSecurityTypeExcluded("CRMW",
                AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(configured, normalPool))).isTrue();
        assertThat(AutoAdjustPoolScopeHelper.isSecurityTypeExcluded("CRMW",
                AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(configured, crmwPool))).isFalse();
        assertThat(AutoAdjustPoolScopeHelper.isSecurityTypeExcluded("treasury_bond",
                AutoAdjustPoolScopeHelper.effectiveExcludeSecurityTypes(configured, crmwPool))).isTrue();
    }
}
