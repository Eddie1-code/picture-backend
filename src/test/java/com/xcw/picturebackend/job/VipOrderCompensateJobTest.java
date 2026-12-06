package com.xcw.picturebackend.job;

import com.xcw.picturebackend.config.AlipayProperties;
import com.xcw.picturebackend.service.VipOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 补偿任务调度的单元测试（不启动 Spring）
 */
class VipOrderCompensateJobTest {

    private AlipayProperties alipayProperties;

    private VipOrderService vipOrderService;

    private VipOrderCompensateJob job;

    @BeforeEach
    void setUp() {
        alipayProperties = new AlipayProperties();
        vipOrderService = mock(VipOrderService.class);
        job = new VipOrderCompensateJob();
        ReflectionTestUtils.setField(job, "alipayProperties", alipayProperties);
        ReflectionTestUtils.setField(job, "vipOrderService", vipOrderService);
    }

    @Test
    @DisplayName("支付开关关闭时不执行补偿")
    void disabledSkips() {
        alipayProperties.setEnabled(false);

        job.compensate();

        verify(vipOrderService, never()).compensatePendingOrders(any(Date.class));
    }

    @Test
    @DisplayName("开关打开时执行一轮")
    void enabledRuns() {
        alipayProperties.setEnabled(true);
        when(vipOrderService.compensatePendingOrders(any(Date.class))).thenReturn(2);

        job.compensate();

        verify(vipOrderService).compensatePendingOrders(any(Date.class));
    }

    @Test
    @DisplayName("单轮异常被吞掉，不影响下一轮")
    void exceptionSwallowed() {
        alipayProperties.setEnabled(true);
        when(vipOrderService.compensatePendingOrders(any(Date.class)))
                .thenThrow(new RuntimeException("boom"));

        assertDoesNotThrow(job::compensate);
    }
}
