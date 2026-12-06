package com.xcw.picturebackend.controller;

import com.alipay.api.internal.util.AlipaySignature;
import com.xcw.picturebackend.config.AlipayProperties;
import com.xcw.picturebackend.manager.pay.AlipayManager;
import com.xcw.picturebackend.model.enums.VipGrantSourceEnum;
import com.xcw.picturebackend.service.VipOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 异步通知回调的 MockMvc 测试：用内存 RSA2048 密钥对真实签名，不访问网络。
 */
class AlipayNotifyControllerTest {

    private static final String APP_ID = "9021000000000001";

    private static final String SELLER_ID = "2088000000000001";

    private MockMvc mockMvc;

    private VipOrderService vipOrderService;

    private AlipayProperties alipayProperties;

    private String privateKeyBase64;

    @BeforeEach
    void setUp() throws Exception {
        KeyPair keyPair = generateKeyPair();
        privateKeyBase64 = encode(keyPair.getPrivate().getEncoded());

        alipayProperties = new AlipayProperties();
        alipayProperties.setEnabled(true);
        alipayProperties.setAppId(APP_ID);
        alipayProperties.setSellerId(SELLER_ID);
        alipayProperties.setPublicKey(encode(keyPair.getPublic().getEncoded()));

        vipOrderService = mock(VipOrderService.class);
        AlipayNotifyController controller = new AlipayNotifyController();
        ReflectionTestUtils.setField(controller, "alipayProperties", alipayProperties);
        ReflectionTestUtils.setField(controller, "alipayManager",
                new AlipayManager(alipayProperties, Optional.empty()));
        ReflectionTestUtils.setField(controller, "vipOrderService", vipOrderService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    @DisplayName("验签通过且订单金额一致：开通并返回纯文本 success")
    void validNotifyConfirms() throws Exception {
        when(vipOrderService.matchesOrderAmount("VIP1", "9.90")).thenReturn(true);
        when(vipOrderService.confirmPaid(
                eq("VIP1"), eq("trade1"), eq("TRADE_SUCCESS"), eq("9.90"),
                any(Date.class), eq(VipGrantSourceEnum.NOTIFY), any(Date.class)))
                .thenReturn(true);

        mockMvc.perform(postNotify(signed(baseParams())))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string("success"));

        verify(vipOrderService).confirmPaid(
                eq("VIP1"), eq("trade1"), eq("TRADE_SUCCESS"), eq("9.90"),
                any(Date.class), eq(VipGrantSourceEnum.NOTIFY), any(Date.class));
    }

    @Test
    @DisplayName("金额被篡改：验签失败，返回 fail 且不开通")
    void tamperedAmountFails() throws Exception {
        Map<String, String> params = signed(baseParams());
        params.put("total_amount", "0.01");

        mockMvc.perform(postNotify(params))
                .andExpect(content().string("fail"));

        verify(vipOrderService, never()).matchesOrderAmount(any(), any());
        verify(vipOrderService, never()).confirmPaid(
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("app_id 或 seller_id 不匹配：返回 fail，不开通")
    void wrongAppOrSellerFails() throws Exception {
        Map<String, String> wrongApp = baseParams();
        wrongApp.put("app_id", "9021000000000002");
        mockMvc.perform(postNotify(signed(wrongApp))).andExpect(content().string("fail"));

        Map<String, String> wrongSeller = baseParams();
        wrongSeller.put("seller_id", "2088000000000002");
        mockMvc.perform(postNotify(signed(wrongSeller))).andExpect(content().string("fail"));

        verify(vipOrderService, never()).confirmPaid(
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("订单不存在或金额不一致：返回 fail，不开通")
    void orderMismatchFails() throws Exception {
        when(vipOrderService.matchesOrderAmount("VIP1", "9.90")).thenReturn(false);

        mockMvc.perform(postNotify(signed(baseParams())))
                .andExpect(content().string("fail"));

        verify(vipOrderService, never()).confirmPaid(
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("非成功交易状态：返回 success，但不开通")
    void nonSuccessStatusAcknowledged() throws Exception {
        Map<String, String> params = baseParams();
        params.put("trade_status", "WAIT_BUYER_PAY");
        when(vipOrderService.matchesOrderAmount("VIP1", "9.90")).thenReturn(true);

        mockMvc.perform(postNotify(signed(params)))
                .andExpect(content().string("success"));

        verify(vipOrderService, never()).confirmPaid(
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("重复通知：都返回 success，幂等由 confirmPaid 保证")
    void duplicateNotifySuccess() throws Exception {
        when(vipOrderService.matchesOrderAmount("VIP1", "9.90")).thenReturn(true);
        when(vipOrderService.confirmPaid(
                any(), any(), any(), any(), any(), eq(VipGrantSourceEnum.NOTIFY), any()))
                .thenReturn(true);
        Map<String, String> params = signed(baseParams());

        mockMvc.perform(postNotify(params)).andExpect(content().string("success"));
        mockMvc.perform(postNotify(params)).andExpect(content().string("success"));

        verify(vipOrderService, times(2)).confirmPaid(
                any(), any(), any(), any(), any(), eq(VipGrantSourceEnum.NOTIFY), any());
    }

    @Test
    @DisplayName("支付开关关闭：返回 fail")
    void disabledReturnsFail() throws Exception {
        alipayProperties.setEnabled(false);

        mockMvc.perform(postNotify(signed(baseParams())))
                .andExpect(content().string("fail"));
    }

    private Map<String, String> baseParams() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("app_id", APP_ID);
        params.put("seller_id", SELLER_ID);
        params.put("out_trade_no", "VIP1");
        params.put("trade_no", "trade1");
        params.put("trade_status", "TRADE_SUCCESS");
        params.put("total_amount", "9.90");
        params.put("subject", "栖图月度会员");
        params.put("notify_id", "notify1");
        params.put("notify_time", "2026-11-30 17:10:00");
        params.put("gmt_payment", "2026-11-30 17:09:00");
        params.put("charset", "utf-8");
        params.put("version", "1.0");
        return params;
    }

    private Map<String, String> signed(Map<String, String> params) throws Exception {
        // 3 参数的 Map 版本默认 RSA(SHA1)；这里显式用 RSA2 与回调验签保持一致
        String content = AlipaySignature.getSignContent(params);
        String sign = AlipaySignature.rsaSign(content, privateKeyBase64, "UTF-8", "RSA2");
        params.put("sign", sign);
        params.put("sign_type", "RSA2");
        return params;
    }

    private MockHttpServletRequestBuilder postNotify(Map<String, String> params) {
        MockHttpServletRequestBuilder builder = post("/pay/alipay/notify");
        params.forEach(builder::param);
        return builder;
    }

    private static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
