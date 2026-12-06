package com.znty.rrs.entity.bo;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/**
 * 基金当前池状态业务对象，对应 ip_pool_status_fund
 */
@Data
public class FundPoolStatusBo {

    /** 主键 ID */
    private Long id;

    /** 基金代码 */
    private String fundCode;

    /** 基金名称 */
    private String fundName;

    /** 基金简称 */
    private String fundShortName;

    /** 基金产品类型编码 */
    private String securityType;

    /** 基金评分 */
    private BigDecimal fundScore;

    /** 基金投资类型 */
    private String fundInvestmentType;

    /**
     * 是否需要风管领导审批
     *
     * 0=否、1=是
     */
    private Integer needRiskLeaderApproval;

    /**
     * 调整类型
     *
     * 手工调整=人工选择、联动调整=关联池联动、互斥调整=互斥池调整、关联调整=关联池调整、自动调整=系统触发、Excel导入=文件导入、手工批量调整=人工批量发起、清空目标池=目标池清空
     */
    private String adjustType;

    /**
     * 调整模式
     *
     * 调入=进入目标池、调出=退出目标池
     */
    private String adjustMode;

    /** 基金调库批次号，使用 FUND 前缀，同一组调库记录共用 */
    private String adjustBatchNo;

    /** 来源基金调库日志 ID，逻辑关联 ip_adjust_log_fund.id */
    private Long adjustLogId;

    /** 目标池 ID */
    private Long targetPoolId;

    /** 目标池名称 */
    private String targetPoolName;

    /** 投资池类型 */
    private String poolType;

    /** 流程定义 ID 快照 */
    private Long flowId;

    /** 流程 Key 快照 */
    private String flowKey;

    /**
     * 流程类型快照
     *
     * normalInbound=一般调入、normalOutbound=一般调出、fastInbound=快速调入、fastOutbound=快速调出、batchInbound=批量调入、batchOutbound=批量调出、noApproval=免审批直通
     */
    private String flowType;

    /** 审核状态，仅审批通过（20）写入 */
    private String auditStatus;

    /** 调整人 ID */
    private String adjusterId;

    /** 调整人名称 */
    private String adjusterName;

    /** 调整原因 */
    private String adjustReason;

    /** 调整意见 */
    private String adjustAdvice;

    /** 提交时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date submitTime;

    /** 审核时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date auditTime;

    /** 入池时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date entryTime;

    /**
     * 逻辑删除标志
     *
     * 0=正常、1=已删除
     */
    private Integer isDeleted;

    /** 创建时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date crteTime;

    /** 修改时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date updtTime;
}
