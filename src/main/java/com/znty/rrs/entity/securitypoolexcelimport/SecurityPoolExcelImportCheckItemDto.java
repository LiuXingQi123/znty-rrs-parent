package com.znty.rrs.entity.securitypoolexcelimport;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 证券、主体 Excel 导入 — 调库校验结果项（含手工、联动、互斥 + 流程候选）
 */
@Data
public class SecurityPoolExcelImportCheckItemDto {

    /** 当前校验明细 ID，用于跨页勾选和流程改选 */
    private String checkResultId;

    /** 来源导入明细 ID */
    private Long sourceItemId;

    /** 来源 Excel 行号 */
    private Integer sourceRowNo;

    /** 分组键（同组手工+联动+互斥） */
    private String adjustGroupKey;

    /** 证券、主体代码 */
    private String securityCode;

    /** 证券、主体简称 */
    private String securityShortName;

    /** 证券类型 */
    private String securityType;

    /** 触发主代码（关联码项取主券或主体代码） */
    private String sourceSecurityCode;

    /** 来源导入行选择的权益人、担保人主体代码 */
    private String ratingCompanyCode;

    /** 来源导入行选择的权益人、担保人名称 */
    private String ratingCompanyName;

    /** 目标池 ID */
    private Long targetPoolId;

    /** 目标池名称（前端列：投资池名称） */
    private String targetPoolName;

    /** 目标池类型 */
    private String poolType;

    /**
     * 调整模式
     *
     * 取值为调入、调出
     */
    private String adjustMode;

    /**
     * 项标签
     *
     * manual=手工、linkage=联动、mutex=互斥、related=同券跨市场调整、clear=清空目标池
     */
    private String itemTag;

    /** 调整类型中文 */
    private String adjustType;

    /** 是否可调整 */
    private boolean canAdjust;

    /** 失败原因列表 */
    private List<String> failReasons = new ArrayList<>();

    /** 调整说明（通过时） */
    private String adjustNote;

    /** 可选审批流程列表 */
    private List<FlowOptionDto> flowOptions = new ArrayList<>();

    /** 本组快速资格对应的材料豁免依据，与所选流程无关 */
    private String materialExemptionType;

    /** 前端选中的流程 optionKey */
    private String selectedFlowKey;

    /** 选中流程 ID */
    private Long flowId;

    /** 选中流程 Key */
    private String flowKey;

    /**
     * 流程类型
     *
     * batchInbound=批量调入、batchOutbound=批量调出、normalInbound=默认调入、normalOutbound=默认调出等
     */
    private String flowType;

    /** 选中流程名称 */
    private String flowName;

    /** 是否直通（无需审批） */
    private boolean directFlow;

    /**
     * 流程候选项（对齐批量调库）
     */
    @Data
    public static class FlowOptionDto {

        /** 快速候选返回的资格依据，提交材料规则使用行级材料豁免依据 */
        private String materialExemptionType;

        /** 前端选中用唯一键（flowType_flowId_flowKey） */
        private String optionKey;

        /**
         * 流程类型
         *
         * batchInbound=批量调入、batchOutbound=批量调出、normalInbound=默认调入、normalOutbound=默认调出等
         */
        private String flowType;

        /** 流程名称（展示用） */
        private String flowName;

        /** 流程 ID */
        private Long flowId;

        /** 流程 Key */
        private String flowKey;

        /** 是否为后端推荐流程 */
        private boolean recommended;

        /** 业务条件是否命中 */
        private boolean matched;

        /** 前端是否可选择 */
        private boolean selectable;

        /** 匹配原因 */
        private List<String> matchReasons = new ArrayList<>();

        /** 未匹配原因 */
        private List<String> unmatchReasons = new ArrayList<>();
    }
}
