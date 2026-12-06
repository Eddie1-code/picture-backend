package com.xcw.picturebackend.model.enums;

import lombok.Getter;

/**
 * 会员开通来源
 */
@Getter
public enum VipGrantSourceEnum {

    NOTIFY(1, "异步通知"),
    QUERY(2, "主动查单"),
    COMPENSATE(3, "定时补偿");

    private final int value;

    private final String text;

    VipGrantSourceEnum(int value, String text) {
        this.value = value;
        this.text = text;
    }
}
