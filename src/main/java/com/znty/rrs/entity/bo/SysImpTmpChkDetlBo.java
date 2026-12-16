package com.znty.rrs.entity.bo;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.util.Date;
import lombok.Data;

/**
 * 保存 Excel 导入一次调库校验中的一条调整结果
 */
@Data
public class SysImpTmpChkDetlBo {

    /** 主键 ID */
    private Long id;

    /** 导入批次主键 */
    private Long impTmpId;

    /** 校验版本，格式为 yyyyMMddHHmmssSSS */
    private String checkVersion;

    /** 原始导入明细主键 */
    private Long sourceItemId;

    /** 来源 Excel 行号 */
    private Integer sourceRowNo;

    /** 调整组标识 */
    private String adjustGroupKey;

    /** 校验结果展示顺序 */
    private int sortNo;

    /** 实际调整对象代码 */
    private String objectCode;

    /** 实际调整对象名称 */
    private String objectName;

    /** 目标投资池主键 */
    private Long targetPoolId;

    /** 调整方向 */
    private String adjustMode;

    /**
     * 调整项标签
     *
     * manual=手工、linkage=联动、mutex=互斥、related=关联、clear=清空
     */
    private String itemTag;

    /** 是否可调整 */
    private boolean canAdjust;

    /** 组装证券和主体分页索引时使用的提示标志，从校验原因取得 */
    private boolean adjustTips;

    /** 是否为需要确认流程的主项 */
    private boolean flowPrimary;

    /** 是否待选流程 */
    private boolean flowPending;

    /** 校验说明摘要 */
    private String chkDscr;

    /** 单项服务端校验快照 */
    private String snapshotJson;

    /** 备注 */
    private String memo;

    /** 创建时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date crteTime;

    /** 修改时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date updtTime;
}
