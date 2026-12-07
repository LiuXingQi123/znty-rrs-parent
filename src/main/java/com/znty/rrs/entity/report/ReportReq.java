package com.znty.rrs.entity.report;

import com.znty.rrs.common.PageRequest;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 报告库分页查询请求对象
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ReportReq extends PageRequest {

    /** 当前用户 ID，用于按业务域限制可查看的内外部报告范围 */
    private String currentUserId;

    /** 报告 ID，详情查询必填 */
    private Long reportId;

    /**
     * 报告来源（详情查询必填）
     *
     * internal=内部报告库、external=外部报告库
     */
    private String source;

    /** 报告标题关键字 */
    private String reportTitle;

    /** 证券编码关键字 */
    private String securityCode;

    /** 报告类型 */
    private String reportType;

    /** 创建时间起（yyyy-MM-dd） */
    private String crteTimeStart;

    /** 创建时间止（yyyy-MM-dd） */
    private String crteTimeEnd;
}
