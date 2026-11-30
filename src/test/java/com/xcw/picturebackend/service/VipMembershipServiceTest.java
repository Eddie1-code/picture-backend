package com.xcw.picturebackend.service;

import com.xcw.picturebackend.model.entity.User;
import com.xcw.picturebackend.service.impl.VipMembershipServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Date;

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

    private static User user(String userRole, Date vipExpireTime) {
        User user = new User();
        user.setUserRole(userRole);
        user.setVipExpireTime(vipExpireTime);
        return user;
    }
}
