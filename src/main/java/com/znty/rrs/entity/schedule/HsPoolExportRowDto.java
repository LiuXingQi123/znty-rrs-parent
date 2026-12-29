package com.znty.rrs.entity.schedule;

import lombok.Data;

/**
 * 恒生池 Excel 导出原始行
 */
@Data
public class HsPoolExportRowDto {

    /** 所属目标投资池 ID */
    private Long poolId;

    /** 来源调库日志 ID（增量查询有值，供实际写入 Excel 后回填 export_flag） */
    private Long adjustLogId;

    /** 证券简称 */
    private String securityShortName;

    /** 实际在池记录或日志对应的代码 */
    private String securityCode;

    /** 当前代码所属市场 */
    private String marketCode;

    /** 操作类型，调出时为“删除”，调入和全量时为空 */
    private String operationType;

    /** 是否为 CRMW 凭证导出行（true 时市场编码固定导出为 300） */
    private Boolean crmwCredential;
}
