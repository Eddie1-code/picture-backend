package com.xcw.picturebackend.service;

import com.xcw.picturebackend.model.dto.vip.VipOrderCreateRequest;
import com.xcw.picturebackend.model.entity.User;
import com.xcw.picturebackend.model.enums.VipGrantSourceEnum;
import com.xcw.picturebackend.model.vo.vip.VipOrderCreateResult;
import com.xcw.picturebackend.model.vo.vip.VipOrderStatusVO;

import java.util.Date;

/**
 * 会员订单服务
 */
public interface VipOrderService {

    /**
     * 支付截止时间：下单后 15 分钟；下单时间用 expireTime - 该值推算
     */
    long PAY_EXPIRE_MILLIS = 15L * 60 * 1000;

    /**
     * 创建订单并生成支付表单。
     */
    VipOrderCreateResult createOrder(User loginUser, VipOrderCreateRequest request);

    /**
     * 查询订单状态；订单待支付时经节流后主动查单，确认已付就开通。
     * 只能查自己的订单，别人的订单按不存在处理。
     */
    VipOrderStatusVO getOrderStatus(Long userId, String outTradeNo);

    /**
     * 幂等开通：回调、查单、补偿三条路径共用。
     * <p>
     * 条件更新命中才开通；重复确认直接按成功返回，不重复开通。
     * 金额不一致、订单不存在、非成功状态都返回 false。
     *
     * @param outTradeNo     商户订单号
     * @param alipayTradeNo  支付宝交易号
     * @param tradeStatus    支付宝交易状态
     * @param totalAmount    支付宝返回的金额（元，字符串）
     * @param payTime        付款时间
     * @param grantSource    开通来源
     * @param now            当前时间
     * @return 是否按成功处理
     */
    boolean confirmPaid(String outTradeNo,
                        String alipayTradeNo,
                        String tradeStatus,
                        String totalAmount,
                        Date payTime,
                        VipGrantSourceEnum grantSource,
                        Date now);

    /**
     * 回调前置校验：订单存在且金额一致。金额按数值比较，"9.9" 等于 "9.90"。
     */
    boolean matchesOrderAmount(String outTradeNo, String totalAmount);

    /**
     * 补偿一轮：每轮最多 50 单，按截止时间升序。
     * 下单超过 1 分钟的待支付订单查单，已付就开通；过了截止时间 1 分钟仍待付的，
     * 按查单结果远程关单或本地关闭。
     *
     * @param now 当前时间
     * @return 本轮处理（开通或关闭）的订单数
     */
    int compensatePendingOrders(Date now);
}
