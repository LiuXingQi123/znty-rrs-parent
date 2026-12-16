package com.znty.rrs.entity.securitypooladjust;

import lombok.Data;

/**
 * 自选权益人列表查询请求
 */
@Data
public class SelfSelectedRightsHolderReq {

    /** 主体编码 */
    private String companyCode;

    /** 主体名称 */
    private String companyName;
}
