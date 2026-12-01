package com.znty.rrs.entity.reportquery;

import lombok.Data;

import java.util.List;

/**
 * 研报附件下载请求
 */
@Data
public class ReportQueryDownloadReq {

    /** 勾选的附件 ID 列表 */
    private List<Long> attachmentIds;
}
