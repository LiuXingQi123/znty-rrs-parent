package com.znty.rrs.controller;

import com.znty.rrs.common.ApiResponse;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustAuditDto;
import com.znty.rrs.entity.fundpooladjust.FundPoolAdjustAuditReq;
import com.znty.rrs.service.FundPoolAdjustFlowService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.annotation.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 基金池调库流程控制器，负责审批处理入口
 */
@RestController
@RequestMapping("/api/v1/fundPoolAdjust")
public class FundPoolAdjustFlowController {

    /** 基金池调库流程服务 */
    @Resource
    private FundPoolAdjustFlowService fundPoolAdjustFlowService;

    /**
     * 提交基金调库审批处理意见并推进流程
     *
     * @param req 调库记录、处理人及审批动作
     * @return 审批后的批次状态与流程流转结果
     */
    @PostMapping(value = "/submitAdjustAudit", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<FundPoolAdjustAuditDto> submitAdjustAudit(@RequestBody FundPoolAdjustAuditReq req) {
        return ApiResponse.success(fundPoolAdjustFlowService.submitAdjustAudit(req));
    }

    /**
     * 驳回待修改阶段提交基金调库审批意见及附件变更并推进流程
     *
     * @param req 调库记录、处理人、审批动作及附件变更明细
     * @param files 本次新上传的本地附件文件列表
     * @param originalFileNameListJson 上传文件原始文件名列表 JSON
     * @return 审批后的批次状态与流程流转结果
     */
    @PostMapping(value = "/submitAdjustAuditWithFiles", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<FundPoolAdjustAuditDto> submitAdjustAuditWithFiles(
            @RequestPart("request") FundPoolAdjustAuditReq req,
            @RequestPart(value = "files", required = false) List<MultipartFile> files,
            @RequestPart(value = "originalFileNameListJson", required = false) byte[] originalFileNameListJson) {
        return ApiResponse.success(fundPoolAdjustFlowService.submitAdjustAudit(req, files,
                originalFileNameListJson == null ? null : new String(originalFileNameListJson, StandardCharsets.UTF_8)));
    }
}
