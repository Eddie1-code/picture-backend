package com.xcw.picturebackend.controller;

import com.xcw.picturebackend.config.AlipayProperties;
import com.xcw.picturebackend.manager.pay.AlipayManager;
import com.xcw.picturebackend.model.enums.VipGrantSourceEnum;
import com.xcw.picturebackend.service.VipOrderService;
import com.xcw.picturebackend.utils.AlipayTimeUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/**
 * 支付宝异步通知。
 * <p>
 * 响应必须是纯文本 success / fail，不能经过全局异常处理返回 JSON。
 * 安全依赖验签 + app_id、seller_id、订单、金额四项校验，没有登录态。
 */
@Slf4j
@RestController
@RequestMapping("/pay/alipay")
public class AlipayNotifyController {

    static final String SUCCESS = "success";

    static final String FAIL = "fail";

    @Resource
    private AlipayProperties alipayProperties;

    @Resource
    private AlipayManager alipayManager;

    @Resource
    private VipOrderService vipOrderService;

    @PostMapping(value = "/notify", produces = MediaType.TEXT_PLAIN_VALUE)
    public String notify(HttpServletRequest request) {
        try {
            return handleNotify(request);
        } catch (Exception e) {
            // 任何异常都只返回 fail，让支付宝重试；不把异常抛给全局处理器
            log.warn("支付宝异步通知处理异常 error={}", e.getClass().getSimpleName());
            return FAIL;
        }
    }

    private String handleNotify(HttpServletRequest request) {
        if (!alipayProperties.isEnabled()) {
            log.warn("支付宝异步通知被拒绝：支付开关未开启");
            return FAIL;
        }
        Map<String, String> params = extractParameters(request);
        // 只记允许的字段，不整体打印参数（含 buyer_logon_id 等个人信息）
        String outTradeNo = params.get("out_trade_no");
        String tradeNo = params.get("trade_no");
        String tradeStatus = params.get("trade_status");
        String totalAmount = params.get("total_amount");
        String notifyId = params.get("notify_id");

        if (!alipayManager.verifyNotify(params)) {
            log.warn("支付宝异步通知验签失败 outTradeNo={}, tradeNo={}, notifyId={}",
                    outTradeNo, tradeNo, notifyId);
            return FAIL;
        }
        if (!equalsOrNull(alipayProperties.getAppId(), params.get("app_id"))) {
            log.warn("支付宝异步通知 app_id 不匹配 outTradeNo={}, notifyId={}", outTradeNo, notifyId);
            return FAIL;
        }
        if (!equalsOrNull(alipayProperties.getSellerId(), params.get("seller_id"))) {
            log.warn("支付宝异步通知 seller_id 不匹配 outTradeNo={}, notifyId={}", outTradeNo, notifyId);
            return FAIL;
        }
        if (!vipOrderService.matchesOrderAmount(outTradeNo, totalAmount)) {
            log.warn("支付宝异步通知订单不存在或金额不一致 outTradeNo={}, totalAmount={}, notifyId={}",
                    outTradeNo, totalAmount, notifyId);
            return FAIL;
        }

        if (!AlipayManager.TRADE_STATUS_SUCCESS.equals(tradeStatus)
                && !AlipayManager.TRADE_STATUS_FINISHED.equals(tradeStatus)) {
            // 非成功状态只记录，不开通
            log.info("支付宝异步通知非成功状态 outTradeNo={}, tradeNo={}, tradeStatus={}, notifyId={}",
                    outTradeNo, tradeNo, tradeStatus, notifyId);
            return SUCCESS;
        }

        boolean confirmed = vipOrderService.confirmPaid(
                outTradeNo,
                tradeNo,
                tradeStatus,
                totalAmount,
                AlipayTimeUtils.parse(params.get("gmt_payment")),
                VipGrantSourceEnum.NOTIFY,
                new Date());
        if (!confirmed) {
            log.warn("支付宝异步通知开通失败 outTradeNo={}, tradeNo={}, notifyId={}",
                    outTradeNo, tradeNo, notifyId);
            return FAIL;
        }
        log.info("支付宝异步通知开通成功 outTradeNo={}, tradeNo={}, tradeStatus={}, notifyId={}",
                outTradeNo, tradeNo, tradeStatus, notifyId);
        return SUCCESS;
    }

    /**
     * 表单参数转 Map；同名多值用逗号拼接（官方示例的组装方式）。
     */
    private Map<String, String> extractParameters(HttpServletRequest request) {
        Map<String, String> params = new HashMap<>();
        for (Map.Entry<String, String[]> entry : request.getParameterMap().entrySet()) {
            String[] values = entry.getValue();
            if (values == null || values.length == 0) {
                continue;
            }
            params.put(entry.getKey(), values.length == 1 ? values[0] : String.join(",", values));
        }
        return params;
    }

    private static boolean equalsOrNull(String expected, String actual) {
        return expected != null && expected.equals(actual);
    }
}
