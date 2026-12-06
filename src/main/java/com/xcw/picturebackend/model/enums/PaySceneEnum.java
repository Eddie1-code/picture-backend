package com.xcw.picturebackend.model.enums;

import lombok.Getter;

/**
 * 支付场景
 */
@Getter
public enum PaySceneEnum {

    PC(1, "电脑网站支付"),
    WAP(2, "手机网站支付");

    private final int value;

    private final String text;

    PaySceneEnum(int value, String text) {
        this.value = value;
        this.text = text;
    }

    public static PaySceneEnum getEnumByValue(Integer value) {
        if (value == null) {
            return null;
        }
        for (PaySceneEnum scene : values()) {
            if (scene.value == value) {
                return scene;
            }
        }
        return null;
    }
}
