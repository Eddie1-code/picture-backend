package com.xcw.picturebackend.manager.pay;

import com.alipay.api.AlipayApiException;
import com.alipay.api.AlipayClient;
import com.alipay.api.domain.AlipayTradeCloseModel;
import com.alipay.api.domain.AlipayTradePagePayModel;
import com.alipay.api.domain.AlipayTradeQueryModel;
import com.alipay.api.internal.util.AlipaySignature;
import com.alipay.api.request.AlipayTradeCloseRequest;
import com.alipay.api.request.AlipayTradePagePayRequest;
import com.alipay.api.request.AlipayTradeQueryRequest;
import com.alipay.api.response.AlipayTradeCloseResponse;
import com.alipay.api.response.AlipayTradePagePayResponse;
import com.alipay.api.response.AlipayTradeQueryResponse;
import com.xcw.picturebackend.config.AlipayProperties;
import com.xcw.picturebackend.exception.BusinessException;
import com.xcw.picturebackend.exception.ErrorCode;
import com.xcw.picturebackend.utils.AlipayTimeUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 支付宝收单能力封装：下单、查单、关单、验签。
 * <p>
 * SDK 只在这里调用，对外只返回内部数据对象；日志只记订单号和错误码，不打印请求参数。
 */
@Slf4j
@Component
public class AlipayManager {

    public static final String PRODUCT_CODE_PAGE = "FAST_INSTANT_TRADE_PAY";

    public static final String TRADE_STATUS_SUCCESS = "TRADE_SUCCESS";

    public static final String TRADE_STATUS_FINISHED = "TRADE_FINISHED";

    public static final String TRADE_STATUS_WAIT_PAY = "WAIT_BUYER_PAY";

    public static final String TRADE_STATUS_CLOSED = "TRADE_CLOSED";

    private static final String SUB_CODE_TRADE_NOT_EXIST = "ACQ.TRADE_NOT_EXIST";

    private final AlipayProperties properties;

    private final AlipayClient alipayClient;

    public AlipayManager(AlipayProperties properties, Optional<AlipayClient> alipayClient) {
        this.properties = properties;
        this.alipayClient = alipayClient.orElse(null);
    }

    /**
     * 电脑网站支付：只传必传参数，生成收银台 HTML 表单。
     *
     * @param outTradeNo  商户订单号
     * @param totalAmount 金额（元，两位小数）
     * @param subject     订单标题（套餐名）
     * @param expireTime  支付截止时间
     * @return 支付宝收银台 HTML 表单
     */
    public String pagePay(String outTradeNo, String totalAmount, String subject, Date expireTime)
            throws AlipayApiException {
        AlipayClient client = requireClient();
        AlipayTradePagePayRequest request = new AlipayTradePagePayRequest();
        AlipayTradePagePayModel model = new AlipayTradePagePayModel();
        model.setOutTradeNo(outTradeNo);
        model.setTotalAmount(totalAmount);
        model.setSubject(subject);
        model.setProductCode(PRODUCT_CODE_PAGE);
        model.setTimeExpire(AlipayTimeUtils.format(expireTime));
        request.setBizModel(model);
        request.setReturnUrl(properties.getReturnUrl());
        if (StringUtils.hasText(properties.getNotifyUrl())) {
            request.setNotifyUrl(properties.getNotifyUrl());
        }

        AlipayTradePagePayResponse response = client.pageExecute(request, "POST");
        if (!response.isSuccess()) {
            // 只记错误码，不记请求参数
            log.warn("alipay.trade.page.pay 失败 outTradeNo={}, subCode={}, subMsg={}",
                    outTradeNo, response.getSubCode(), response.getSubMsg());
            throw new AlipayApiException("page.pay 调用失败: " + response.getSubCode());
        }
        return response.getBody();
    }

    /**
     * 主动查单。网络错误和其他错误码统一映射为 UNKNOWN，由调用方决定是否重试。
     */
    public AlipayTradeResult query(String outTradeNo) {
        AlipayClient client = requireClient();
        AlipayTradeQueryRequest request = new AlipayTradeQueryRequest();
        AlipayTradeQueryModel model = new AlipayTradeQueryModel();
        model.setOutTradeNo(outTradeNo);
        request.setBizModel(model);

        AlipayTradeQueryResponse response;
        try {
            response = client.execute(request);
        } catch (Exception e) {
            log.warn("alipay.trade.query 调用异常 outTradeNo={}, error={}", outTradeNo, e.getClass().getSimpleName());
            return AlipayTradeResult.unknown();
        }

        if (response.isSuccess()) {
            String tradeStatus = response.getTradeStatus();
            if (TRADE_STATUS_SUCCESS.equals(tradeStatus) || TRADE_STATUS_FINISHED.equals(tradeStatus)) {
                return AlipayTradeResult.paid(
                        response.getTradeNo(), tradeStatus, response.getTotalAmount(), response.getSendPayDate());
            }
            if (TRADE_STATUS_WAIT_PAY.equals(tradeStatus)) {
                return AlipayTradeResult.waitPay(response.getTradeNo(), tradeStatus);
            }
            if (TRADE_STATUS_CLOSED.equals(tradeStatus)) {
                return AlipayTradeResult.closed(response.getTradeNo(), tradeStatus);
            }
            log.warn("alipay.trade.query 返回未知交易状态 outTradeNo={}, tradeStatus={}", outTradeNo, tradeStatus);
            return AlipayTradeResult.unknown();
        }
        if (SUB_CODE_TRADE_NOT_EXIST.equals(response.getSubCode())) {
            return AlipayTradeResult.notExist();
        }
        log.warn("alipay.trade.query 失败 outTradeNo={}, subCode={}, subMsg={}",
                outTradeNo, response.getSubCode(), response.getSubMsg());
        return AlipayTradeResult.unknown();
    }

    /**
     * 关闭交易。交易不存在表示支付宝侧没有可关闭的单，不算失败。
     */
    public AlipayCloseResult close(String outTradeNo) {
        AlipayClient client = requireClient();
        AlipayTradeCloseRequest request = new AlipayTradeCloseRequest();
        AlipayTradeCloseModel model = new AlipayTradeCloseModel();
        model.setOutTradeNo(outTradeNo);
        request.setBizModel(model);

        AlipayTradeCloseResponse response;
        try {
            response = client.execute(request);
        } catch (Exception e) {
            log.warn("alipay.trade.close 调用异常 outTradeNo={}, error={}", outTradeNo, e.getClass().getSimpleName());
            return AlipayCloseResult.FAILED;
        }
        if (response.isSuccess()) {
            return AlipayCloseResult.CLOSED;
        }
        if (SUB_CODE_TRADE_NOT_EXIST.equals(response.getSubCode())) {
            return AlipayCloseResult.NOT_EXIST;
        }
        log.warn("alipay.trade.close 失败 outTradeNo={}, subCode={}, subMsg={}",
                outTradeNo, response.getSubCode(), response.getSubMsg());
        return AlipayCloseResult.FAILED;
    }

    /**
     * 异步通知验签：用支付宝公钥按 RSA2 校验。
     * 传入参数 Map 的副本，避免 SDK 修改原参数。
     */
    public boolean verifyNotify(Map<String, String> params) {
        if (!properties.isEnabled() || params == null || params.isEmpty()
                || !StringUtils.hasText(properties.getPublicKey())) {
            return false;
        }
        try {
            return AlipaySignature.rsaCheckV1(
                    new HashMap<>(params), properties.getPublicKey(), "UTF-8", "RSA2");
        } catch (Exception e) {
            log.warn("异步通知验签异常 error={}", e.getClass().getSimpleName());
            return false;
        }
    }

    private AlipayClient requireClient() {
        if (!properties.isEnabled() || alipayClient == null) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "支付暂未开启");
        }
        return alipayClient;
    }
}
