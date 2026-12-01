package com.znty.rrs.controller;

import com.znty.rrs.common.ApiResponse;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.reportquery.ReportQueryDownloadReq;
import com.znty.rrs.entity.reportquery.ReportQueryReq;
import com.znty.rrs.entity.reportquery.ReportQueryRowDto;
import com.znty.rrs.service.ReportQueryService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import java.util.Base64;

/**
 * 提供内部研报的分页查询和附件下载接口
 */
@RestController
@RequestMapping("/api/v1/reportQuery")
public class ReportQueryController {

    /** 研报查询业务服务 */
    @Resource
    private ReportQueryService reportQueryService;

    /**
     * 按报告条件查询展开后的研报附件行
     *
     * @param req 报告筛选和分页条件
     * @return 研报行及分页信息
     */
    @PostMapping("/queryReportPage")
    public ApiResponse<PageResult<ReportQueryRowDto>> queryReportPage(@RequestBody ReportQueryReq req) {
        return ApiResponse.success(reportQueryService.queryReportPage(req));
    }

    /**
     * 下载勾选的内部研报附件，单个返回原文件，多个返回 ZIP
     *
     * @param req 勾选的附件 ID 列表
     * @return 原文件或 ZIP 的 Base64 字符串
     */
    @PostMapping("/downloadAttachments")
    public ApiResponse<String> downloadAttachments(@RequestBody ReportQueryDownloadReq req) {
        return ApiResponse.success(Base64.getEncoder().encodeToString(reportQueryService.downloadAttachments(req)));
    }
}
