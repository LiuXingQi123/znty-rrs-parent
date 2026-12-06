package com.znty.rrs.entity.reportquery;

import lombok.Data;

import java.util.List;

/**
 * 研报附件下载请求
 */
@Data
public class ReportQueryDownloadReq {

    /** 当前用户 ID，用于校验可下载的研报范围 */
    private String currentUserId;

    /** 勾选的附件 ID 列表 */
    private List<Long> attachmentIds;
}
