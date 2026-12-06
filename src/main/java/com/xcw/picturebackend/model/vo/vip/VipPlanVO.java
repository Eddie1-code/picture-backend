package com.xcw.picturebackend.model.vo.vip;

import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 会员套餐展示对象
 */
@Data
public class VipPlanVO implements Serializable {

    /**
     * 套餐 ID
     */
    private String id;

    /**
     * 套餐名称
     */
    private String name;

    /**
     * 价格，单位元，固定两位小数（如 "9.90"）
     */
    private String price;

    /**
     * 套餐天数
     */
    private Integer durationDays;

    /**
     * 权益文案
     */
    private List<String> benefits = new ArrayList<>();

    private static final long serialVersionUID = 1L;
}
