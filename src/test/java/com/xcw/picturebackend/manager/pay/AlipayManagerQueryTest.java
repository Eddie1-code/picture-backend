package com.xcw.picturebackend.manager.pay;

import com.alipay.api.AlipayClient;
import com.alipay.api.request.AlipayTradeQueryRequest;
import com.alipay.api.response.AlipayTradeQueryResponse;
import com.xcw.picturebackend.config.AlipayProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Date;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 查单结果映射的单元测试（AlipayClient 用 Mockito）
 */
@ExtendWith(MockitoExtension.class)
class AlipayManagerQueryTest {

    @Mock
    private AlipayClient alipayClient;

    private AlipayManager alipayManager;

    @BeforeEach
    void setUp() {
        AlipayProperties properties = new AlipayProperties();
        properties.setEnabled(true);
        alipayManager = new AlipayManager(properties, Optional.of(alipayClient));
    }

    @Test
    @DisplayName("TRADE_SUCCESS / TRADE_FINISHED 映射为已付，并带金额、交易号和付款时间")
    void paidMapping() throws Exception {
        Date payTime = new Date();
        AlipayTradeQueryResponse response = response("10000", null, "TRADE_SUCCESS");
        response.setTradeNo("trade1");
        response.setTotalAmount("9.90");
        response.setSendPayDate(payTime);
        when(alipayClient.execute(any(AlipayTradeQueryRequest.class))).thenReturn(response);

        AlipayTradeResult result = alipayManager.query("VIP1");

        assertEquals(AlipayTradeResult.Kind.PAID, result.getKind());
        assertEquals("trade1", result.getTradeNo());
        assertEquals("9.90", result.getTotalAmount());
        assertSame(payTime, result.getPayTime());
    }

    @Test
    @DisplayName("TRADE_FINISHED 也算已付")
    void finishedMapping() throws Exception {
        when(alipayClient.execute(any(AlipayTradeQueryRequest.class)))
                .thenReturn(response("10000", null, "TRADE_FINISHED"));

        assertEquals(AlipayTradeResult.Kind.PAID, alipayManager.query("VIP1").getKind());
    }

    @Test
    @DisplayName("WAIT_BUYER_PAY / TRADE_CLOSED 分别映射为待付和已关闭")
    void waitAndClosedMapping() throws Exception {
        when(alipayClient.execute(any(AlipayTradeQueryRequest.class)))
                .thenReturn(response("10000", null, "WAIT_BUYER_PAY"), response("10000", null, "TRADE_CLOSED"));

        assertEquals(AlipayTradeResult.Kind.WAIT_PAY, alipayManager.query("VIP1").getKind());
        assertEquals(AlipayTradeResult.Kind.CLOSED, alipayManager.query("VIP1").getKind());
    }

    @Test
    @DisplayName("ACQ.TRADE_NOT_EXIST 映射为交易不存在")
    void notExistMapping() throws Exception {
        when(alipayClient.execute(any(AlipayTradeQueryRequest.class)))
                .thenReturn(response("40004", "ACQ.TRADE_NOT_EXIST", null));

        assertEquals(AlipayTradeResult.Kind.NOT_EXIST, alipayManager.query("VIP1").getKind());
    }

    @Test
    @DisplayName("其他错误码和网络异常都映射为 UNKNOWN")
    void unknownMapping() throws Exception {
        when(alipayClient.execute(any(AlipayTradeQueryRequest.class)))
                .thenReturn(response("40004", "isp.unknow-error", null))
                .thenThrow(new RuntimeException("network"));

        assertEquals(AlipayTradeResult.Kind.UNKNOWN, alipayManager.query("VIP1").getKind());
        assertEquals(AlipayTradeResult.Kind.UNKNOWN, alipayManager.query("VIP2").getKind());
    }

    private static AlipayTradeQueryResponse response(String code, String subCode, String tradeStatus) {
        AlipayTradeQueryResponse response = new AlipayTradeQueryResponse();
        response.setCode(code);
        response.setSubCode(subCode);
        response.setTradeStatus(tradeStatus);
        return response;
    }
}
