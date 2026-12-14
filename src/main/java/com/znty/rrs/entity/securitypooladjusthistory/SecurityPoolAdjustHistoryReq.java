package com.znty.rrs.entity.securitypooladjusthistory;

import com.znty.rrs.common.PageRequest;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 证券池调整历史分页查询请求对象，支持按投资池、证券代码、证券简称、类型、调整人等多条件过滤
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class SecurityPoolAdjustHistoryReq extends PageRequest {

    /** 投资池 ID 列表（树多选） */
    private List<Long> poolIds;

    /** 证券代码（模糊） */
    private String securityCode;

    /** 证券简称（模糊） */
    private String securityShortName;

    /** 证券全称（模糊搜索） */
    private String securityFullName;

    /** 主体编码（模糊搜索） */
    private String issuerCode;

    /** 证券类型（精确） */
    private String securityType;

    /**
     * 证券状态
     *
     * 取值为存续、到期
     */
    private String securityStatus;

    /** 调整日期起（yyyy-MM-dd） */
    private String adjustTimeStart;

    /** 调整日期止（yyyy-MM-dd） */
    private String adjustTimeEnd;

    /** 调整人名称（模糊） */
    private String adjusterName;

    /** 发行主体名称（模糊，联查 rrs_securityinfo） */
    private String issuer;

    /**
     * 是否特征多选（勾选即筛「是」，多选 AND）
     *
     * guarant=担保、inright=含权、repurchase=回售、redemption=赎回、yx=永续、private=私募、abs=ABS、cj=次级、stdCredit=标准信用债
     */
    private List<String> bondYesFlags;

    /**
     * 调整方向
     *
     * 取值为调入、调出
     */
    private String adjustMode;

    /**
     * 审核状态
     *
     * -1=无效、00=流程中、11=驳回待修改、20=审批通过、21=审批驳回、32=O32 自动审批预留、99=发起人已撤回
     */
    private String auditStatus;

    /** 仅查当前用户的调整记录 */
    private Boolean myBonds;

    /** 当前用户 ID（myBonds=true 时使用） */
    private String currentUserId;
}
