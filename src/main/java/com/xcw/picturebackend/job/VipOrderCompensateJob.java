package com.xcw.picturebackend.job;

import com.xcw.picturebackend.config.AlipayProperties;
import com.xcw.picturebackend.service.VipOrderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.Date;

/**
 * 会员订单补偿任务：每 60 秒一轮，只在支付开关打开时运行。
 * - 下单超过 1 分钟仍待支付：查单，已付就开通
 * - 过了截止时间 1 分钟仍待支付：再查一次，按结果远程关单或本地关闭
 * - 每轮最多处理 50 单，按截止时间升序
 */
@Slf4j
@Component
public class VipOrderCompensateJob {

    @Resource
    private AlipayProperties alipayProperties;

    @Resource
    private VipOrderService vipOrderService;

    @Scheduled(fixedDelay = 60_000L, initialDelay = 60_000L)
    public void compensate() {
        if (!alipayProperties.isEnabled()) {
            return;
        }
        try {
            int processed = vipOrderService.compensatePendingOrders(new Date());
            if (processed > 0) {
                log.info("VipOrderCompensateJob: 本轮处理 {} 个待支付订单", processed);
            }
        } catch (Exception e) {
            log.warn("VipOrderCompensateJob.compensate failed, error={}", e.getClass().getSimpleName());
        }
    }
}
