package com.znty.rrs.controller;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.znty.rrs.common.ApiResponse;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.excelimport.AssetClearPoolDto;
import com.znty.rrs.entity.excelimport.AssetExcelClearReq;
import com.znty.rrs.entity.fundpoolexcelimport.FundPoolExcelImportDto;
import com.znty.rrs.entity.fundpoolexcelimport.FundPoolExcelImportItemDto;
import com.znty.rrs.entity.fundpoolexcelimport.FundPoolExcelImportReq;
import com.znty.rrs.service.AssetExcelClearService;
import com.znty.rrs.service.FundPoolExcelImportService;
import java.util.List;
import javax.annotation.Resource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 基金池 Excel 导入控制器
 */
@RestController
@RequestMapping("/api/v1/fundPoolExcelImport")
public class FundPoolExcelImportController {

    /** 基金池 Excel 导入服务 */
    @Resource
    private FundPoolExcelImportService fundPoolExcelImportService;

    /** 独立清空目标池服务 */
    @Resource
    private AssetExcelClearService assetExcelClearService;

    /**
     * 上传七列基金模板并创建导入批次
     *
     * @param req 导入方向、清空参数及操作人
     * @param file 七列基金导入 Excel 文件
     * @param originalFileNameListJson Excel 文件原始名称的 JSON 数组，可不传
     * @return 基金 Excel 导入结果
     */
    @PostMapping(value = "/uploadExcel", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<FundPoolExcelImportDto> uploadExcel(
            @RequestPart("request") FundPoolExcelImportReq req,
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "originalFileNameListJson", required = false) String originalFileNameListJson) {
        return ApiResponse.success(fundPoolExcelImportService.uploadExcel(req, file, originalFileNameListJson));
    }

    /**
     * 查询导入批次及校验快照
     *
     * @param req 导入批次号及原始明细分页条件
     * @return 基金 Excel 导入结果
     */
    @PostMapping("/queryTask")
    public ApiResponse<FundPoolExcelImportDto> queryTask(@RequestBody FundPoolExcelImportReq req) {
        return ApiResponse.success(fundPoolExcelImportService.queryTask(req));
    }

    /**
     * 分页查询基金原始明细
     *
     * @param req 导入批次号、筛选条件及分页参数
     * @return 基金 Excel 导入明细及分页信息
     */
    @PostMapping("/queryItemPage")
    public ApiResponse<PageResult<FundPoolExcelImportItemDto>> queryItemPage(
            @RequestBody FundPoolExcelImportReq req) {
        return ApiResponse.success(fundPoolExcelImportService.queryItemPage(req));
    }

    /**
     * 分页查询调库校验结果或提交确认结果
     *
     * @param req 导入批次号、校验版本、筛选条件和跨页勾选范围
     * @return 当前页明细及符合条件的总条数
     */
    @PostMapping("/queryCheckPage")
    public ApiResponse<PageResult<ObjectNode>> queryCheckPage(@RequestBody FundPoolExcelImportReq req) {
        return ApiResponse.success(fundPoolExcelImportService.queryCheckPage(req));
    }

    /**
     * 校验导入行及清空出库项
     *
     * @param req 待校验批次号及当前操作人
     * @return 基金 Excel 导入结果
     */
    @PostMapping("/checkImport")
    public ApiResponse<FundPoolExcelImportDto> checkImport(@RequestBody FundPoolExcelImportReq req) {
        return ApiResponse.success(fundPoolExcelImportService.checkImport(req));
    }

    /**
     * 从服务器快照提交已通过的来源组
     *
     * @param req 批次号、已有候选流程选择及提交说明
     * @return 基金 Excel 导入结果
     */
    @PostMapping("/submitImport")
    public ApiResponse<FundPoolExcelImportDto> submitImport(@RequestBody FundPoolExcelImportReq req) {
        return ApiResponse.success(fundPoolExcelImportService.submitImport(req));
    }

    /**
     * 取消尚未提交的导入批次
     *
     * @param req 待取消的未提交批次号
     * @return 取消成功响应，数据为状态已更新为「已取消」的批次信息
     */
    @PostMapping("/cancelImport")
    public ApiResponse<FundPoolExcelImportDto> cancelImport(@RequestBody FundPoolExcelImportReq req) {
        return ApiResponse.success(fundPoolExcelImportService.cancelImport(req));
    }

    /**
     * 查询可独立清空的基金池及当前成员数
     *
     * @param req 当前操作人
     * @return 可清空的目标池
     */
    @PostMapping("/queryClearPoolList")
    public ApiResponse<List<AssetClearPoolDto>> queryClearPoolList(@RequestBody AssetExcelClearReq req) {
        return ApiResponse.success(assetExcelClearService.queryClearPoolList(req, "fund"));
    }

    /**
     * 通过专用直通流程清空所选基金池
     *
     * @param req 所选池和清空参数
     * @return 已生效的调库日志 ID
     */
    @PostMapping("/clearPools")
    public ApiResponse<List<Long>> clearPools(@RequestBody AssetExcelClearReq req) {
        return ApiResponse.success(assetExcelClearService.clearPools(req, "fund"));
    }
}
