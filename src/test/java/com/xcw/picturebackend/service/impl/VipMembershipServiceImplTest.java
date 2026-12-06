package com.xcw.picturebackend.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.xcw.picturebackend.mapper.UserMapper;
import com.xcw.picturebackend.model.entity.User;
import com.xcw.picturebackend.service.VipGrantResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 开通会员的单元测试（不启动 Spring；UserMapper 用 Mockito）
 */
class VipMembershipServiceImplTest {

    private static final Date NOW = Date.from(Instant.parse("2026-11-30T08:00:00Z"));

    private static final long ONE_DAY_MILLIS = 24L * 60 * 60 * 1000;

    private UserMapper userMapper;

    private VipMembershipServiceImpl vipMembershipService;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        vipMembershipService = new VipMembershipServiceImpl();
        ReflectionTestUtils.setField(vipMembershipService, "userMapper", userMapper);
    }

    @Test
    @DisplayName("普通用户开通：角色改为 vip，到期时间叠加")
    @SuppressWarnings("unchecked")
    void grantNormalUser() {
        User user = user("user", new Date(NOW.getTime() + 5 * ONE_DAY_MILLIS));
        when(userMapper.selectByIdForUpdate(1L)).thenReturn(user);

        VipGrantResult result = vipMembershipService.grantVip(1L, 30, NOW);

        assertEquals(user.getVipExpireTime(), result.getBefore());
        assertEquals(NOW.getTime() + 35 * ONE_DAY_MILLIS, result.getAfter().getTime());

        ArgumentCaptor<UpdateWrapper<User>> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(userMapper).update(isNull(), captor.capture());
        String sqlSet = captor.getValue().getSqlSet();
        assertTrue(sqlSet.contains("vipExpireTime"), sqlSet);
        assertTrue(sqlSet.contains("userRole"), sqlSet);
    }

    @Test
    @DisplayName("管理员开通：只延长到期时间，角色保持 admin")
    @SuppressWarnings("unchecked")
    void grantAdminKeepsRole() {
        User admin = user("admin", new Date(NOW.getTime() + 5 * ONE_DAY_MILLIS));
        when(userMapper.selectByIdForUpdate(1L)).thenReturn(admin);

        VipGrantResult result = vipMembershipService.grantVip(1L, 30, NOW);

        assertEquals(NOW.getTime() + 35 * ONE_DAY_MILLIS, result.getAfter().getTime());

        ArgumentCaptor<UpdateWrapper<User>> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(userMapper).update(isNull(), captor.capture());
        String sqlSet = captor.getValue().getSqlSet();
        assertTrue(sqlSet.contains("vipExpireTime"), sqlSet);
        assertFalse(sqlSet.contains("userRole"), sqlSet);
    }

    @Test
    @DisplayName("从未开通：从现在开始加套餐天数")
    void grantNewVip() {
        when(userMapper.selectByIdForUpdate(1L)).thenReturn(user("user", null));

        VipGrantResult result = vipMembershipService.grantVip(1L, 1, NOW);

        assertNull(result.getBefore());
        assertEquals(NOW.getTime() + ONE_DAY_MILLIS, result.getAfter().getTime());
    }

    private static User user(String role, Date expireTime) {
        User user = new User();
        user.setId(1L);
        user.setUserRole(role);
        user.setVipExpireTime(expireTime);
        return user;
    }
}
