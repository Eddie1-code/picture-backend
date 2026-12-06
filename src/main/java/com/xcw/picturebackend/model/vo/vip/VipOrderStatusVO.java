package com.xcw.picturebackend.model.vo.vip;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 会员订单状态
 */
@Data
public class VipOrderStatusVO implements Serializable {

    /**
     * 0 待支付，1 已支付，2 已关闭
     */
    private Integer status;

    /**
     * 状态文本
     */
    private String statusText;

    /**
     * 套餐名
     */
    private String planName;

    /**
     * 金额，单位元，两位小数
     */
    private String totalYuan;

    /**
     * 会员到期时间：已支付取开通后的时间，否则取用户当前到期时间
     */
    private Date vipExpireTime;

    private static final long serialVersionUID = 1L;
}
