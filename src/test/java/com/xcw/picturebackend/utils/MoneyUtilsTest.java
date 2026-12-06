package com.xcw.picturebackend.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 元/分转换的单元测试（不启动 Spring）
 */
class MoneyUtilsTest {

    @Test
    @DisplayName("元转分：9.90 → 990，68 → 6800")
    void yuanToFen() {
        assertEquals(990L, MoneyUtils.yuanToFen("9.90"));
        assertEquals(6800L, MoneyUtils.yuanToFen("68"));
        assertEquals(1L, MoneyUtils.yuanToFen("0.01"));
    }

    @Test
    @DisplayName("分转元：990 → 9.90")
    void fenToYuan() {
        assertEquals("9.90", MoneyUtils.fenToYuan(990));
        assertEquals("6800.00", MoneyUtils.fenToYuan(680000));
        assertEquals("0.01", MoneyUtils.fenToYuan(1));
    }

    @Test
    @DisplayName("超过两位小数、非数字、零和负数都被拒绝")
    void invalidYuanRejected() {
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.yuanToFen("0.001"));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.yuanToFen("abc"));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.yuanToFen(""));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.yuanToFen(null));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.yuanToFen("0"));
        assertThrows(IllegalArgumentException.class, () -> MoneyUtils.yuanToFen("-1.00"));
    }

    @Test
    @DisplayName("按数值比较，忽略小数位差异")
    void sameAmountIgnoresScale() {
        assertTrue(MoneyUtils.sameAmount("9.9", "9.90"));
        assertTrue(MoneyUtils.sameAmount("68", "68.00"));
        assertFalse(MoneyUtils.sameAmount("9.90", "9.91"));
    }

    @Test
    @DisplayName("统一格式为两位小数")
    void normalize() {
        assertEquals("9.90", MoneyUtils.normalizeYuan("9.9"));
        assertEquals("68.00", MoneyUtils.normalizeYuan("68"));
    }
}
