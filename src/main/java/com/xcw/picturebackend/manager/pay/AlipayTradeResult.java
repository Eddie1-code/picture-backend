package com.xcw.picturebackend.manager.pay;

import lombok.Getter;

import java.util.Date;

/**
 * 支付宝查单结果的内部映射：SDK 类型只出现在 AlipayManager 里。
 */
@Getter
public final class AlipayTradeResult {

    public enum Kind {
        /** 支付成功（TRADE_SUCCESS / TRADE_FINISHED） */
        PAID,
        /** 等待买家付款（WAIT_BUYER_PAY） */
        WAIT_PAY,
        /** 交易已关闭（TRADE_CLOSED） */
        CLOSED,
        /** 交易不存在（ACQ.TRADE_NOT_EXIST），表示还没在收银台创建 */
        NOT_EXIST,
        /** 网络错误或其他错误码，订单不改 */
        UNKNOWN
    }

    private final Kind kind;

    private final String tradeNo;

    private final String tradeStatus;

    /**
     * 支付宝返回的订单金额（元，字符串）
     */
    private final String totalAmount;

    private final Date payTime;

    private AlipayTradeResult(Kind kind, String tradeNo, String tradeStatus, String totalAmount, Date payTime) {
        this.kind = kind;
        this.tradeNo = tradeNo;
        this.tradeStatus = tradeStatus;
        this.totalAmount = totalAmount;
        this.payTime = payTime;
    }

    public static AlipayTradeResult paid(String tradeNo, String tradeStatus, String totalAmount, Date payTime) {
        return new AlipayTradeResult(Kind.PAID, tradeNo, tradeStatus, totalAmount, payTime);
    }

    public static AlipayTradeResult waitPay(String tradeNo, String tradeStatus) {
        return new AlipayTradeResult(Kind.WAIT_PAY, tradeNo, tradeStatus, null, null);
    }

    public static AlipayTradeResult closed(String tradeNo, String tradeStatus) {
        return new AlipayTradeResult(Kind.CLOSED, tradeNo, tradeStatus, null, null);
    }

    public static AlipayTradeResult notExist() {
        return new AlipayTradeResult(Kind.NOT_EXIST, null, null, null, null);
    }

    public static AlipayTradeResult unknown() {
        return new AlipayTradeResult(Kind.UNKNOWN, null, null, null, null);
    }
}
