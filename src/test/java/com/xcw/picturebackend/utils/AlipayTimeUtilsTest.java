package com.xcw.picturebackend.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 支付宝时间格式化的单元测试
 */
class AlipayTimeUtilsTest {

    @Test
    @DisplayName("按 Asia/Shanghai 格式化：UTC 10:05 → 18:05")
    void formatShanghai() {
        Date date = Date.from(Instant.parse("2026-12-31T10:05:01Z"));
        assertEquals("2026-12-31 18:05:01", AlipayTimeUtils.format(date));
    }

    @Test
    @DisplayName("解析后再格式化保持一致")
    void parseRoundTrip() {
        Date parsed = AlipayTimeUtils.parse("2026-11-30 17:09:00");
        assertEquals("2026-11-30 17:09:00", AlipayTimeUtils.format(parsed));
    }

    @Test
    @DisplayName("空值和非法格式返回 null")
    void parseInvalid() {
        assertNull(AlipayTimeUtils.parse(null));
        assertNull(AlipayTimeUtils.parse(" "));
        assertNull(AlipayTimeUtils.parse("2026/11/30 17:09"));
        assertNull(AlipayTimeUtils.parse("not-a-time"));
    }
}
