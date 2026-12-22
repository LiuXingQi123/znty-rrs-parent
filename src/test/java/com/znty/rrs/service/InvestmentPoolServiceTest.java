package com.znty.rrs.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.znty.rrs.common.enums.EventType;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.investmentpool.InvestmentPoolDto;
import com.znty.rrs.entity.investmentpool.InvestmentPoolReq;
import com.znty.rrs.entity.mymatters.BusinessDomainDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.BusinessPermissionMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 投资池市场、锁池与冻结期配置测试。 */
public class InvestmentPoolServiceTest {

    /** 验证锁池和冻结期能够保存，并在锁池值缺失时按未锁定处理。 */
    @Test
    public void editPoolConfigShouldSaveLockAndFrozenPeriod() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        InvestmentPoolService service = buildService(mapper);
        InvestmentPoolBo oldPool = pool(1L);
        when(mapper.queryPoolById(1L)).thenReturn(oldPool);
        when(mapper.queryPoolByCode("credit_bond_level_1")).thenReturn(null);
        mockDetailLists(mapper, 1L);
        InvestmentPoolReq req = new InvestmentPoolReq();
        req.setId(1L);
        req.setPoolName("信用债一级库");
        req.setPoolCode("credit_bond_level_1");
        req.setPoolType("credit_bond");
        req.setPoolCategory("bond");
        req.setLockFlag(1);
        req.setFrozenPeriodIn(30);

        service.editPoolConfig(req);

        ArgumentCaptor<InvestmentPoolBo> captor = ArgumentCaptor.forClass(InvestmentPoolBo.class);
        verify(mapper).editPoolConfig(captor.capture());
        assertThat(captor.getValue().getLockFlag()).isEqualTo(1);
        assertThat(captor.getValue().getFrozenPeriodIn()).isEqualTo(30);

        req.setLockFlag(null);
        req.setFrozenPeriodIn(0);
        service.editPoolConfig(req);
        verify(mapper, times(2)).editPoolConfig(captor.capture());
        assertThat(captor.getAllValues().get(2).getLockFlag()).isEqualTo(0);
        assertThat(captor.getAllValues().get(2).getFrozenPeriodIn()).isEqualTo(0);
    }

    /** 验证非法锁池值和负冻结期会被阻断。 */
    @Test
    public void editPoolConfigShouldRejectInvalidLockAndFrozenPeriod() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        InvestmentPoolService service = buildService(mapper);
        when(mapper.queryPoolById(1L)).thenReturn(pool(1L));
        InvestmentPoolReq req = new InvestmentPoolReq();
        req.setId(1L);
        req.setPoolCode("credit_bond_level_1");
        req.setPoolType("credit_bond");
        req.setPoolCategory("bond");
        req.setLockFlag(2);

        assertThatThrownBy(() -> service.editPoolConfig(req))
                .isInstanceOf(BizException.class)
                .hasMessage("锁池标志只能为 0 或 1");

        req.setLockFlag(0);
        req.setFrozenPeriodIn(-1);
        assertThatThrownBy(() -> service.editPoolConfig(req))
                .isInstanceOf(BizException.class)
                .hasMessage("调入冻结期不能小于 0 天");
    }

    /** 验证继承父池配置时同步继承锁池和冻结期。 */
    @Test
    public void addChildPoolShouldInheritLockAndFrozenPeriod() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        InvestmentPoolService service = buildService(mapper);
        InvestmentPoolBo parent = pool(1L);
        parent.setPoolCode("credit_bond_root");
        parent.setPoolType("credit_bond");
        parent.setPoolCategory("bond");
        parent.setPoolLevel(1);
        parent.setLockFlag(1);
        parent.setFrozenPeriodIn(15);
        AtomicReference<InvestmentPoolBo> saved = new AtomicReference<>();
        when(mapper.queryPoolById(1L)).thenReturn(parent);
        when(mapper.queryPoolById(2L)).thenAnswer(invocation -> saved.get());
        when(mapper.queryMaxInnerSortValue(1L)).thenReturn(1);
        doAnswer(invocation -> {
            InvestmentPoolBo child = (InvestmentPoolBo) invocation.getArguments()[0];
            child.setId(2L);
            saved.set(child);
            return 1;
        }).when(mapper).addPool(any(InvestmentPoolBo.class));
        mockDetailLists(mapper, 2L);
        when(mapper.queryPoolByCode("credit_bond_level_1")).thenReturn(null);
        InvestmentPoolReq req = new InvestmentPoolReq();
        req.setParentId(1L);
        req.setPoolName("信用债一级库");
        req.setPoolCode("credit_bond_level_1");
        req.setPoolType("credit_bond");
        req.setInheritParentConfig(true);

        service.addChildPool(req);

        assertThat(saved.get().getLockFlag()).isEqualTo(1);
        assertThat(saved.get().getFrozenPeriodIn()).isEqualTo(15);
        assertThat(saved.get().getPoolCategory()).isEqualTo("bond");
    }

    /** 验证新增顶级池校验大类并按大类预填默认投资品种 */
    @Test
    public void addRootPoolShouldValidateCategoryAndPrefillDefaultVariety() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        InvestmentPoolService service = buildService(mapper);
        AtomicReference<InvestmentPoolBo> saved = new AtomicReference<>();
        when(mapper.queryPoolByCode("stock_root_test")).thenReturn(null);
        when(mapper.queryMaxOuterSortValue()).thenReturn(10);
        doAnswer(invocation -> {
            InvestmentPoolBo root = (InvestmentPoolBo) invocation.getArguments()[0];
            root.setId(99L);
            saved.set(root);
            return 1;
        }).when(mapper).addPool(any(InvestmentPoolBo.class));
        when(mapper.queryPoolById(99L)).thenAnswer(invocation -> saved.get());
        mockDetailLists(mapper, 99L);

        InvestmentPoolReq invalidReq = new InvestmentPoolReq();
        invalidReq.setPoolName("测试股票池");
        invalidReq.setPoolCode("stock_root_test");
        invalidReq.setPoolType("stock");
        invalidReq.setPoolCategory("invalid");
        assertThatThrownBy(() -> service.addRootPool(invalidReq))
                .isInstanceOf(BizException.class)
                .hasMessage("投资池大类不合法：invalid");

        InvestmentPoolReq req = new InvestmentPoolReq();
        req.setPoolName("测试股票池");
        req.setPoolCode("stock_root_test");
        req.setPoolType("stock");
        req.setPoolCategory("stock");
        service.addRootPool(req);

        assertThat(saved.get().getPoolCategory()).isEqualTo("stock");
        assertThat(saved.get().getVarietyCodes()).isEqualTo("[\"stock\"]");
    }

    /** 验证仅顶级池可修改大类并级联更新子树与审计，子级池禁止修改大类 */
    @Test
    public void editPoolConfigShouldCascadeRootCategoryAndRejectChildCategoryChange() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        InvestmentPoolService service = buildService(mapper);

        // 1. 顶级池修改大类应级联更新所有后代并批量写入修改审计
        InvestmentPoolBo root = pool(1L);
        root.setParentId(null);
        root.setPoolCategory("bond");
        InvestmentPoolBo child = pool(2L);
        child.setParentId(1L);
        child.setPoolCategory("bond");
        InvestmentPoolBo grandChild = pool(3L);
        grandChild.setParentId(2L);
        grandChild.setPoolCategory("bond");
        when(mapper.queryPoolById(1L)).thenReturn(root);
        when(mapper.queryChildPoolList(1L)).thenReturn(Collections.singletonList(child));
        when(mapper.queryChildPoolList(2L)).thenReturn(Collections.singletonList(grandChild));
        when(mapper.queryChildPoolList(3L)).thenReturn(Collections.emptyList());
        mockDetailLists(mapper, 1L);

        InvestmentPoolReq rootReq = marketConfigReq();
        rootReq.setPoolCategory("stock");
        rootReq.setOperatorId("10");
        service.editPoolConfig(rootReq);

        verify(mapper).editPoolCategoryByIds(eq(Arrays.asList(2L, 3L)), eq("stock"), any(Date.class));
        verify(mapper).addPoolEventByIds(Arrays.asList(2L, 3L), "10", EventType.UPDATE.getCode());

        // 2. 子级池修改大类应直接被拒绝
        when(mapper.queryPoolById(2L)).thenReturn(child);
        InvestmentPoolReq childReq = marketConfigReq();
        childReq.setId(2L);
        childReq.setPoolCategory("fund");
        assertThatThrownBy(() -> service.editPoolConfig(childReq))
                .isInstanceOf(BizException.class)
                .hasMessage("仅顶级投资池可修改投资池大类，子级池自动继承父级大类");
    }

    /** 验证新增子池时父池未配置合法大类会被明确拒绝 */
    @Test
    public void addChildPoolShouldRejectInvalidParentCategory() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        InvestmentPoolService service = buildService(mapper);
        InvestmentPoolBo parent = pool(1L);
        parent.setPoolCategory(null);
        when(mapper.queryPoolById(1L)).thenReturn(parent);
        when(mapper.queryPoolByCode("child_1")).thenReturn(null);

        InvestmentPoolReq req = new InvestmentPoolReq();
        req.setParentId(1L);
        req.setPoolName("子池");
        req.setPoolCode("child_1");

        assertThatThrownBy(() -> service.addChildPool(req))
                .isInstanceOf(BizException.class)
                .hasMessage("父级投资池未配置合法的投资池大类，请先完善父级配置");
    }

    /** 验证全部合法市场均可保存，包含主体、未知及香港交易所。 */
    @Test
    public void editPoolConfigShouldSaveAllSupportedMarkets() throws Exception {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        // 构建服务并模拟已有池及详情依赖
        InvestmentPoolService service = buildService(mapper);
        when(mapper.queryPoolById(1L)).thenReturn(pool(1L));
        // 模拟保存后的详情查询依赖
        mockDetailLists(mapper, 1L);
        // 构建合法的基础配置请求
        InvestmentPoolReq req = marketConfigReq();
        List<String> markets = Arrays.asList("SSE", "SZSE", "NIB", "BSE", "COMPANY", "OTC",
                "HKEX", "QDII", "JWCW", "UNKNOWN", "OTHER");
        req.setMarketCodes(markets);

        service.editPoolConfig(req);

        ArgumentCaptor<InvestmentPoolBo> captor = ArgumentCaptor.forClass(InvestmentPoolBo.class);
        verify(mapper).editPoolConfig(captor.capture());
        assertThat(captor.getValue().getMarketCodes()).isEqualTo(new ObjectMapper().writeValueAsString(markets));
        verify(mapper).addPoolEvent(1L, "system", EventType.UPDATE.getCode());
    }

    /** 验证未传及空市场列表仍按空配置保存。 */
    @Test
    public void editPoolConfigShouldSaveEmptyMarketConfiguration() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        // 构建被测服务
        InvestmentPoolService service = buildService(mapper);
        when(mapper.queryPoolById(1L)).thenReturn(pool(1L));
        // 模拟保存后的详情查询依赖
        mockDetailLists(mapper, 1L);
        // 构建未传市场列表的请求
        InvestmentPoolReq req = marketConfigReq();

        service.editPoolConfig(req);
        req.setMarketCodes(Collections.emptyList());
        service.editPoolConfig(req);

        ArgumentCaptor<InvestmentPoolBo> captor = ArgumentCaptor.forClass(InvestmentPoolBo.class);
        verify(mapper, times(2)).editPoolConfig(captor.capture());
        assertThat(captor.getAllValues()).extracting(InvestmentPoolBo::getMarketCodes).containsExactly("[]", "[]");
    }

    /** 验证任意位置的非法市场均阻断保存及审计写入，不自动修正大小写或空格。 */
    @Test
    public void editPoolConfigShouldRejectInvalidMarketEntriesWithoutWriting() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        // 构建被测服务
        InvestmentPoolService service = buildService(mapper);
        when(mapper.queryPoolById(1L)).thenReturn(pool(1L));
        // 构建基础配置请求
        InvestmentPoolReq req = marketConfigReq();
        for (String invalid : Arrays.asList("ABC", "IB", "CIBM", "nib", "NIB ", " NIB", "sse", "SSE ", " SSE", "", " ", null)) {
            for (int index = 0; index < 2; index++) {
                req.setMarketCodes(index == 0 ? Arrays.asList(invalid, "SSE") : Arrays.asList("SSE", invalid));
                assertThatThrownBy(() -> service.editPoolConfig(req))
                        .isInstanceOf(BizException.class)
                        .hasMessage("投资市场编码不合法：marketCodes[" + index + "]=" + invalid);
            }
        }
        verify(mapper, never()).editPoolConfig(any(InvestmentPoolBo.class));
        verify(mapper, never()).addPoolEvent(anyLong(), anyString(), anyString());
    }

    /** 构建市场校验测试的合法基础配置请求。 */
    private InvestmentPoolReq marketConfigReq() {
        InvestmentPoolReq req = new InvestmentPoolReq();
        req.setId(1L);
        req.setPoolName("信用债一级库");
        req.setPoolCode("credit_bond_level_1");
        req.setPoolType("credit_bond");
        req.setPoolCategory("bond");
        return req;
    }

    /** 构建被测服务。 */
    private InvestmentPoolService buildService(InvestmentPoolMapper mapper) {
        InvestmentPoolService service = new InvestmentPoolService();
        ReflectionTestUtils.setField(service, "investmentPoolMapper", mapper);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        return service;
    }

    /** 构建投资池记录。 */
    private InvestmentPoolBo pool(Long id) {
        InvestmentPoolBo pool = new InvestmentPoolBo();
        pool.setId(id);
        pool.setPoolCode("credit_bond_level_1");
        pool.setPoolType("credit_bond");
        pool.setPoolCategory("bond");
        pool.setMarketCodes("[]");
        pool.setVarietyCodes("[\"bond\"]");
        return pool;
    }

    /** 模拟详情查询依赖的空配置列表。 */
    private void mockDetailLists(InvestmentPoolMapper mapper, Long poolId) {
        when(mapper.queryRelationList(poolId)).thenReturn(Collections.emptyList());
        when(mapper.queryAutoRuleList(poolId)).thenReturn(Collections.emptyList());
        when(mapper.queryPermissionList(poolId)).thenReturn(Collections.emptyList());
    }

    /** 验证投资池列表按用户业务域过滤，管理员查看全部，无权限返回空列表 */
    @Test
    public void queryPoolListShouldFilterByBusinessDomain() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        BusinessPermissionMapper permissionMapper = mock(BusinessPermissionMapper.class);
        InvestmentPoolService service = buildService(mapper);
        ReflectionTestUtils.setField(service, "businessPermissionMapper", permissionMapper);

        InvestmentPoolBo bondPool = pool(1L);
        bondPool.setPoolCategory("bond");
        InvestmentPoolBo stockPool = pool(2L);
        stockPool.setPoolCategory("stock");
        InvestmentPoolBo fundPool = pool(3L);
        fundPool.setPoolCategory("fund");
        when(mapper.queryPoolList()).thenReturn(Arrays.asList(bondPool, stockPool, fundPool));

        // 管理员返回全部业务域
        when(permissionMapper.queryBusinessDomainList(1L)).thenReturn(Arrays.asList(
                domain("bond"), domain("stock"), domain("fund")));
        InvestmentPoolReq adminReq = new InvestmentPoolReq();
        adminReq.setCurrentUserId("1");
        List<InvestmentPoolDto> adminList = service.queryPoolList(adminReq);
        assertThat(adminList).extracting(InvestmentPoolDto::getId).containsExactly(1L, 2L, 3L);

        // 普通用户仅返回授权大类
        when(permissionMapper.queryBusinessDomainList(10L)).thenReturn(Collections.singletonList(domain("stock")));
        InvestmentPoolReq userReq = new InvestmentPoolReq();
        userReq.setCurrentUserId("10");
        List<InvestmentPoolDto> userList = service.queryPoolList(userReq);
        assertThat(userList).extracting(InvestmentPoolDto::getId).containsExactly(2L);

        // 无业务域权限返回空列表
        when(permissionMapper.queryBusinessDomainList(20L)).thenReturn(Collections.emptyList());
        InvestmentPoolReq emptyReq = new InvestmentPoolReq();
        emptyReq.setCurrentUserId("20");
        assertThat(service.queryPoolList(emptyReq)).isEmpty();
    }

    /** 验证投资池详情拒绝越权访问，授权用户可正常查询 */
    @Test
    public void queryPoolDetailShouldRejectUnauthorizedCategory() {
        InvestmentPoolMapper mapper = mock(InvestmentPoolMapper.class);
        BusinessPermissionMapper permissionMapper = mock(BusinessPermissionMapper.class);
        InvestmentPoolService service = buildService(mapper);
        ReflectionTestUtils.setField(service, "businessPermissionMapper", permissionMapper);

        InvestmentPoolBo stockPool = pool(2L);
        stockPool.setPoolCategory("stock");
        when(mapper.queryPoolById(2L)).thenReturn(stockPool);
        mockDetailLists(mapper, 2L);
        when(permissionMapper.queryBusinessDomainList(10L)).thenReturn(Collections.singletonList(domain("bond")));
        when(permissionMapper.queryBusinessDomainList(1L)).thenReturn(Arrays.asList(
                domain("bond"), domain("stock"), domain("fund")));

        InvestmentPoolReq userReq = new InvestmentPoolReq();
        userReq.setId(2L);
        userReq.setCurrentUserId("10");
        assertThatThrownBy(() -> service.queryPoolDetail(userReq))
                .isInstanceOf(BizException.class)
                .hasMessage("当前用户无权查看该投资池");

        InvestmentPoolReq adminReq = new InvestmentPoolReq();
        adminReq.setId(2L);
        adminReq.setCurrentUserId("1");
        assertThat(service.queryPoolDetail(adminReq).getId()).isEqualTo(2L);
    }

    /** 构建业务域返回对象 */
    private BusinessDomainDto domain(String code) {
        BusinessDomainDto dto = new BusinessDomainDto();
        dto.setBusinessDomain(code);
        return dto;
    }
}
