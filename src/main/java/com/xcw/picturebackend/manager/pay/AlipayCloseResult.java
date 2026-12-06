package com.xcw.picturebackend.manager.pay;

/**
 * 支付宝关单结果
 */
public enum AlipayCloseResult {

    /** 关单成功，或交易已经关闭 */
    CLOSED,

    /** 交易不存在：用户还没在收银台创建交易，支付宝侧没有可关闭的单 */
    NOT_EXIST,

    /** 关单失败，保持待支付，下一轮重试 */
    FAILED
}
