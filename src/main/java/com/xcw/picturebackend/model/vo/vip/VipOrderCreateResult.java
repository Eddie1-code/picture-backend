package com.xcw.picturebackend.model.vo.vip;

import lombok.Data;

import java.io.Serializable;

/**
 * 创建会员订单结果
 */
@Data
public class VipOrderCreateResult implements Serializable {

    /**
     * 商户订单号
     */
    private String outTradeNo;

    /**
     * 支付宝收银台 HTML 表单；alreadyPaid=true 时为空
     */
    private String payForm;

    /**
     * 已存在已支付的旧单时为 true，前端直接进结果页
     */
    private boolean alreadyPaid;

    private static final long serialVersionUID = 1L;
}
