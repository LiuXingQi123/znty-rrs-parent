package com.znty.rrs.entity.common;

import lombok.Data;

/**
 * 投资池树节点返回对象
 */
@Data
public class PoolTreeDto {

    /** 投资池 ID */
    private Long id;

    /** 父级投资池 ID */
    private Long parentId;

    /** 投资池节点名称 */
    private String poolName;

    /** 投资池全路径名称 */
    private String poolFullName;

    /** 投资池类型 */
    private String poolType;

    /**
     * 投资池大类（归属条线）
     *
     * bond=债券、stock=股票、fund=基金
     */
    private String poolCategory;

    /** 投资池编码 */
    private String poolCode;

    /** 投资品种编码 JSON 数组 */
    private String varietyCodes;
}
