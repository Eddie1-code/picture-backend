package com.xcw.picturebackend.manager.pay;

import com.alipay.api.AlipayClient;
import com.alipay.api.AlipayConfig;
import com.alipay.api.DefaultAlipayClient;
import com.xcw.picturebackend.config.AlipayProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 支付表单生成的单元测试：使用内存中生成的 RSA2048 密钥对，不访问网络。
 */
class AlipayManagerTest {

    private AlipayProperties properties;

    private AlipayManager alipayManager;

    @BeforeEach
    void setUp() throws Exception {
        KeyPair keyPair = generateKeyPair();
        properties = new AlipayProperties();
        properties.setEnabled(true);
        properties.setAppId("9021000000000001");
        properties.setSellerId("2088000000000001");
        properties.setAppPrivateKey(encode(keyPair.getPrivate().getEncoded()));
        properties.setPublicKey(encode(keyPair.getPublic().getEncoded()));
        properties.setGatewayUrl(AlipayProperties.SANDBOX_GATEWAY);
        properties.setReturnUrl("http://localhost:5173/vip/pay/result");
        properties.setNotifyUrl(null);

        AlipayConfig config = new AlipayConfig();
        config.setServerUrl(AlipayProperties.SANDBOX_GATEWAY);
        config.setAppId(properties.getAppId());
        config.setPrivateKey(properties.getAppPrivateKey());
        config.setFormat("json");
        config.setCharset("UTF-8");
        config.setAlipayPublicKey(properties.getPublicKey());
        config.setSignType("RSA2");
        AlipayClient client = new DefaultAlipayClient(config);
        alipayManager = new AlipayManager(properties, Optional.of(client));
    }

    @Test
    @DisplayName("表单包含 biz_content、两位小数金额、产品码、time_expire 和 return_url")
    void pagePayBuildsForm() throws Exception {
        Date expireTime = Date.from(Instant.parse("2026-12-31T10:05:01Z"));

        String html = alipayManager.pagePay("VIP123456", "9.90", "栖图月度会员", expireTime);

        assertTrue(html.contains("alipay.trade.page.pay"));
        assertTrue(html.contains("&quot;total_amount&quot;:&quot;9.90&quot;"), html);
        assertTrue(html.contains("&quot;product_code&quot;:&quot;FAST_INSTANT_TRADE_PAY&quot;"), html);
        // Asia/Shanghai = UTC+8
        assertTrue(html.contains("&quot;time_expire&quot;:&quot;2026-12-31 18:05:01&quot;"), html);
        assertTrue(html.contains("return_url"), html);
        assertTrue(html.contains("VIP123456"), html);
    }

    @Test
    @DisplayName("notify_url 有值时才带上，为空时不带")
    void notifyUrlIncludedOnlyWhenConfigured() throws Exception {
        Date expireTime = Date.from(Instant.parse("2026-12-31T10:05:01Z"));

        String withoutNotify = alipayManager.pagePay("VIP1", "9.90", "月度", expireTime);
        assertFalse(withoutNotify.contains("notify_url"), withoutNotify);

        properties.setNotifyUrl("https://www.xucanwei.xyz/api/pay/alipay/notify");
        String withNotify = alipayManager.pagePay("VIP2", "9.90", "月度", expireTime);
        assertTrue(withNotify.contains("notify_url"), withNotify);
    }

    @Test
    @DisplayName("支付开关关闭时不生成表单")
    void disabledPayRejected() {
        properties.setEnabled(false);

        try {
            alipayManager.pagePay("VIP1", "9.90", "月度", new Date());
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("支付暂未开启"));
            return;
        }
        throw new AssertionError("应当拒绝未开启支付的下单");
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
