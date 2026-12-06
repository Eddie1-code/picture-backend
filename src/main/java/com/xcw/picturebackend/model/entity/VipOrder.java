package com.xcw.picturebackend.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 会员订单
 */
@TableName(value = "vip_order")
@Data
public class VipOrder implements Serializable {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 商户订单号：VIP + 雪花 ID
     */
    private String outTradeNo;

    /**
     * 下单用户
     */
    private Long userId;

    /**
     * 套餐 ID（下单快照）
     */
    private String planId;

    /**
     * 套餐名（下单快照，同时用作 subject）
     */
    private String planName;

    /**
     * 套餐天数（快照）
     */
    private Integer durationDays;

    /**
     * 金额，单位分（快照）
     */
    private Long totalFen;

    /**
     * 1 电脑网站，2 手机网站
     */
    private Integer payScene;

    /**
     * 0 待支付，1 已支付，2 已关闭
     */
    private Integer status;

    /**
     * 支付截止时间 = 下单时间 + 15 分钟，同时作为 time_expire 传给支付宝
     */
    private Date expireTime;

    /**
     * 支付宝交易号
     */
    private String alipayTradeNo;

    /**
     * 支付宝交易状态
     */
    private String alipayTradeStatus;

    /**
     * 付款时间
     */
    private Date payTime;

    /**
     * 1 异步通知，2 主动查单，3 定时补偿
     */
    private Integer grantSource;

    /**
     * 开通前到期时间
     */
    private Date vipExpireBefore;

    /**
     * 开通后到期时间
     */
    private Date vipExpireAfter;

    private Date createTime;

    private Date updateTime;

    @TableLogic
    private Integer isDelete;

    private static final long serialVersionUID = 1L;
}
