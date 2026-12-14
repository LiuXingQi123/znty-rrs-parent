package com.znty.rrs.common.enums;

/**
 * 投资池大类（归属条线）
 *
 * 对应 {@code ip_investment_pool.pool_category}，用于区分投资池归属于债券、股票或基金业务条线
 * 决定业务查询、历史筛选和调库选池的池树归属，区别于 {@link PoolType}（业务规则）和 {@code variety_codes}（入池品种准入）
 */
public enum PoolCategory {

    /** 债券 */
    BOND("bond"),

    /** 股票 */
    STOCK("stock"),

    /** 基金 */
    FUND("fund");

    /** 投资池大类编码 */
    private final String code;

    /**
     * 记录当前枚举项的编码
     *
     * @param code 当前枚举项使用的投资池大类编码
     */
    PoolCategory(String code) {
        this.code = code;
    }

    /**
     * 获取当前枚举项对应的投资池大类编码
     *
     * @return 枚举项定义的固定编码
     */
    public String getCode() {
        return code;
    }

    /**
     * 校验投资池大类编码是否合法
     *
     * 执行顺序：
     * 1. 输入为 null 或空字符串时返回 false
     * 2. 逐项精确比对，仅允许 bond、stock 和 fund
     *
     * @param code 待校验的投资池大类编码
     * @return true=编码合法，false=输入为空或不在枚举范围内
     */
    public static boolean isValid(String code) {
        if (code == null || code.isEmpty()) {
            return false;
        }
        for (PoolCategory item : values()) {
            if (item.code.equals(code)) {
                return true;
            }
        }
        return false;
    }
}
