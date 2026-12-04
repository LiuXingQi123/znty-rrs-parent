package com.znty.rrs.controller;

import com.znty.rrs.common.ApiResponse;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.entity.flow.FlowOptionDto;
import com.znty.rrs.entity.mymatters.MyMattersDto;
import com.znty.rrs.entity.mymatters.BusinessDomainDto;
import com.znty.rrs.entity.mymatters.MyMattersReq;
import com.znty.rrs.service.MyMattersService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import java.util.List;

/**
 * 我的事宜控制器，提供当前用户相关流程事项列表和流程筛选选项
 */
@RestController
@RequestMapping("/api/v1/myMatters")
public class MyMattersController {

    /** 我的事项服务 */
    @Resource
    private MyMattersService myMattersService;

    /**
     * 按当前用户角色确定业务范围，分页查询待处理或已完成的事宜
     *
     * @param req 当前用户 ID、办理状态、筛选及分页条件
     * @return 当前用户在匹配业务下的事宜及分页信息
     */
    @PostMapping("/queryMyMattersPageByRole")
    public ApiResponse<PageResult<MyMattersDto>> queryMyMattersPageByRole(@RequestBody MyMattersReq req) {

        String rolestr = myMattersService.queryBusinessDomainByRole(req);
        req.setBusinessDomain(rolestr);
        return ApiResponse.success(myMattersService.queryMyMattersPage(req));
    }

    /**
     * 分页查询我的事宜列表（待处理、已完成）
     *
     * @param req 当前用户、业务入口、办理状态等筛选及分页条件
     * @return 当前用户的办理事宜及分页信息
     */
    @PostMapping("/queryMyMattersPage")
    public ApiResponse<PageResult<MyMattersDto>> queryMyMattersPage(@RequestBody MyMattersReq req) {
        return ApiResponse.success(myMattersService.queryMyMattersPage(req));
    }

    /**
     * 分页查询我发起的事宜列表
     *
     * 按当前用户作为发起人过滤，含流程中与已结束记录
     *
     * @param req 当前用户、业务入口等筛选及分页条件
     * @return 当前用户发起的事宜及分页信息
     */
    @PostMapping("/queryMyInitiatedMattersPage")
    public ApiResponse<PageResult<MyMattersDto>> queryMyInitiatedMattersPage(@RequestBody MyMattersReq req) {
        return ApiResponse.success(myMattersService.queryMyInitiatedMattersPage(req));
    }

    /**
     * 查询当前用户可显示的已接入业务入口
     *
     * @param req 当前用户 ID
     * @return 当前用户可见的业务入口列表，供页面初始化使用
     */
    @PostMapping("/queryBusinessDomainList")
    public ApiResponse<List<BusinessDomainDto>> queryBusinessDomainList(@RequestBody MyMattersReq req) {
        return ApiResponse.success(myMattersService.queryBusinessDomainList(req));
    }

    /**
     * 查询我的事宜流程名称下拉选项
     *
     * @param req 业务入口筛选
     * @return 流程下拉选项
     */
    @PostMapping("/queryFlowOptionList")
    public ApiResponse<List<FlowOptionDto>> queryFlowOptionList(@RequestBody MyMattersReq req) {
        return ApiResponse.success(myMattersService.queryFlowOptionList(req));
    }
}
