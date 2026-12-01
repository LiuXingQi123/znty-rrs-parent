package com.znty.rrs.entity.reportquery;

import lombok.Data;

/**
 * 研报下载使用的文件信息
 */
@Data
public class ReportQueryAttachmentDto {

    /** 附件 ID */
    private Long id;

    /** 附件原始文件名 */
    private String originalFileName;

    /** 附件存储相对路径 */
    private String fileName;

    /** 所属报告标题 */
    private String reportTitle;
}
