package com.xcw.picturebackend.model.dto.vip;

import lombok.Data;

import java.io.Serializable;

/**
 * 创建会员订单请求
 */
@Data
public class VipOrderCreateRequest implements Serializable {

    /**
     * 套餐 ID
     */
    private String planId;

    /**
     * 支付场景：1 电脑网站，2 手机网站
     */
    private Integer payScene;

    private static final long serialVersionUID = 1L;
}
