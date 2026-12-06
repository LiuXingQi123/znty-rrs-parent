package com.znty.rrs.controller;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.znty.rrs.common.ApiResponse;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.excelimport.AssetClearPoolDto;
import com.znty.rrs.entity.excelimport.AssetExcelClearReq;
import com.znty.rrs.entity.stockpoolexcelimport.StockPoolExcelImportDto;
import com.znty.rrs.entity.stockpoolexcelimport.StockPoolExcelImportItemDto;
import com.znty.rrs.entity.stockpoolexcelimport.StockPoolExcelImportReq;
import com.znty.rrs.service.AssetExcelClearService;
import com.znty.rrs.service.StockPoolExcelImportService;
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
 * 股票池 Excel 导入控制器
 */
@RestController
@RequestMapping("/api/v1/stockPoolExcelImport")
public class StockPoolExcelImportController {

    /** 股票池 Excel 导入服务 */
    @Resource
    private StockPoolExcelImportService stockPoolExcelImportService;

    /** 独立清空目标池服务 */
    @Resource
    private AssetExcelClearService assetExcelClearService;

    /**
     * 上传四列股票模板并创建导入批次
     *
     * @param req 导入方向、清空参数及操作人
     * @param file 四列股票导入 Excel 文件
     * @param originalFileNameListJson Excel 文件原始名称的 JSON 数组，可不传
     * @return 股票 Excel 导入结果
     */
    @PostMapping(value = "/uploadExcel", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<StockPoolExcelImportDto> uploadExcel(
            @RequestPart("request") StockPoolExcelImportReq req,
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "originalFileNameListJson", required = false) String originalFileNameListJson) {
        return ApiResponse.success(stockPoolExcelImportService.uploadExcel(req, file, originalFileNameListJson));
    }

    /**
     * 查询导入批次及校验快照
     *
     * @param req 导入批次号及原始明细分页条件
     * @return 股票 Excel 导入结果
     */
    @PostMapping("/queryTask")
    public ApiResponse<StockPoolExcelImportDto> queryTask(@RequestBody StockPoolExcelImportReq req) {
        return ApiResponse.success(stockPoolExcelImportService.queryTask(req));
    }

    /**
     * 分页查询股票原始明细
     *
     * @param req 导入批次号、筛选条件及分页参数
     * @return 股票 Excel 导入明细及分页信息
     */
    @PostMapping("/queryItemPage")
    public ApiResponse<PageResult<StockPoolExcelImportItemDto>> queryItemPage(
            @RequestBody StockPoolExcelImportReq req) {
        return ApiResponse.success(stockPoolExcelImportService.queryItemPage(req));
    }

    /**
     * 分页查询调库校验结果或提交确认结果
     *
     * @param req 导入批次号、校验版本、筛选条件和跨页勾选范围
     * @return 当前页明细及符合条件的总条数
     */
    @PostMapping("/queryCheckPage")
    public ApiResponse<PageResult<ObjectNode>> queryCheckPage(@RequestBody StockPoolExcelImportReq req) {
        return ApiResponse.success(stockPoolExcelImportService.queryCheckPage(req));
    }

    /**
     * 校验导入行及清空出库项
     *
     * @param req 待校验批次号及当前操作人
     * @return 股票 Excel 导入结果
     */
    @PostMapping("/checkImport")
    public ApiResponse<StockPoolExcelImportDto> checkImport(@RequestBody StockPoolExcelImportReq req) {
        return ApiResponse.success(stockPoolExcelImportService.checkImport(req));
    }

    /**
     * 从服务器快照提交已通过的来源组
     *
     * @param req 批次号、已有候选流程选择及提交说明
     * @return 股票 Excel 导入结果
     */
    @PostMapping("/submitImport")
    public ApiResponse<StockPoolExcelImportDto> submitImport(@RequestBody StockPoolExcelImportReq req) {
        return ApiResponse.success(stockPoolExcelImportService.submitImport(req));
    }

    /**
     * 取消尚未提交的导入批次
     *
     * @param req 待取消的未提交批次号
     * @return 取消成功响应，数据为状态已更新为「已取消」的批次信息
     */
    @PostMapping("/cancelImport")
    public ApiResponse<StockPoolExcelImportDto> cancelImport(@RequestBody StockPoolExcelImportReq req) {
        return ApiResponse.success(stockPoolExcelImportService.cancelImport(req));
    }

    /**
     * 查询可独立清空的股票池及当前成员数
     *
     * @param req 当前操作人
     * @return 可清空的目标池
     */
    @PostMapping("/queryClearPoolList")
    public ApiResponse<List<AssetClearPoolDto>> queryClearPoolList(@RequestBody AssetExcelClearReq req) {
        return ApiResponse.success(assetExcelClearService.queryClearPoolList(req, "stock"));
    }

    /**
     * 通过专用直通流程清空所选股票池
     *
     * @param req 所选池和清空参数
     * @return 已生效的调库日志 ID
     */
    @PostMapping("/clearPools")
    public ApiResponse<List<Long>> clearPools(@RequestBody AssetExcelClearReq req) {
        return ApiResponse.success(assetExcelClearService.clearPools(req, "stock"));
    }
}
