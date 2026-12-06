package com.xcw.picturebackend.service;

import com.xcw.picturebackend.model.entity.User;
import com.xcw.picturebackend.service.impl.VipMembershipServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 有效会员判断的单元测试（不启动 Spring）。
 * 覆盖方案要求的四种情况：没有到期时间、刚好到期、未来到期、管理员；另加已过期和空值兜底。
 */
class VipMembershipServiceTest {

    /**
     * 固定的"当前时间"，测试结果不依赖运行时刻
     */
    private static final Date NOW = Date.from(Instant.parse("2026-10-13T08:00:00Z"));

    private static final long ONE_DAY_MILLIS = 24L * 60 * 60 * 1000;

    private final VipMembershipService vipMembershipService = new VipMembershipServiceImpl();

    @Test
    @DisplayName("没有到期时间：不算有效会员")
    void vipWithoutExpireTimeIsNotActive() {
        assertFalse(vipMembershipService.isVipActive(user("vip", null), NOW));
    }

    @Test
    @DisplayName("刚好到期：算过期")
    void vipExpiringExactlyNowIsExpired() {
        assertFalse(vipMembershipService.isVipActive(user("vip", new Date(NOW.getTime())), NOW));
    }

    @Test
    @DisplayName("未来到期：有效会员")
    void vipExpiringInFutureIsActive() {
        assertTrue(vipMembershipService.isVipActive(user("vip", new Date(NOW.getTime() + 1_000L)), NOW));
    }

    @Test
    @DisplayName("管理员：即使带着未来的到期时间也不算会员")
    void adminIsNeverActiveVip() {
        assertFalse(vipMembershipService.isVipActive(user("admin", new Date(NOW.getTime() + ONE_DAY_MILLIS)), NOW));
    }

    @Test
    @DisplayName("已过期、普通用户、空值：都不算有效会员")
    void expiredOrPlainOrNullIsNotActive() {
        assertFalse(vipMembershipService.isVipActive(user("vip", new Date(NOW.getTime() - 1_000L)), NOW));
        assertFalse(vipMembershipService.isVipActive(user("user", new Date(NOW.getTime() + ONE_DAY_MILLIS)), NOW));
        assertFalse(vipMembershipService.isVipActive(null, NOW));
        assertFalse(vipMembershipService.isVipActive(user("vip", new Date(NOW.getTime() + ONE_DAY_MILLIS)), null));
    }

    @Test
    @DisplayName("叠加规则：未开通或已过期从现在算起，有效期内从原到期时间算起")
    void calculateExpireTime() {
        // 从未开通
        assertEquals(NOW.getTime() + 30 * ONE_DAY_MILLIS,
                vipMembershipService.calculateExpireTime(null, NOW, 30).getTime());
        // 已过期
        assertEquals(NOW.getTime() + 30 * ONE_DAY_MILLIS,
                vipMembershipService.calculateExpireTime(new Date(NOW.getTime() - ONE_DAY_MILLIS), NOW, 30).getTime());
        // 刚好到期算过期
        assertEquals(NOW.getTime() + 30 * ONE_DAY_MILLIS,
                vipMembershipService.calculateExpireTime(new Date(NOW.getTime()), NOW, 30).getTime());
        // 有效期内：原到期 + 365 天
        long future = NOW.getTime() + 10 * ONE_DAY_MILLIS;
        assertEquals(future + 365 * ONE_DAY_MILLIS,
                vipMembershipService.calculateExpireTime(new Date(future), NOW, 365).getTime());
    }

    @Test
    @DisplayName("跨月按天数累加：1 月 31 日 + 30 天 = 3 月 2 日")
    void calculateExpireTimeAcrossMonth() {
        Date jan31 = Date.from(Instant.parse("2026-01-31T00:00:00Z"));
        Date jan1 = Date.from(Instant.parse("2026-01-01T00:00:00Z"));
        Date result = vipMembershipService.calculateExpireTime(jan31, jan1, 30);

        assertEquals(Date.from(Instant.parse("2026-03-02T00:00:00Z")).getTime(), result.getTime());
    }

    @Test
    @DisplayName("天数小于 1 被拒绝")
    void invalidDurationRejected() {
        assertFalseTry(() -> vipMembershipService.calculateExpireTime(null, NOW, 0));
        assertFalseTry(() -> vipMembershipService.calculateExpireTime(null, null, 30));
    }

    private static void assertFalseTry(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            return;
        }
        throw new AssertionError("应当抛异常");
    }

    private static User user(String userRole, Date vipExpireTime) {
        User user = new User();
        user.setUserRole(userRole);
        user.setVipExpireTime(vipExpireTime);
        return user;
    }
}
