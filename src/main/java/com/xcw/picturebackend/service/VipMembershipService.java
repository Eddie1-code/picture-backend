package com.xcw.picturebackend.service;

import com.xcw.picturebackend.model.entity.User;

import java.util.Date;

/**
 * 会员有效期规则：有效会员判断、到期降级。
 * <p>
 * "当前时间"一律由调用方传入：便于测试，也避免使用数据库的 NOW()
 * （数据库连接按 UTC，JVM 按 Asia/Shanghai，两边的 NOW() 不一致）。
 */
public interface VipMembershipService {

    /**
     * 是否为有效会员：角色是 vip 且到期时间晚于 now（刚好到期算过期）。
     * <p>
     * 管理员返回 false：管理员不受上传次数限制，徽章也显示管理员。
     *
     * @param user 用户，为空时返回 false
     * @param now  当前时间，为空时返回 false
     * @return 是否为有效会员
     */
    boolean isVipActive(User user, Date now);

    /**
     * 把"角色是 vip 且没有到期时间或已过期（到期时间 <= now）"的用户批量降回普通用户。
     *
     * @param now 当前时间，由 Java 传入
     * @return 降级人数
     */
    int downgradeExpiredVips(Date now);
}
