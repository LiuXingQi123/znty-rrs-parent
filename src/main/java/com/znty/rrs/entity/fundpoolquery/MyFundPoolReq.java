package com.znty.rrs.entity.fundpoolquery;

import lombok.Data;

/**
 * 基金自选操作请求，品种及市场由基础数据核实
 */
@Data
public class MyFundPoolReq {

    /** 基金代码 */
    private String fundCode;

    /** 当前用户 ID */
    private String currentUserId;
}
