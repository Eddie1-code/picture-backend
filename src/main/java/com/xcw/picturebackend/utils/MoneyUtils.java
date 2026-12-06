package com.xcw.picturebackend.utils;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/**
 * 金额工具：元（字符串，最多两位小数）与分（long）互转。
 * <p>
 * 一律用 BigDecimal 精确转换，不走 double，避免 9.90 变成 9.899999…
 */
public final class MoneyUtils {

    /**
     * 合法的元金额：整数或最多两位小数，不允许负号、加号、科学计数法
     */
    private static final Pattern YUAN_PATTERN = Pattern.compile("^\\d+(\\.\\d{1,2})?$");

    private MoneyUtils() {
    }

    /**
     * 元字符串转分。"9.90" → 990，"68" → 6800。
     * 金额必须大于 0 且最多两位小数，否则抛 IllegalArgumentException。
     */
    public static long yuanToFen(String yuan) {
        BigDecimal value = parseYuan(yuan);
        if (value.signum() <= 0) {
            throw new IllegalArgumentException("金额必须大于 0");
        }
        return value.movePointRight(2).longValueExact();
    }

    /**
     * 分转元字符串，固定两位小数。990 → "9.90"。
     */
    public static String fenToYuan(long fen) {
        if (fen < 0) {
            throw new IllegalArgumentException("金额不能为负数");
        }
        return BigDecimal.valueOf(fen, 2).toPlainString();
    }

    /**
     * 把合法金额统一为两位小数的字符串。"68" → "68.00"，"9.9" → "9.90"。
     */
    public static String normalizeYuan(String yuan) {
        return parseYuan(yuan).setScale(2).toPlainString();
    }

    /**
     * 两个元字符串按数值比较，忽略小数位差异："9.9" 等于 "9.90"。
     */
    public static boolean sameAmount(String left, String right) {
        return parseYuan(left).compareTo(parseYuan(right)) == 0;
    }

    /**
     * 解析元金额：只接受非负、最多两位小数的十进制字符串。
     */
    private static BigDecimal parseYuan(String yuan) {
        if (yuan == null) {
            throw new IllegalArgumentException("金额不能为空");
        }
        String value = yuan.trim();
        if (!YUAN_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("金额格式不正确，应为最多两位小数的元");
        }
        return new BigDecimal(value);
    }
}
