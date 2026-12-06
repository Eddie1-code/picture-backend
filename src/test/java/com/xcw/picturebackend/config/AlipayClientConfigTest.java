package com.xcw.picturebackend.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 支付宝配置校验的单元测试（不启动 Spring，使用内存中生成的 RSA 密钥对）。
 */
class AlipayClientConfigTest {

    @Test
    @DisplayName("合法配置通过校验")
    void validConfigPasses() throws Exception {
        AlipayProperties properties = validProperties(generateKeyPair(2048));

        assertTrue(AlipayClientConfig.check(properties).isEmpty());
    }

    @Test
    @DisplayName("设置值会去掉首尾空白")
    void valuesAreTrimmed() {
        AlipayProperties properties = new AlipayProperties();
        properties.setAppId("  9021000000000001  ");
        properties.setNotifyUrl("  ");

        assertTrue("9021000000000001".equals(properties.getAppId()));
        assertTrue(properties.getNotifyUrl() == null);
    }

    @Test
    @DisplayName("带 PEM 头尾的私钥被拒绝")
    void pemWrappedPrivateKeyRejected() throws Exception {
        KeyPair keyPair = generateKeyPair(2048);
        AlipayProperties properties = validProperties(keyPair);
        String raw = encode(keyPair.getPrivate().getEncoded());
        properties.setAppPrivateKey("-----BEGIN PRIVATE KEY-----\n" + raw + "\n-----END PRIVATE KEY-----");

        assertTrue(errors(properties).contains("ALIPAY_APP_PRIVATE_KEY"));
    }

    @Test
    @DisplayName("私钥中间含空白被拒绝")
    void privateKeyWithWhitespaceRejected() throws Exception {
        KeyPair keyPair = generateKeyPair(2048);
        AlipayProperties properties = validProperties(keyPair);
        String raw = encode(keyPair.getPrivate().getEncoded());
        properties.setAppPrivateKey(raw.substring(0, 100) + " " + raw.substring(100));

        assertTrue(errors(properties).contains("ALIPAY_APP_PRIVATE_KEY"));
    }

    @Test
    @DisplayName("非官方网关被拒绝")
    void unknownGatewayRejected() throws Exception {
        AlipayProperties properties = validProperties(generateKeyPair(2048));
        properties.setGatewayUrl("https://example.com/gateway.do");

        assertTrue(errors(properties).contains("ALIPAY_GATEWAY_URL"));
    }

    @Test
    @DisplayName("1024 位私钥（长度不够）被拒绝")
    void shortPrivateKeyRejected() throws Exception {
        AlipayProperties properties = validProperties(generateKeyPair(1024));

        assertTrue(errors(properties).contains("ALIPAY_APP_PRIVATE_KEY"));
    }

    @Test
    @DisplayName("生产的通知地址为空或非 https 被拒绝；沙箱允许为空")
    void notifyUrlRules() throws Exception {
        AlipayProperties sandbox = validProperties(generateKeyPair(2048));
        sandbox.setNotifyUrl(null);
        assertFalse(errors(sandbox).contains("ALIPAY_NOTIFY_URL"));

        AlipayProperties prod = validProperties(generateKeyPair(2048));
        prod.setGatewayUrl(AlipayProperties.PROD_GATEWAY);
        prod.setNotifyUrl(null);
        assertTrue(errors(prod).contains("ALIPAY_NOTIFY_URL"));

        prod.setNotifyUrl("http://picture.xucanwei.xyz/api/pay/alipay/notify");
        assertTrue(errors(prod).contains("ALIPAY_NOTIFY_URL"));

        prod.setNotifyUrl("https://picture.xucanwei.xyz/api/pay/alipay/notify");
        assertFalse(errors(prod).contains("ALIPAY_NOTIFY_URL"));
    }

    @Test
    @DisplayName("toString 不包含私钥")
    void toStringDoesNotLeakPrivateKey() throws Exception {
        AlipayProperties properties = validProperties(generateKeyPair(2048));

        String text = properties.toString();

        assertFalse(text.contains(properties.getAppPrivateKey()));
        assertFalse(text.contains("-----"));
        assertTrue(text.contains("sandbox=true"));
    }

    private static List<String> errors(AlipayProperties properties) {
        return AlipayClientConfig.check(properties);
    }

    private static AlipayProperties validProperties(KeyPair keyPair) {
        AlipayProperties properties = new AlipayProperties();
        properties.setEnabled(true);
        properties.setGatewayUrl(AlipayProperties.SANDBOX_GATEWAY);
        properties.setAppId("9021000000000001");
        properties.setSellerId("2088130000000000");
        properties.setAppPrivateKey(encode(keyPair.getPrivate().getEncoded()));
        properties.setPublicKey(encode(keyPair.getPublic().getEncoded()));
        properties.setAppPublicKey(encode(keyPair.getPublic().getEncoded()));
        properties.setNotifyUrl(null);
        properties.setReturnUrl("http://localhost:5173/vip/pay/result");
        return properties;
    }

    private static KeyPair generateKeyPair(int bits) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(bits);
        return generator.generateKeyPair();
    }

    private static String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
