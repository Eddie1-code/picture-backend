package com.xcw.picturebackend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 支付宝配置（alipay.*）。
 * <p>
 * 取值来自环境变量或 picture-backend/.env.alipay（见 application.yml 的 spring.config.import）。
 * 密钥只应存在于环境变量或该忽略文件里，不要写进 application.yml。
 * <p>
 * 注意：本类刻意不使用 Lombok 的 {@code @Data}，避免自动生成的 toString 带出私钥。
 */
@Component
@ConfigurationProperties(prefix = "alipay")
public class AlipayProperties {

    public static final String SANDBOX_GATEWAY = "https://openapi-sandbox.dl.alipaydev.com/gateway.do";

    public static final String PROD_GATEWAY = "https://openapi.alipay.com/gateway.do";

    /**
     * 总开关，默认关闭；打开后启动时做配置自检，缺项直接启动失败
     */
    private Boolean enabled = Boolean.FALSE;

    /**
     * 网关，默认沙箱
     */
    private String gatewayUrl = SANDBOX_GATEWAY;

    /**
     * 应用 ID（16 位数字）
     */
    private String appId;

    /**
     * 商户 PID（2088 开头，16 位）
     */
    private String sellerId;

    /**
     * 应用私钥（PKCS#8，单行 Base64，不含 PEM 头尾）
     */
    private String appPrivateKey;

    /**
     * 支付宝公钥（X.509，单行 Base64，不含 PEM 头尾）
     */
    private String publicKey;

    /**
     * 应用公钥，只用于自检时验证与应用私钥是否成对
     */
    private String appPublicKey;

    /**
     * 异步通知地址；本地为空，沙箱允许为空
     */
    private String notifyUrl;

    /**
     * 同步回跳地址
     */
    private String returnUrl;

    /**
     * 沙箱商家账号登录名，仅作自检登记
     */
    private String sandboxSellerAccount;

    /**
     * 沙箱买家账号登录名，仅作自检登记
     */
    private String sandboxBuyerAccount;

    public boolean isEnabled() {
        return Boolean.TRUE.equals(enabled);
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isSandbox() {
        return SANDBOX_GATEWAY.equals(gatewayUrl);
    }

    public String getGatewayUrl() {
        return gatewayUrl;
    }

    public void setGatewayUrl(String gatewayUrl) {
        this.gatewayUrl = StringUtils.hasText(gatewayUrl) ? gatewayUrl.trim() : SANDBOX_GATEWAY;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = trimOrNull(appId);
    }

    public String getSellerId() {
        return sellerId;
    }

    public void setSellerId(String sellerId) {
        this.sellerId = trimOrNull(sellerId);
    }

    public String getAppPrivateKey() {
        return appPrivateKey;
    }

    public void setAppPrivateKey(String appPrivateKey) {
        this.appPrivateKey = trimOrNull(appPrivateKey);
    }

    public String getPublicKey() {
        return publicKey;
    }

    public void setPublicKey(String publicKey) {
        this.publicKey = trimOrNull(publicKey);
    }

    public String getAppPublicKey() {
        return appPublicKey;
    }

    public void setAppPublicKey(String appPublicKey) {
        this.appPublicKey = trimOrNull(appPublicKey);
    }

    public String getNotifyUrl() {
        return notifyUrl;
    }

    public void setNotifyUrl(String notifyUrl) {
        this.notifyUrl = trimOrNull(notifyUrl);
    }

    public String getReturnUrl() {
        return returnUrl;
    }

    public void setReturnUrl(String returnUrl) {
        this.returnUrl = trimOrNull(returnUrl);
    }

    public String getSandboxSellerAccount() {
        return sandboxSellerAccount;
    }

    public void setSandboxSellerAccount(String sandboxSellerAccount) {
        this.sandboxSellerAccount = trimOrNull(sandboxSellerAccount);
    }

    public String getSandboxBuyerAccount() {
        return sandboxBuyerAccount;
    }

    public void setSandboxBuyerAccount(String sandboxBuyerAccount) {
        this.sandboxBuyerAccount = trimOrNull(sandboxBuyerAccount);
    }

    /**
     * 脱敏输出：只暴露开关和沙箱/生产，不含任何密钥、APPID 或账号
     */
    @Override
    public String toString() {
        return "AlipayProperties{enabled=" + isEnabled() + ", sandbox=" + isSandbox() + "}";
    }

    private static String trimOrNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
