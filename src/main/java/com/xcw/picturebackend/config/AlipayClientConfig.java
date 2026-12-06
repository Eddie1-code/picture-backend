package com.xcw.picturebackend.config;

import com.alipay.api.AlipayClient;
import com.alipay.api.AlipayConfig;
import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.internal.util.AlipayLogger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import javax.annotation.PostConstruct;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 支付宝客户端配置与启动检查。
 * <p>
 * 开关（alipay.enabled）打开时才创建 {@link AlipayClient}；创建的同一时刻做一次配置校验，
 * 任一项不满足就启动失败。报错只写变量名，不写任何配置值。
 */
@Slf4j
@Configuration
public class AlipayClientConfig {

    private static final Pattern APP_ID_PATTERN = Pattern.compile("^\\d{16}$");

    private static final Pattern SELLER_ID_PATTERN = Pattern.compile("^2088\\d{12}$");

    private static final int MIN_RSA_BITS = 2048;

    private static final int CONNECT_TIMEOUT_MILLIS = 5_000;

    private static final int READ_TIMEOUT_MILLIS = 10_000;

    private final AlipayProperties properties;

    public AlipayClientConfig(AlipayProperties properties) {
        this.properties = properties;
    }

    /**
     * 启动时只打印一行状态，不打印任何配置值。
     */
    @PostConstruct
    public void logState() {
        if (!properties.isEnabled()) {
            log.info("支付宝支付：已关闭");
            return;
        }
        List<String> errors = check(properties);
        if (!errors.isEmpty()) {
            // 只写变量名，不写值
            throw new IllegalStateException("支付宝配置校验失败，请检查：" + String.join("、", errors));
        }
        if (properties.isSandbox() && !StringUtils.hasText(properties.getNotifyUrl())) {
            log.warn("支付宝通知地址未配置：沙箱允许为空，本地联调靠主动查单");
        }
        log.info("支付宝支付：已开启（{}）", properties.isSandbox() ? "沙箱" : "生产");
    }

    @Bean
    @ConditionalOnProperty(prefix = "alipay", name = "enabled", havingValue = "true")
    public AlipayClient alipayClient() {
        // 配置已在 logState() 中校验；这里再取一次，避免 bean 方法被单独调用时漏检
        List<String> errors = check(properties);
        if (!errors.isEmpty()) {
            throw new IllegalStateException("支付宝配置校验失败，请检查：" + String.join("、", errors));
        }
        // 关闭 SDK 自带日志，避免把请求参数写进日志
        AlipayLogger.setNeedEnableLogger(false);
        AlipayConfig config = new AlipayConfig();
        config.setServerUrl(properties.getGatewayUrl());
        config.setAppId(properties.getAppId());
        config.setPrivateKey(properties.getAppPrivateKey());
        config.setFormat("json");
        config.setCharset("UTF-8");
        config.setAlipayPublicKey(properties.getPublicKey());
        config.setSignType("RSA2");
        config.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
        config.setReadTimeout(READ_TIMEOUT_MILLIS);
        try {
            return new DefaultAlipayClient(config);
        } catch (Exception e) {
            // 构造阶段只可能因配置问题失败，异常信息不含私钥
            throw new IllegalStateException("支付宝客户端创建失败", e);
        }
    }

    /**
     * 配置校验。返回不满足项的变量名列表，空列表表示通过。
     */
    static List<String> check(AlipayProperties p) {
        List<String> errors = new ArrayList<>();
        if (!APP_ID_PATTERN.matcher(nullToEmpty(p.getAppId())).matches()) {
            errors.add("ALIPAY_APP_ID");
        }
        if (!SELLER_ID_PATTERN.matcher(nullToEmpty(p.getSellerId())).matches()) {
            errors.add("ALIPAY_SELLER_ID");
        }
        if (!isPrivateKeyValid(p.getAppPrivateKey())) {
            errors.add("ALIPAY_APP_PRIVATE_KEY");
        }
        if (parsePublicKey(p.getPublicKey()) == null) {
            errors.add("ALIPAY_PUBLIC_KEY");
        }
        String gateway = nullToEmpty(p.getGatewayUrl());
        if (!AlipayProperties.SANDBOX_GATEWAY.equals(gateway)
                && !AlipayProperties.PROD_GATEWAY.equals(gateway)) {
            errors.add("ALIPAY_GATEWAY_URL");
        }
        String notifyUrl = p.getNotifyUrl();
        if (!StringUtils.hasText(notifyUrl)) {
            // 沙箱允许为空（只告警）；生产必须配置
            if (!p.isSandbox()) {
                errors.add("ALIPAY_NOTIFY_URL");
            }
        } else if (!notifyUrl.startsWith("https://") || containsWhitespace(notifyUrl)) {
            errors.add("ALIPAY_NOTIFY_URL");
        }
        String returnUrl = nullToEmpty(p.getReturnUrl());
        if (!returnUrl.startsWith("http://") && !returnUrl.startsWith("https://")) {
            errors.add("ALIPAY_RETURN_URL");
        }
        return errors;
    }

    /**
     * 应用私钥：单行 Base64、PKCS#8、RSA 且不少于 2048 位。
     */
    static boolean isPrivateKeyValid(String encoded) {
        PrivateKey key = parsePrivateKey(encoded);
        return key instanceof RSAPrivateKey
                && ((RSAPrivateKey) key).getModulus().bitLength() >= MIN_RSA_BITS;
    }

    /**
     * 应用公钥 / 支付宝公钥：单行 Base64、X.509、RSA。
     */
    static PublicKey parsePublicKey(String encoded) {
        byte[] der = decodeBase64(encoded);
        if (der == null) {
            return null;
        }
        try {
            PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            return key instanceof RSAPublicKey ? key : null;
        } catch (Exception e) {
            return null;
        }
    }

    static PrivateKey parsePrivateKey(String encoded) {
        byte[] der = decodeBase64(encoded);
        if (der == null) {
            return null;
        }
        try {
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            return key instanceof RSAPrivateKey ? key : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 只接受单行 Base64：含 PEM 头尾、空白或非法字符都返回 null。
     */
    private static byte[] decodeBase64(String encoded) {
        if (!StringUtils.hasText(encoded)) {
            return null;
        }
        String value = encoded.trim();
        if (value.contains("-----") || containsWhitespace(value)) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean containsWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
