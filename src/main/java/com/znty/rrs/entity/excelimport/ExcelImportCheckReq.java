package com.znty.rrs.entity.excelimport;

import com.znty.rrs.common.PageRequest;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 导入校验分页及跨页选择参数
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ExcelImportCheckReq extends PageRequest {

    /** 是否返回批次摘要并由页面分页读取校验明细 */
    private boolean pagedCheckResults;

    /** 页面当前查看的校验版本 */
    private String checkVersion;

    /**
     * 校验结果筛选
     *
     * 空值=全部、passed=可调整、failed=不可调整、partial=部分可调整、tips=有调整提示、pending=待选流程
     */
    private String checkFilter;

    /** 调整对象名称查询条件 */
    private String checkObjectName;

    /** 调整对象代码查询条件 */
    private String checkObjectCode;

    /** 投资池名称查询条件 */
    private String checkPoolName;

    /** 按名称、代码或投资池搜索时，是否带出命中项所在的整组校验结果 */
    private boolean includeGroupItems;

    /** 是否选择整批可调整项，默认全选 */
    private boolean selectAllResults = true;

    /** 全选模式下的例外项，或逐项选择模式下的选中项 */
    private List<String> selectionResultIds;

    /** 用户改过的流程选择 */
    private List<FlowChoice> flowChoices;

    /** 仅查询本次选择的确认项 */
    private boolean flowConfirmation;

    /** 基金、股票确认弹窗只展示主项 */
    private boolean flowPrimaryOnly;

    /** CRMW 页面优先展示可调整项 */
    private boolean passedFirst;

    /**
     * 生成调整对象名称的包含查询条件
     *
     * @return 包含匹配表达式，名称未填写时返回 null
     */
    public String getCheckObjectNamePattern() {
        // 将调整对象名称转换为可直接用于模糊查询的条件
        return toSearchPattern(checkObjectName);
    }

    /**
     * 生成调整对象代码的包含查询条件
     *
     * @return 包含匹配表达式，代码未填写时返回 null
     */
    public String getCheckObjectCodePattern() {
        // 将调整对象代码转换为可直接用于模糊查询的条件
        return toSearchPattern(checkObjectCode);
    }

    /**
     * 生成投资池名称的包含查询条件
     *
     * @return 包含匹配表达式，投资池名称未填写时返回 null
     */
    public String getCheckPoolNamePattern() {
        // 将投资池名称转换为可直接用于模糊查询的条件
        return toSearchPattern(checkPoolName);
    }

    /**
     * 判断本次查询是否填写了名称、代码或投资池关键词
     *
     * @return 任一搜索关键词非空时返回 true
     */
    public boolean hasCheckSearchKeyword() {
        return getCheckObjectNamePattern() != null
                || getCheckObjectCodePattern() != null
                || getCheckPoolNamePattern() != null;
    }

    /**
     * 转换为包含匹配表达式，按原样匹配输入中的通配符
     *
     * @param value 用户输入的查询条件
     * @return 查询表达式，去掉首尾空白后没有内容时返回 null
     */
    private String toSearchPattern(String value) {
        String keyword = value == null ? "" : value.trim();
        if (keyword.isEmpty()) {
            return null;
        }
        return "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    /**
     * 记录用户在一个校验项上改选的候选流程
     */
    @Data
    public static class FlowChoice {

        /** 校验项 ID */
        private String resultId;

        /** 候选流程 ID */
        private Long flowId;

        /** 候选流程 Key */
        private String flowKey;

        /** 候选流程类型 */
        private String flowType;
    }
}
