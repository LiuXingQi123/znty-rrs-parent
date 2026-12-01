package com.znty.rrs.entity.reportquery;

import lombok.Data;

import java.util.Date;

/**
 * 研报查询结果，一行对应一份附件或一份无附件的报告
 */
@Data
public class ReportQueryRowDto {

    /** 报告 ID */
    private Long reportId;

    /** 报告标题 */
    private String reportTitle;

    /**
     * 报告类型
     *
     * 编码见 {@link com.znty.rrs.common.enums.ReportType}
     */
    private String reportType;

    /** 证券编码 */
    private String securityCode;

    /** 主体编码 */
    private String companyCode;

    /**
     * 证券类型，取证券大类编码
     *
     * bond=债券、fund=基金、stock=股票、company=主体、other=其他
     */
    private String securityType;

    /** 作者姓名 */
    private String authorName;

    /**
     * 数据来源
     *
     * migrated=迁移数据、uploaded=系统上传数据
     */
    private String dataSource;

    /** 报告创建时间 */
    private Date crteTime;

    /** 附件 ID，无附件时为空 */
    private Long attachmentId;

    /** 用户上传的原始文件名称，无附件时为空 */
    private String originalFileName;

    /** 文件 MIME 类型，无附件时为空 */
    private String contentType;
}
