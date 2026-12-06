package com.znty.rrs.entity.bo;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.util.Date;
import lombok.Data;

/**
 * 股票调库记录业务对象，对应 ip_adjust_log_stock
 */
@Data
public class StockAdjustLogBo {

    /** 主键 ID */
    private Long id;

    /** 股票代码 */
    private String stockCode;

    /** 股票全称 */
    private String stockName;

    /** 股票简称 */
    private String stockShortName;

    /** 股票产品类型编码 */
    private String securityType;

    /** 冻结的行业编码 */
    private String industryCode;

    /** 冻结的行业名称 */
    private String industryName;

    /** 冻结的最新评级 */
    private String latestRating;

    /** 冻结的上次评级 */
    private String previousRating;

    /**
     * 调整类型
     *
     * 手工调整=人工选择、联动调整=关联池联动、互斥调整=互斥池调整、关联调整=关联池调整、自动调整=系统触发、Excel导入=文件导入、手工批量调整=人工批量发起、清空目标池=目标池清空
     */
    private String adjustType;

    /**
     * 调整方向
     *
     * 调入=进入目标池、调出=退出目标池
     */
    private String adjustMode;

    /** 调库批次号 */
    private String adjustBatchNo;

    /** 目标池 ID */
    private Long targetPoolId;

    /** 目标池名称 */
    private String targetPoolName;

    /** 投资池类型 */
    private String poolType;

    /** 流程定义 ID */
    private Long flowId;

    /** 流程 Key */
    private String flowKey;

    /**
     * 流程类型
     *
     * normalInbound=一般调入、normalOutbound=一般调出、fastInbound=快速调入、fastOutbound=快速调出、batchInbound=批量调入、batchOutbound=批量调出、noApproval=免审批直通
     */
    private String flowType;

    /**
     * 审核状态
     *
     * -1=无效、00=流程中、11=驳回待修改、20=审批通过、21=审批驳回、99=发起人已撤回
     */
    private String auditStatus;

    /** 调整人 ID */
    private String adjusterId;

    /** 调整人名称 */
    private String adjusterName;

    /** 调整原因 */
    private String adjustReason;

    /** 调整建议 */
    private String adjustAdvice;

    /** 提交时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date submitTime;

    /** 审核完成时间 */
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

    /** 更新时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date updtTime;
}
