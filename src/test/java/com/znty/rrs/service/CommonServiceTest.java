package com.znty.rrs.service;

import com.znty.rrs.entity.common.CommonReq;
import com.znty.rrs.entity.common.GuarantorGradeDto;
import com.znty.rrs.common.enums.MarketCode;
import com.znty.rrs.entity.common.GuarantorGradeReq;
import com.znty.rrs.entity.common.PoolTreeDto;
import com.znty.rrs.mapper.CommonMapper;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 公共查询业务服务测试
 */
public class CommonServiceTest {

    /** 页面选项和投资池保存校验共用同一市场集合，查询结果不可改写枚举。 */
    @Test
    public void queryMarketCodeListShouldUseSharedMarkets() {
        CommonService service = AbsIdentityTestSupport.withIdentity(new CommonService());
        List<String> codes = service.queryMarketCodeList();
        assertThat(codes).containsExactlyElementsOf(MarketCode.queryCodeList());
        assertThat(codes).allMatch(MarketCode::isValid);
        codes.clear();
        assertThat(service.queryMarketCodeList()).hasSize(MarketCode.values().length);
    }

    /** 验证证券代码会去空、去重后一次性筛选合格主体并查询评分 */
    @Test
    public void queryGuarantorGradeListShouldNormalizeCodesAndQueryOnce() {
        CommonMapper mapper = mock(CommonMapper.class);
        CommonService service = AbsIdentityTestSupport.withIdentity(new CommonService());
        ReflectionTestUtils.setField(service, "commonMapper", mapper);
        List<String> normalizedCodes = Arrays.asList("DBB001.IB", "DBB002.IB");
        GuarantorGradeDto grade = new GuarantorGradeDto();
        grade.setSecurityCode("DBB001.IB");
        grade.setWindcode("C10010");
        grade.setGuarantorTypeCode(115004000L);
        grade.setTotalScore("1");
        when(mapper.queryGuarantorGradeList(normalizedCodes)).thenReturn(Collections.singletonList(grade));

        GuarantorGradeReq req = new GuarantorGradeReq();
        req.setSecurityCodes(Arrays.asList(" DBB001.IB ", "", null, "DBB002.IB", "DBB001.IB"));
        List<GuarantorGradeDto> result = service.queryGuarantorGradeList(req);

        assertThat(result).containsExactly(grade);
        assertThat(result.get(0).getGuarantorTypeCode()).isEqualTo(115004000L);
        verify(mapper).queryGuarantorGradeList(normalizedCodes);
    }

    /** 验证空代码列表不访问数据库 */
    @Test
    public void queryGuarantorGradeListShouldSkipEmptyCodes() {
        CommonMapper mapper = mock(CommonMapper.class);
        CommonService service = AbsIdentityTestSupport.withIdentity(new CommonService());
        ReflectionTestUtils.setField(service, "commonMapper", mapper);
        GuarantorGradeReq req = new GuarantorGradeReq();
        req.setSecurityCodes(Arrays.asList(" ", null));

        assertThat(service.queryGuarantorGradeList(req)).isEmpty();
        verifyNoInteractions(mapper);
    }

    /** 验证符合主体类型但暂无评分的担保人仍会返回 */
    @Test
    public void queryGuarantorGradeShouldKeepEligibleGuarantorWithoutGrade() {
        CommonMapper mapper = mock(CommonMapper.class);
        CommonService service = AbsIdentityTestSupport.withIdentity(new CommonService());
        ReflectionTestUtils.setField(service, "commonMapper", mapper);
        GuarantorGradeDto guarantor = new GuarantorGradeDto();
        guarantor.setWindcode("C10008");
        when(mapper.queryGuarantorGradeList(Collections.singletonList("DBB002.IB")))
                .thenReturn(Collections.singletonList(guarantor));

        GuarantorGradeDto result = service.queryGuarantorGrade(" DBB002.IB ", " C10008 ");

        assertThat(result).isSameAs(guarantor);
        assertThat(result.getTotalScore()).isNull();
        verify(mapper).queryGuarantorGradeList(Collections.singletonList("DBB002.IB"));
    }

    /** 验证开启业务域过滤时按当前用户业务域筛选池树，管理员返回全部，无权限返回空 */
    @Test
    public void queryPoolTreeListShouldFilterByBusinessDomain() {
        CommonMapper mapper = mock(CommonMapper.class);
        InvestmentPoolService poolService = mock(InvestmentPoolService.class);
        CommonService service = new CommonService();
        ReflectionTestUtils.setField(service, "commonMapper", mapper);
        ReflectionTestUtils.setField(service, "investmentPoolService", poolService);

        PoolTreeDto bondNode = poolNode(1L, "bond");
        PoolTreeDto stockNode = poolNode(2L, "stock");
        PoolTreeDto fundNode = poolNode(3L, "fund");
        when(mapper.queryPoolTreeList(any(CommonReq.class)))
                .thenReturn(Arrays.asList(bondNode, stockNode, fundNode));

        // 管理员返回全部大类
        when(poolService.resolveAllowedPoolCategories("1"))
                .thenReturn(new HashSet<>(Arrays.asList("bond", "stock", "fund")));
        CommonReq adminReq = new CommonReq();
        adminReq.setCurrentUserId("1");
        adminReq.setFilterByBusinessDomain(true);
        assertThat(service.queryPoolTreeList(adminReq))
                .extracting(PoolTreeDto::getId).containsExactly(1L, 2L, 3L);

        // 普通用户仅保留授权大类
        when(poolService.resolveAllowedPoolCategories("10"))
                .thenReturn(Collections.singleton("bond"));
        CommonReq userReq = new CommonReq();
        userReq.setCurrentUserId("10");
        userReq.setFilterByBusinessDomain(true);
        assertThat(service.queryPoolTreeList(userReq))
                .extracting(PoolTreeDto::getId).containsExactly(1L);

        // 无业务域权限返回空列表
        when(poolService.resolveAllowedPoolCategories("20"))
                .thenReturn(Collections.emptySet());
        CommonReq emptyReq = new CommonReq();
        emptyReq.setCurrentUserId("20");
        emptyReq.setFilterByBusinessDomain(true);
        assertThat(service.queryPoolTreeList(emptyReq)).isEmpty();
    }

    /** 验证按子树根编码向下展开时保留父级及子孙，并与精确池编码取并集 */
    @Test
    public void queryPoolTreeListShouldExpandSubtreePoolCodes() {
        CommonMapper mapper = mock(CommonMapper.class);
        InvestmentPoolService poolService = mock(InvestmentPoolService.class);
        CommonService service = new CommonService();
        ReflectionTestUtils.setField(service, "commonMapper", mapper);
        ReflectionTestUtils.setField(service, "investmentPoolService", poolService);

        PoolTreeDto forbidden = poolNode(1L, null, "forbidden_root", "bond");
        PoolTreeDto root1 = poolNode(65L, null, "bond_product1_root", "bond");
        PoolTreeDto tty = poolNode(73L, 65L, "bond_product1_tty_currency", "bond");
        PoolTreeDto blackS = poolNode(79L, 73L, "bond_product1_tty_pledge_black_s", "bond");
        PoolTreeDto kunlun = poolNode(72L, 65L, "bond_product1_kunlun_1", "bond");
        PoolTreeDto other = poolNode(99L, null, "other_root", "bond");
        when(mapper.queryPoolTreeList(any(CommonReq.class)))
                .thenReturn(Arrays.asList(forbidden, root1, tty, blackS, kunlun, other));

        // 1. 仅传 includeSubtreePoolCodes：保留 bond_product1_root 下全部子孙
        CommonReq subtreeOnlyReq = new CommonReq();
        subtreeOnlyReq.setIncludeSubtreePoolCodes(Collections.singletonList("bond_product1_root"));
        assertThat(service.queryPoolTreeList(subtreeOnlyReq))
                .extracting(PoolTreeDto::getId).containsExactly(65L, 73L, 79L, 72L);

        // 2. 同时传 includePoolCodes 与 includeSubtreePoolCodes：两者取并集
        CommonReq unionReq = new CommonReq();
        unionReq.setIncludePoolCodes(Collections.singletonList("forbidden_root"));
        unionReq.setIncludeSubtreePoolCodes(Collections.singletonList("bond_product1_root"));
        assertThat(service.queryPoolTreeList(unionReq))
                .extracting(PoolTreeDto::getId).containsExactly(1L, 65L, 73L, 79L, 72L);

        // 3. 传中间层子树根编码：向下展开子孙并向上补祖先
        CommonReq middleReq = new CommonReq();
        middleReq.setIncludeSubtreePoolCodes(Collections.singletonList("bond_product1_tty_currency"));
        assertThat(service.queryPoolTreeList(middleReq))
                .extracting(PoolTreeDto::getId).containsExactly(65L, 73L, 79L);

        // 4. 权限裁剪先于子树展开：无权限的子节点不会越权放出
        when(poolService.queryPermittedPoolIdsByUser("10", "viewable"))
                .thenReturn(new HashSet<>(Arrays.asList(65L, 72L)));
        CommonReq permReq = new CommonReq();
        permReq.setCurrentUserId("10");
        permReq.setPermissionType("viewable");
        permReq.setIncludeSubtreePoolCodes(Collections.singletonList("bond_product1_root"));
        assertThat(service.queryPoolTreeList(permReq))
                .extracting(PoolTreeDto::getId).containsExactly(65L, 72L);
    }

    /** 构建投资池树测试节点 */
    private PoolTreeDto poolNode(Long id, String poolCategory) {
        return poolNode(id, null, null, poolCategory);
    }

    /** 构建带层级与编码的投资池树测试节点 */
    private PoolTreeDto poolNode(Long id, Long parentId, String poolCode, String poolCategory) {
        PoolTreeDto node = new PoolTreeDto();
        node.setId(id);
        node.setParentId(parentId);
        node.setPoolCode(poolCode);
        node.setPoolCategory(poolCategory);
        return node;
    }
}
