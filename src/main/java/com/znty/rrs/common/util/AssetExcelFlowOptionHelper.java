package com.znty.rrs.common.util;

import com.znty.rrs.common.enums.FlowStatus;
import com.znty.rrs.common.enums.FlowType;
import com.znty.rrs.entity.bo.FlowDefinitionBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.excelimport.AssetExcelCheckData;
import com.znty.rrs.entity.securitypooladjust.AdjustCheckDto.FlowOption;
import com.znty.rrs.mapper.FlowMapper;
import java.util.Collections;
import java.util.List;

/**
 * 读取基金和股票 Excel 导入使用的目标池批量审批流程
 */
public final class AssetExcelFlowOptionHelper {

    private AssetExcelFlowOptionHelper() {
    }

    /**
     * 判断本组使用的是目标池批量流程类型
     *
     * @param flowType 校验快照中选中的流程类型
     * @return true=批量调入或批量调出，false=其他流程类型
     */
    public static boolean isBatchFlow(String flowType) {
        return FlowType.BATCH_INBOUND.getCode().equals(flowType)
                || FlowType.BATCH_OUTBOUND.getCode().equals(flowType);
    }

    /**
     * 按方向读取批量流程配置并补全流程 ID 和 Key
     *
     * @param pool 当前目标池
     * @param adjustMode 调入或调出编码
     * @param flowMapper 流程定义查询组件
     * @return 配置与启用定义一致的候选，未配置、未启用或 ID 与 Key 不一致时返回 null
     */
    public static FlowOption resolveConfiguredBatchFlow(InvestmentPoolBo pool, String adjustMode, FlowMapper flowMapper) {
        return resolveConfiguredBatchFlow(pool, adjustMode, flowMapper, null);
    }

    /**
     * 按方向读取批量流程配置并复用本轮流程定义缓存
     *
     * @param pool 当前目标池
     * @param adjustMode 调入或调出编码
     * @param flowMapper 流程定义查询组件
     * @param cache 本轮校验缓存，可为空
     * @return 配置与启用定义一致的候选，未配置、未启用或 ID 与 Key 不一致时返回 null
     */
    public static FlowOption resolveConfiguredBatchFlow(InvestmentPoolBo pool, String adjustMode,
                                                        FlowMapper flowMapper, AssetExcelCheckData cache) {
        // 沿用证券池按方向取批量配置和设置候选名称的规则
        List<FlowOption> options = BatchAdjustFlowOptionHelper.appendConfiguredBatchFlow(
                Collections.emptyList(), pool, adjustMode);
        if (options.isEmpty()) {
            return null;
        }
        FlowOption option = options.get(0);
        String configuredKey = option.getFlowKey() == null ? "" : option.getFlowKey().trim();
        FlowDefinitionBo flow;
        if (option.getFlowId() == null) {
            if (cache != null) {
                if (cache.cachedFlowKeys.add(configuredKey)) {
                    FlowDefinitionBo loaded = flowMapper.queryActiveFlowByKey(configuredKey);
                    if (loaded != null) {
                        cache.flowByKey.put(configuredKey, loaded);
                        if (loaded.getId() != null) {
                            cache.cachedFlowIds.add(loaded.getId());
                            cache.flowDefinitions.put(loaded.getId(), loaded);
                        }
                    }
                }
                flow = cache.flowByKey.get(configuredKey);
            } else {
                flow = flowMapper.queryActiveFlowByKey(configuredKey);
            }
        } else if (cache != null) {
            if (cache.cachedFlowIds.add(option.getFlowId())) {
                FlowDefinitionBo loaded = flowMapper.queryFlowById(option.getFlowId());
                if (loaded != null) {
                    cache.flowDefinitions.put(option.getFlowId(), loaded);
                }
            }
            flow = cache.flowDefinitions.get(option.getFlowId());
        } else {
            flow = flowMapper.queryFlowById(option.getFlowId());
        }
        if (flow == null || !FlowStatus.ACTIVE.getCode().equals(flow.getStatus())
                || (!configuredKey.isEmpty() && !configuredKey.equals(flow.getFlowKey()))) {
            return null;
        }
        option.setFlowId(flow.getId());
        option.setFlowKey(flow.getFlowKey());
        return option;
    }
}
