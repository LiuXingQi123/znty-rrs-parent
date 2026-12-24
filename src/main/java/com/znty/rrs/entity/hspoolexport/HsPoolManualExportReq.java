package com.znty.rrs.entity.hspoolexport;

import lombok.Data;

import java.util.List;

/**
 * 恒生格式手动导出请求
 */
@Data
public class HsPoolManualExportReq {

    /** 指定投资池 ID；为空时导出全部叶子池 */
    private List<Long> poolIds;

    /** 开始时间，格式 yyyy-MM-dd HH:mm:ss */
    private String startTime;

    /** 结束时间，格式 yyyy-MM-dd HH:mm:ss；为空时使用当前时间 */
    private String endTime;

    /**
     * 导出模式
     *
     * increment=增量、full=全量
     */
    private String exportMode;

    /** 是否仅导出未导出记录（export_flag IS NULL OR export_flag != 1），仅增量模式生效，默认 false */
    private Boolean onlyUnexported;

    /** 重复导出回溯天数（临时代码变动、新发债上市、CRMW 在池），仅增量模式生效，默认 14，填负数关闭重复导出 */
    private Integer repeatExportDays;
}
