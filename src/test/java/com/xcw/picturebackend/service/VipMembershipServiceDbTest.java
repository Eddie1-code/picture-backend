package com.xcw.picturebackend.service;

import com.xcw.picturebackend.mapper.UserMapper;
import com.xcw.picturebackend.model.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 可选的数据库集成测试：验证到期降级 SQL。
 * <p>
 * 默认跳过；加 -Dit.db=true 才运行，需要本地 MySQL 和 Redis（会启动完整的 Spring 上下文）：
 * <pre>mvn -q test -Dtest=VipMembershipServiceDbTest -Dit.db=true</pre>
 * 每个测试都在事务里执行，结束后整体回滚，不在本地库留下数据
 * （包括本地库里原有的过期会员，降级结果同样回滚）。
 */
@SpringBootTest
@Transactional
@EnabledIfSystemProperty(named = "it.db", matches = "true")
class VipMembershipServiceDbTest {

    @Resource
    private VipMembershipService vipMembershipService;

    @Resource
    private UserMapper userMapper;

    @Test
    @DisplayName("降级只处理 vip 且没有到期时间或已过期的用户；刚好到期也降级；只改角色不改到期时间")
    void downgradeExpiredVips() {
        // DATETIME 不存毫秒（写入时按秒取整），用整秒的 now 才能准确构造"刚好到期"
        Date now = Date.from(Instant.now().truncatedTo(ChronoUnit.SECONDS));
        Date past = new Date(now.getTime() - 60_000L);
        Date future = new Date(now.getTime() + 60_000L);
        String prefix = "it_vipexp_" + Long.toString(System.nanoTime(), 36) + "_";

        long vipNoExpire = insertUser(prefix + "a", "vip", null);
        long vipExpired = insertUser(prefix + "b", "vip", past);
        long vipExpireNow = insertUser(prefix + "c", "vip", now);
        long vipActive = insertUser(prefix + "d", "vip", future);
        long adminExpired = insertUser(prefix + "e", "admin", past);
        long plainUser = insertUser(prefix + "f", "user", null);

        int count = vipMembershipService.downgradeExpiredVips(now);

        // 本地库里可能还有其他过期会员，人数只校验下限
        assertTrue(count >= 3, "至少降级本测试插入的 3 个过期会员，实际 " + count);
        assertEquals("user", userMapper.selectById(vipNoExpire).getUserRole());
        assertEquals("user", userMapper.selectById(vipExpired).getUserRole());
        assertEquals("user", userMapper.selectById(vipExpireNow).getUserRole());
        assertEquals("vip", userMapper.selectById(vipActive).getUserRole());
        assertEquals("admin", userMapper.selectById(adminExpired).getUserRole());
        assertEquals("user", userMapper.selectById(plainUser).getUserRole());
        assertEquals(past, userMapper.selectById(vipExpired).getVipExpireTime(), "降级不应改动到期时间");
    }

    private long insertUser(String userAccount, String userRole, Date vipExpireTime) {
        User user = new User();
        user.setUserAccount(userAccount);
        // 测试数据不会用于登录，且随事务回滚
        user.setUserPassword("it-placeholder");
        user.setUserName(userAccount);
        user.setUserRole(userRole);
        user.setVipExpireTime(vipExpireTime);
        userMapper.insert(user);
        return user.getId();
    }
}
