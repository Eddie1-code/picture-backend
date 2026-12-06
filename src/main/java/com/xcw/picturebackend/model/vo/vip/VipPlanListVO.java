package com.xcw.picturebackend.model.vo.vip;

import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 套餐列表与支付环境
 */
@Data
public class VipPlanListVO implements Serializable {

    /**
     * 是否已开启支付（ALIPAY_ENABLED）
     */
    private boolean payEnabled;

    /**
     * 是否沙箱环境
     */
    private boolean sandbox;

    /**
     * 当前访客可见的套餐
     */
    private List<VipPlanVO> plans = new ArrayList<>();

    private static final long serialVersionUID = 1L;
}
