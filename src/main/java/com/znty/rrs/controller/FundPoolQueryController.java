package com.znty.rrs.controller;

import com.znty.rrs.common.ApiResponse;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.bo.MySecurityPoolBo;
import com.znty.rrs.entity.common.SecurityTypeOptionDto;
import com.znty.rrs.entity.commonfile.CommonFileDto;
import com.znty.rrs.entity.fundpoolquery.FundPoolQueryDto;
import com.znty.rrs.entity.fundpoolquery.FundPoolQueryReq;
import com.znty.rrs.entity.fundpoolquery.MyFundPoolReq;
import com.znty.rrs.service.FundPoolQueryService;
import java.util.List;
import javax.annotation.Resource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 基金池查询控制器
 *
 * 负责基金池当前状态查询、基金类型选项查询、结果导出及本人基金自选管理
 */
@RestController
@RequestMapping("/api/v1/fundPoolQuery")
public class FundPoolQueryController {

    /** 基金池查询服务 */
    @Resource
    private FundPoolQueryService fundPoolQueryService;

    /**
     * 分页查询当前已生效的基金池状态
     *
     * @param req 在池基金的筛选和分页条件
     * @return 在池基金及分页信息
     */
    @PostMapping("/queryFundPoolPage")
    public ApiResponse<PageResult<FundPoolQueryDto>> queryFundPoolPage(@RequestBody FundPoolQueryReq req) {
        return ApiResponse.success(fundPoolQueryService.queryFundPoolPage(req));
    }

    /**
     * 按当前查询条件导出基金池列表
     *
     * @param req 在池基金的筛选条件
     * @return Excel 文件名、内容类型、文件大小和 Base64 内容
     */
    @PostMapping("/exportFundPoolExcel")
    public ApiResponse<CommonFileDto> exportFundPoolExcel(@RequestBody FundPoolQueryReq req) {
        return ApiResponse.success(fundPoolQueryService.exportFundPoolExcel(req));
    }

    /**
     * 查询基金类型下拉选项
     *
     * @param req 空请求体
     * @return 当前已生效基金池中出现的基金类型
     */
    @PostMapping("/queryFundTypeList")
    public ApiResponse<List<SecurityTypeOptionDto>> queryFundTypeList(@RequestBody FundPoolQueryReq req) {
        return ApiResponse.success(fundPoolQueryService.queryFundTypeList());
    }

    /**
     * 收藏基金至当前用户自选池
     *
     * @param req 当前用户 ID 和基金代码
     * @return 个人自选记录
     */
    @PostMapping("/addFundToMyPool")
    public ApiResponse<MySecurityPoolBo> addFundToMyPool(@RequestBody MyFundPoolReq req) {
        return ApiResponse.success(fundPoolQueryService.addFundToMyPool(req));
    }

    /**
     * 从当前用户自选池移除基金收藏
     *
     * @param req 当前用户 ID 和基金代码
     * @return 原个人自选记录
     */
    @PostMapping("/deleteFundFromMyPool")
    public ApiResponse<MySecurityPoolBo> deleteFundFromMyPool(@RequestBody MyFundPoolReq req) {
        return ApiResponse.success(fundPoolQueryService.deleteFundFromMyPool(req));
    }

    /**
     * 查询当前用户已收藏的基金代码列表
     *
     * @param req 当前用户 ID
     * @return 已收藏基金代码列表
     */
    @PostMapping("/queryFavoritedCodeList")
    public ApiResponse<List<String>> queryFavoritedCodeList(@RequestBody MyFundPoolReq req) {
        return ApiResponse.success(fundPoolQueryService.queryFavoritedCodeList(req));
    }
}
