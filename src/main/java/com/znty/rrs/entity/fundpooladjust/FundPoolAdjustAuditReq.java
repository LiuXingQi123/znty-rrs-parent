package com.znty.rrs.entity.fundpooladjust;

import java.util.List;
import lombok.Data;

/**
 * 基金池调库审核请求
 */
@Data
public class FundPoolAdjustAuditReq {

    /** 调库记录 ID */
    private Long adjustLogId;

    /** 调库批次号 */
    private String adjustBatchNo;

    /** 流程步骤 ID */
    private Long stepId;

    /**
     * 处理动作
     *
     * approve=通过、reject=驳回
     */
    private String processAction;

    /** 处理意见 */
    private String processComment;

    /** 调整原因，仅驳回待修改重新提交时使用；null 表示不修改 */
    private String adjustReason;

    /** 调整意见，仅驳回待修改重新提交时使用；空字符串可清空 */
    private String adjustAdvice;

    /** 当前处理人 ID */
    private String handlerId;

    /** 当前处理人名称 */
    private String handlerName;

    /** 驳回待修改阶段提交的附件变更明细 */
    private List<AttachmentChange> attachmentChanges;

    /**
     * 单条基金调库记录在修改阶段的附件变更
     */
    @Data
    public static class AttachmentChange {

        /** 调库记录 ID */
        private Long adjustLogId;

        /** 待删除的附件 ID 列表 */
        private List<Long> deleteAttachmentIds;

        /** 新增手工基金报告文件下标列表 */
        private List<Integer> reportFileIndexes;

        /** 新增手工其他材料文件下标列表 */
        private List<Integer> materialFileIndexes;

        /** 新增引用的报告库附件 ID 列表 */
        private List<Long> reportSourceAttachmentIds;

        /** 新增引用的材料报告库附件 ID 列表 */
        private List<Long> materialSourceAttachmentIds;
    }
}
