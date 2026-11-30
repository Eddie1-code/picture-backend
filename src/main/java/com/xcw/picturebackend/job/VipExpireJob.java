package com.xcw.picturebackend.job;

import com.xcw.picturebackend.service.VipMembershipService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.Date;

/**
 * 会员到期降级任务
 * - 每 5 分钟把"角色是 vip 且没有到期时间或已过期"的用户批量降回普通用户
 * - 权益判断不依赖本任务：isVipActive 实时按到期时间判断，本任务只负责让角色数据跟上
 * - 当前时间由 Java 传入；日志只记降级人数，不记具体用户
 */
@Slf4j
@Component
public class VipExpireJob {

    @Resource
    private VipMembershipService vipMembershipService;

    /**
     * 每 5 分钟执行一次（启动 1 分钟后开始）
     */
    @Scheduled(fixedDelay = 5L * 60 * 1000, initialDelay = 60L * 1000)
    public void downgradeExpiredVips() {
        try {
            int count = vipMembershipService.downgradeExpiredVips(new Date());
            if (count > 0) {
                log.info("VipExpireJob: 已将 {} 个过期会员降为普通用户", count);
            }
        } catch (Exception e) {
            log.warn("VipExpireJob.downgradeExpiredVips failed", e);
        }
    }
}
