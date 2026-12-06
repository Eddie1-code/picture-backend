package com.xcw.picturebackend.model.enums;

import lombok.Getter;

/**
 * 会员订单状态
 */
@Getter
public enum VipOrderStatusEnum {

    PENDING(0, "待支付"),
    PAID(1, "已支付"),
    CLOSED(2, "已关闭");

    private final int value;

    private final String text;

    VipOrderStatusEnum(int value, String text) {
        this.value = value;
        this.text = text;
    }
}
