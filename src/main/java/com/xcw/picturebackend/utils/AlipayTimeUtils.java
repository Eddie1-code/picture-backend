package com.xcw.picturebackend.utils;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.TimeZone;

/**
 * 支付宝时间格式化：yyyy-MM-dd HH:mm:ss，显式按 Asia/Shanghai。
 * <p>
 * 数据库连接是 UTC、JVM 是 Asia/Shanghai，传给支付宝的时间必须显式指定时区，不能依赖默认值。
 */
public final class AlipayTimeUtils {

    public static final String PATTERN = "yyyy-MM-dd HH:mm:ss";

    public static final String ZONE = "Asia/Shanghai";

    private AlipayTimeUtils() {
    }

    /**
     * 格式化给支付宝的时间；SimpleDateFormat 非线程安全，每次新建。
     */
    public static String format(Date date) {
        if (date == null) {
            throw new IllegalArgumentException("时间不能为空");
        }
        SimpleDateFormat format = newFormatter();
        return format.format(date);
    }

    /**
     * 解析支付宝返回的时间；空值或格式不对时返回 null。
     */
    public static Date parse(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        SimpleDateFormat format = newFormatter();
        format.setLenient(false);
        try {
            return format.parse(text.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static SimpleDateFormat newFormatter() {
        SimpleDateFormat format = new SimpleDateFormat(PATTERN);
        format.setTimeZone(TimeZone.getTimeZone(ZONE));
        return format;
    }
}
