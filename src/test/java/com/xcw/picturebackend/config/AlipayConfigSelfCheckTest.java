package com.xcw.picturebackend.config;

import com.alipay.api.AlipayApiException;
import com.alipay.api.AlipayClient;
import com.alipay.api.AlipayConfig;
import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.internal.util.AlipayLogger;
import com.alipay.api.request.AlipayTradeQueryRequest;
import com.alipay.api.response.AlipayTradeQueryResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 支付宝沙箱配置自检。
 * <p>
 * 默认跳过；加 -Dalipay.selfcheck=true 才运行：
 * <pre>mvn -q test -Dtest=AlipayConfigSelfCheckTest -Dalipay.selfcheck=true</pre>
 * 直接读取 .env.alipay（可用 ALIPAY_ENV_FILE 指定路径），系统环境变量优先。
 * 只输出 ✅/❌ 和错误码，不打印任何配置值。
 */
@EnabledIfSystemProperty(named = "alipay.selfcheck", matches = "true")
class AlipayConfigSelfCheckTest {

    private static final String[] KEYS = {
            "ALIPAY_ENABLED",
            "ALIPAY_GATEWAY_URL",
            "ALIPAY_APP_ID",
            "ALIPAY_SELLER_ID",
            "ALIPAY_APP_PRIVATE_KEY",
            "ALIPAY_PUBLIC_KEY",
            "ALIPAY_APP_PUBLIC_KEY",
            "ALIPAY_NOTIFY_URL",
            "ALIPAY_RETURN_URL",
            "ALIPAY_SANDBOX_SELLER_ACCOUNT",
            "ALIPAY_SANDBOX_BUYER_ACCOUNT"
    };

    @Test
    void selfCheck() throws Exception {
        // 关闭 SDK 自带日志，避免请求参数进入日志
        AlipayLogger.setNeedEnableLogger(false);

        AlipayProperties properties = loadProperties();

        boolean allOk = true;
        System.out.println("== 1. 配置项 ==");
        allOk &= report("ALIPAY_APP_ID 已配置且为 16 位数字",
                properties.getAppId() != null && properties.getAppId().matches("\\d{16}"));
        allOk &= report("ALIPAY_SELLER_ID 已配置且为 2088 开头 16 位",
                properties.getSellerId() != null && properties.getSellerId().matches("2088\\d{12}"));
        PrivateKey privateKey = AlipayClientConfig.parsePrivateKey(properties.getAppPrivateKey());
        allOk &= report("ALIPAY_APP_PRIVATE_KEY 已配置且可按 PKCS#8 解析", privateKey != null);
        PublicKey alipayPublicKey = AlipayClientConfig.parsePublicKey(properties.getPublicKey());
        allOk &= report("ALIPAY_PUBLIC_KEY 已配置且可按 X.509 解析", alipayPublicKey != null);
        PublicKey appPublicKey = AlipayClientConfig.parsePublicKey(properties.getAppPublicKey());
        allOk &= report("ALIPAY_APP_PUBLIC_KEY 已配置且可按 X.509 解析", appPublicKey != null);
        allOk &= report("ALIPAY_SANDBOX_SELLER_ACCOUNT 已配置",
                properties.getSandboxSellerAccount() != null);
        allOk &= report("ALIPAY_SANDBOX_BUYER_ACCOUNT 已配置",
                properties.getSandboxBuyerAccount() != null);

        System.out.println("== 2. 密钥配对 ==");
        allOk &= report("应用私钥签名、应用公钥验签通过",
                verifyKeyPair(privateKey, appPublicKey));

        System.out.println("== 3. 沙箱网关连通与响应签名 ==");
        allOk &= checkSandboxQuery(properties, privateKey, alipayPublicKey);

        System.out.println(allOk ? "✅ 沙箱环境校验通过" : "❌ 沙箱环境校验未通过");
        assertTrue(allOk, "支付宝沙箱自检未通过，请查看上方 ❌ 项");
    }

    private static boolean verifyKeyPair(PrivateKey privateKey, PublicKey publicKey) throws Exception {
        if (privateKey == null || publicKey == null) {
            return false;
        }
        byte[] data = "alipay-selfcheck".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(privateKey);
        signer.update(data);
        byte[] signature = signer.sign();
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(publicKey);
        verifier.update(data);
        return verifier.verify(signature);
    }

    /**
     * 向沙箱网关查询一个不存在的订单，期望 ACQ.TRADE_NOT_EXIST。
     * 响应如带签名，SDK 会用支付宝公钥自动校验，校验失败会抛异常。
     */
    private static boolean checkSandboxQuery(AlipayProperties properties,
                                             PrivateKey privateKey,
                                             PublicKey alipayPublicKey) {
        if (privateKey == null || alipayPublicKey == null || properties.getAppId() == null) {
            return report("前置配置不全，跳过网关查询", false);
        }
        AlipayConfig config = new AlipayConfig();
        config.setServerUrl(properties.getGatewayUrl());
        config.setAppId(properties.getAppId());
        config.setPrivateKey(properties.getAppPrivateKey());
        config.setFormat("json");
        config.setCharset("UTF-8");
        config.setAlipayPublicKey(properties.getPublicKey());
        config.setSignType("RSA2");
        config.setConnectTimeout(5_000);
        config.setReadTimeout(10_000);

        String outTradeNo = "SELFCHECK" + System.currentTimeMillis();
        try {
            AlipayClient client = new DefaultAlipayClient(config);
            AlipayTradeQueryRequest request = new AlipayTradeQueryRequest();
            request.setBizContent("{\"out_trade_no\":\"" + outTradeNo + "\"}");
            AlipayTradeQueryResponse response = client.execute(request);
            if ("ACQ.TRADE_NOT_EXIST".equals(response.getSubCode())) {
                return report("沙箱网关返回 ACQ.TRADE_NOT_EXIST（响应签名校验通过）", true);
            }
            String code = response.getSubCode() != null ? response.getSubCode() : response.getCode();
            return report("沙箱网关返回了非预期错误码 " + code, false);
        } catch (AlipayApiException e) {
            String code = e.getErrCode();
            System.out.println("[WARN] 网关查询异常：AlipayApiException" + (code == null ? "" : "（错误码 " + code + "）"));
            return report("沙箱网关查询失败（可能网络不可达或签名校验失败）", false);
        } catch (Exception e) {
            System.out.println("[WARN] 网关查询异常：" + e.getClass().getSimpleName());
            return report("沙箱网关查询失败（可能网络不可达）", false);
        }
    }

    private static boolean report(String name, boolean ok) {
        // 额外带 [OK]/[FAIL]：中文 Windows 控制台是 GBK，✅/❌ 可能显示为 ?
        System.out.println((ok ? "✅ [OK] " : "❌ [FAIL] ") + name);
        return ok;
    }

    private static AlipayProperties loadProperties() throws IOException {
        String configured = System.getenv("ALIPAY_ENV_FILE");
        Path path = Paths.get(configured != null && !configured.isBlank() ? configured : "./.env.alipay");
        System.out.println("配置来源：" + path.toAbsolutePath());

        Properties props = new Properties();
        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
        }
        // 系统环境变量优先
        for (String key : KEYS) {
            String env = System.getenv(key);
            if (env != null) {
                props.setProperty(key, env);
            }
        }

        AlipayProperties properties = new AlipayProperties();
        properties.setEnabled(Boolean.parseBoolean(props.getProperty("ALIPAY_ENABLED", "false").trim()));
        properties.setGatewayUrl(props.getProperty("ALIPAY_GATEWAY_URL", ""));
        properties.setAppId(props.getProperty("ALIPAY_APP_ID", ""));
        properties.setSellerId(props.getProperty("ALIPAY_SELLER_ID", ""));
        properties.setAppPrivateKey(props.getProperty("ALIPAY_APP_PRIVATE_KEY", ""));
        properties.setPublicKey(props.getProperty("ALIPAY_PUBLIC_KEY", ""));
        properties.setAppPublicKey(props.getProperty("ALIPAY_APP_PUBLIC_KEY", ""));
        properties.setNotifyUrl(props.getProperty("ALIPAY_NOTIFY_URL", ""));
        properties.setReturnUrl(props.getProperty("ALIPAY_RETURN_URL", ""));
        properties.setSandboxSellerAccount(props.getProperty("ALIPAY_SANDBOX_SELLER_ACCOUNT", ""));
        properties.setSandboxBuyerAccount(props.getProperty("ALIPAY_SANDBOX_BUYER_ACCOUNT", ""));
        return properties;
    }
}
