package com.znty.rrs.entity.excelimport;

import lombok.Data;

/**
 * 独立清空弹窗显示的投资池和当前成员数
 */
@Data
public class AssetClearPoolDto {

    /** 投资池 ID */
    private Long id;

    /** 投资池全路径名称 */
    private String poolName;

    /** 当前生效的不同成员数 */
    private long memberCount;
}
