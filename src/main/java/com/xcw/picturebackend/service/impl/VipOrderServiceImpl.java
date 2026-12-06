package com.xcw.picturebackend.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.xcw.picturebackend.config.AlipayProperties;
import com.xcw.picturebackend.config.VipPlanProperties;
import com.xcw.picturebackend.exception.BusinessException;
import com.xcw.picturebackend.exception.ErrorCode;
import com.xcw.picturebackend.exception.ThrowUtils;
import com.xcw.picturebackend.manager.RateLimitManager;
import com.xcw.picturebackend.manager.pay.AlipayCloseResult;
import com.xcw.picturebackend.manager.pay.AlipayManager;
import com.xcw.picturebackend.manager.pay.AlipayTradeResult;
import com.xcw.picturebackend.manager.social.RedisLockUtil;
import com.xcw.picturebackend.mapper.UserMapper;
import com.xcw.picturebackend.mapper.VipOrderMapper;
import com.xcw.picturebackend.model.dto.vip.VipOrderCreateRequest;
import com.xcw.picturebackend.model.entity.User;
import com.xcw.picturebackend.model.entity.VipOrder;
import com.xcw.picturebackend.model.enums.PaySceneEnum;
import com.xcw.picturebackend.model.enums.UserRoleEnum;
import com.xcw.picturebackend.model.enums.VipGrantSourceEnum;
import com.xcw.picturebackend.model.enums.VipOrderStatusEnum;
import com.xcw.picturebackend.model.vo.vip.VipOrderCreateResult;
import com.xcw.picturebackend.model.vo.vip.VipOrderStatusVO;
import com.xcw.picturebackend.service.VipGrantResult;
import com.xcw.picturebackend.service.VipMembershipService;
import com.xcw.picturebackend.service.VipOrderService;
import com.xcw.picturebackend.utils.MoneyUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import javax.annotation.Resource;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 会员订单服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VipOrderServiceImpl implements VipOrderService {

    /**
     * 支付截止时间：下单后 15 分钟
     */
    static final long PAY_EXPIRE_MILLIS = VipOrderService.PAY_EXPIRE_MILLIS;

    private static final String CREATE_RATE_LIMIT_PREFIX = "vip:order:create:rate:";

    private static final String CREATE_LOCK_PREFIX = "vip:order:create:lock:";

    private static final int CREATE_LIMIT_PER_MINUTE = 10;

    private static final long CREATE_LOCK_SECONDS = 10L;

    private static final String QUERY_THROTTLE_PREFIX = "vip:order:query:throttle:";

    private static final long QUERY_THROTTLE_SECONDS = 3L;

    private final VipPlanProperties vipPlanProperties;

    private final VipOrderMapper vipOrderMapper;

    private final UserMapper userMapper;

    private final AlipayManager alipayManager;

    private final AlipayProperties alipayProperties;

    private final RateLimitManager rateLimitManager;

    private final RedisLockUtil redisLockUtil;

    private final VipMembershipService vipMembershipService;

    /**
     * 自代理：getOrderStatus 内部调用 confirmPaid 时仍能走 @Transactional。
     */
    @Lazy
    @Resource
    private VipOrderService self;

    @Override
    public VipOrderCreateResult createOrder(User loginUser, VipOrderCreateRequest request) {
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NOT_LOGIN_ERROR);
        ThrowUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        PaySceneEnum payScene = PaySceneEnum.getEnumByValue(request.getPayScene());
        ThrowUtils.throwIf(payScene == null, ErrorCode.PARAMS_ERROR, "支付场景不正确");

        VipPlanProperties.Plan plan = vipPlanProperties.findById(request.getPlanId());
        ThrowUtils.throwIf(plan == null, ErrorCode.PARAMS_ERROR, "套餐不存在或已下线");
        boolean admin = isAdmin(loginUser);
        ThrowUtils.throwIf(plan.isAdminOnly() && !admin, ErrorCode.FORBIDDEN_ERROR, "无权购买该套餐");
        ThrowUtils.throwIf(!alipayProperties.isEnabled(), ErrorCode.OPERATION_ERROR, "支付暂未开启");

        Long userId = loginUser.getId();
        ThrowUtils.throwIf(!rateLimitManager.checkRateLimit(
                        userId, CREATE_RATE_LIMIT_PREFIX, CREATE_LIMIT_PER_MINUTE, 60),
                ErrorCode.TOO_MANY_REQUEST, "操作过于频繁，请稍后再试");

        String lockKey = CREATE_LOCK_PREFIX + userId;
        String lockToken = redisLockUtil.tryLock(lockKey, CREATE_LOCK_SECONDS, TimeUnit.SECONDS);
        ThrowUtils.throwIf(lockToken == null, ErrorCode.TOO_MANY_REQUEST, "操作过于频繁，请稍后再试");
        try {
            return doCreateOrder(loginUser, plan, payScene);
        } finally {
            redisLockUtil.unlock(lockKey, lockToken);
        }
    }

    private VipOrderCreateResult doCreateOrder(User loginUser,
                                               VipPlanProperties.Plan plan,
                                               PaySceneEnum payScene) {
        long orderId = IdWorker.getId();
        String outTradeNo = "VIP" + orderId;
        long totalFen = MoneyUtils.yuanToFen(plan.getPrice());
        Date now = new Date();
        Date expireTime = new Date(now.getTime() + PAY_EXPIRE_MILLIS);

        // 先处理旧单：已付就直接开通并返回；等待付款的先远程关单；查不清就拒绝，防止重复付款
        VipOrderCreateResult alreadyPaid = handleOldPendingOrders(loginUser.getId(), now);
        if (alreadyPaid != null) {
            return alreadyPaid;
        }

        VipOrder order = new VipOrder();
        order.setId(orderId);
        order.setOutTradeNo(outTradeNo);
        order.setUserId(loginUser.getId());
        order.setPlanId(plan.getId());
        order.setPlanName(plan.getName());
        order.setDurationDays(plan.getDurationDays());
        order.setTotalFen(totalFen);
        order.setPayScene(payScene.getValue());
        order.setStatus(VipOrderStatusEnum.PENDING.getValue());
        order.setExpireTime(expireTime);
        vipOrderMapper.insert(order);

        String payForm;
        try {
            payForm = alipayManager.pagePay(
                    outTradeNo, MoneyUtils.fenToYuan(totalFen), plan.getName(), expireTime);
        } catch (Exception e) {
            // 表单生成失败：条件关闭订单，避免留下可用不了的待支付单
            int closed = closeLocally(orderId);
            log.warn("生成支付表单失败 outTradeNo={}, error={}, closedRows={}",
                    outTradeNo, e.getClass().getSimpleName(), closed);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "支付表单生成失败，请稍后重试");
        }

        VipOrderCreateResult result = new VipOrderCreateResult();
        result.setOutTradeNo(outTradeNo);
        result.setPayForm(payForm);
        result.setAlreadyPaid(false);
        return result;
    }

    /**
     * 下单前处理未过截止时间的旧单。
     * <ul>
     *     <li>已付：直接开通并返回 alreadyPaid，不新建订单；</li>
     *     <li>等待付款：先远程关单，成功后本地关闭；关单失败则拒绝本次下单；</li>
     *     <li>交易不存在：支付宝侧无法关单，旧单保留，由补偿任务跟踪；照常建新单；</li>
     *     <li>查单出错：拒绝本次下单，提示稍后再试。</li>
     * </ul>
     *
     * @return 旧单已支付时返回结果；否则返回 null，继续创建新订单
     */
    private VipOrderCreateResult handleOldPendingOrders(Long userId, Date now) {
        QueryWrapper<VipOrder> query = new QueryWrapper<>();
        query.eq("userId", userId)
                .eq("status", VipOrderStatusEnum.PENDING.getValue())
                .gt("expireTime", now)
                .orderByAsc("expireTime");
        List<VipOrder> oldOrders = vipOrderMapper.selectList(query);
        if (oldOrders == null || oldOrders.isEmpty()) {
            return null;
        }
        for (VipOrder old : oldOrders) {
            AlipayTradeResult result = alipayManager.query(old.getOutTradeNo());
            switch (result.getKind()) {
                case PAID:
                    boolean confirmed = self.confirmPaid(
                            old.getOutTradeNo(),
                            result.getTradeNo(),
                            result.getTradeStatus(),
                            result.getTotalAmount(),
                            result.getPayTime(),
                            VipGrantSourceEnum.QUERY,
                            now);
                    if (!confirmed) {
                        throw new BusinessException(ErrorCode.OPERATION_ERROR, "旧订单状态确认失败，请稍后再试");
                    }
                    VipOrderCreateResult paid = new VipOrderCreateResult();
                    paid.setOutTradeNo(old.getOutTradeNo());
                    paid.setAlreadyPaid(true);
                    return paid;
                case WAIT_PAY:
                    AlipayCloseResult closeResult = alipayManager.close(old.getOutTradeNo());
                    if (closeResult == AlipayCloseResult.FAILED) {
                        throw new BusinessException(ErrorCode.OPERATION_ERROR, "存在未完成支付的订单，请稍后再试");
                    }
                    closeLocally(old.getId());
                    break;
                case CLOSED:
                    closeLocally(old.getId());
                    break;
                case NOT_EXIST:
                    // 用户没在收银台创建交易，支付宝侧无可关闭的单；旧单保留，由补偿任务跟踪到截止
                    break;
                default:
                    throw new BusinessException(ErrorCode.OPERATION_ERROR, "旧订单状态查询失败，请稍后再试");
            }
        }
        return null;
    }

    @Override
    public int compensatePendingOrders(Date now) {
        Date nowValue = now == null ? new Date() : now;
        QueryWrapper<VipOrder> query = new QueryWrapper<>();
        query.eq("status", VipOrderStatusEnum.PENDING.getValue())
                .orderByAsc("expireTime")
                .last("LIMIT 50");
        List<VipOrder> pendingOrders = vipOrderMapper.selectList(query);
        if (pendingOrders == null || pendingOrders.isEmpty()) {
            return 0;
        }

        int processed = 0;
        for (VipOrder order : pendingOrders) {
            // 下单时间用 expireTime - 15 分钟推算，不依赖 createTime
            long createTime = order.getExpireTime().getTime() - PAY_EXPIRE_MILLIS;
            if (nowValue.getTime() - createTime < 60_000L) {
                continue;
            }
            AlipayTradeResult result = alipayManager.query(order.getOutTradeNo());
            if (result.getKind() == AlipayTradeResult.Kind.PAID) {
                if (self.confirmPaid(
                        order.getOutTradeNo(),
                        result.getTradeNo(),
                        result.getTradeStatus(),
                        result.getTotalAmount(),
                        result.getPayTime(),
                        VipGrantSourceEnum.COMPENSATE,
                        nowValue)) {
                    processed++;
                }
                continue;
            }

            long closeDeadline = order.getExpireTime().getTime() + 60_000L;
            if (nowValue.getTime() < closeDeadline) {
                // 未到"截止后 1 分钟"，只查单，不关单
                continue;
            }
            if (result.getKind() == AlipayTradeResult.Kind.WAIT_PAY) {
                AlipayCloseResult closeResult = alipayManager.close(order.getOutTradeNo());
                if (closeResult != AlipayCloseResult.FAILED && closeLocally(order.getId()) > 0) {
                    processed++;
                }
            } else if (result.getKind() == AlipayTradeResult.Kind.CLOSED
                    || result.getKind() == AlipayTradeResult.Kind.NOT_EXIST) {
                if (closeLocally(order.getId()) > 0) {
                    processed++;
                }
            }
            // UNKNOWN：保持待支付，下一轮重试
        }
        return processed;
    }

    @Override
    public VipOrderStatusVO getOrderStatus(Long userId, String outTradeNo) {
        ThrowUtils.throwIf(userId == null, ErrorCode.NOT_LOGIN_ERROR);
        ThrowUtils.throwIf(!StringUtils.hasText(outTradeNo), ErrorCode.PARAMS_ERROR, "订单号不能为空");
        VipOrder order = getOwnedOrder(userId, outTradeNo);

        // 待支付订单：节流后主动查单，确认已付就开通
        if (isStatus(order, VipOrderStatusEnum.PENDING)) {
            syncPendingOrder(order);
            VipOrder latest = vipOrderMapper.selectById(order.getId());
            if (latest != null) {
                order = latest;
            }
        }

        VipOrderStatusVO vo = new VipOrderStatusVO();
        vo.setStatus(order.getStatus());
        vo.setStatusText(statusText(order.getStatus()));
        vo.setPlanName(order.getPlanName());
        vo.setTotalYuan(MoneyUtils.fenToYuan(order.getTotalFen()));
        Date vipExpireTime = order.getVipExpireAfter();
        if (vipExpireTime == null) {
            User user = userMapper.selectById(userId);
            vipExpireTime = user == null ? null : user.getVipExpireTime();
        }
        vo.setVipExpireTime(vipExpireTime);
        return vo;
    }

    /**
     * 待支付订单经 3 秒节流后查单；确认已付就按"主动查单"开通。
     * 查单或开通失败不影响本次状态查询，下一轮再试。
     */
    private void syncPendingOrder(VipOrder order) {
        if (!alipayProperties.isEnabled()) {
            return;
        }
        String throttleKey = QUERY_THROTTLE_PREFIX + order.getOutTradeNo();
        if (!redisLockUtil.tryIdempotent(throttleKey, QUERY_THROTTLE_SECONDS, TimeUnit.SECONDS)) {
            return;
        }
        AlipayTradeResult result = alipayManager.query(order.getOutTradeNo());
        if (result.getKind() != AlipayTradeResult.Kind.PAID) {
            return;
        }
        try {
            self.confirmPaid(
                    order.getOutTradeNo(),
                    result.getTradeNo(),
                    result.getTradeStatus(),
                    result.getTotalAmount(),
                    result.getPayTime(),
                    VipGrantSourceEnum.QUERY,
                    new Date());
        } catch (Exception e) {
            log.warn("主动查单确认失败 outTradeNo={}, error={}",
                    order.getOutTradeNo(), e.getClass().getSimpleName());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean confirmPaid(String outTradeNo,
                               String alipayTradeNo,
                               String tradeStatus,
                               String totalAmount,
                               Date payTime,
                               VipGrantSourceEnum grantSource,
                               Date now) {
        if (!isPaidTradeStatus(tradeStatus) || grantSource == null) {
            log.warn("确认支付被拒绝 outTradeNo={}, tradeStatus={}, source={}",
                    outTradeNo, tradeStatus, grantSource);
            return false;
        }
        VipOrder order = findByOutTradeNo(outTradeNo);
        if (order == null) {
            log.warn("确认支付被拒绝：订单不存在 outTradeNo={}", outTradeNo);
            return false;
        }
        if (!amountMatches(order, totalAmount)) {
            log.warn("确认支付被拒绝：金额不一致 outTradeNo={}, expected={}, actual={}",
                    outTradeNo, MoneyUtils.fenToYuan(order.getTotalFen()), totalAmount);
            return false;
        }
        if (isStatus(order, VipOrderStatusEnum.CLOSED)) {
            log.warn("已关闭订单收到支付成功，照常开通 outTradeNo={}", outTradeNo);
        }

        int updated = markPaid(order, alipayTradeNo, tradeStatus, payTime, grantSource);
        if (updated == 0) {
            VipOrder latest = findByOutTradeNo(outTradeNo);
            if (latest != null && isStatus(latest, VipOrderStatusEnum.PAID)) {
                // 已经处理过，按成功返回，不重复开通
                return true;
            }
            log.warn("确认支付未更新订单 outTradeNo={}, status={}",
                    outTradeNo, latest == null ? null : latest.getStatus());
            return false;
        }

        Date nowValue = now == null ? new Date() : now;
        VipGrantResult grant = vipMembershipService.grantVip(
                order.getUserId(), order.getDurationDays(), nowValue);
        VipOrder update = new VipOrder();
        update.setId(order.getId());
        update.setVipExpireBefore(grant.getBefore());
        update.setVipExpireAfter(grant.getAfter());
        vipOrderMapper.updateById(update);
        log.info("会员订单开通成功 outTradeNo={}, tradeNo={}, source={}, days={}",
                outTradeNo, alipayTradeNo, grantSource.getText(), order.getDurationDays());
        return true;
    }

    @Override
    public boolean matchesOrderAmount(String outTradeNo, String totalAmount) {
        VipOrder order = findByOutTradeNo(outTradeNo);
        return order != null && amountMatches(order, totalAmount);
    }

    /**
     * 条件更新：WHERE outTradeNo = ? AND status IN (0, 2)。
     *
     * @return 实际更新行数；0 表示已被其他路径处理
     */
    private int markPaid(VipOrder order,
                         String alipayTradeNo,
                         String tradeStatus,
                         Date payTime,
                         VipGrantSourceEnum grantSource) {
        VipOrder update = new VipOrder();
        update.setStatus(VipOrderStatusEnum.PAID.getValue());
        update.setAlipayTradeNo(alipayTradeNo);
        update.setAlipayTradeStatus(tradeStatus);
        update.setPayTime(payTime);
        update.setGrantSource(grantSource.getValue());
        UpdateWrapper<VipOrder> wrapper = new UpdateWrapper<>();
        wrapper.eq("outTradeNo", order.getOutTradeNo())
                .in("status",
                        VipOrderStatusEnum.PENDING.getValue(),
                        VipOrderStatusEnum.CLOSED.getValue());
        return vipOrderMapper.update(update, wrapper);
    }

    private VipOrder findByOutTradeNo(String outTradeNo) {
        if (!StringUtils.hasText(outTradeNo)) {
            return null;
        }
        QueryWrapper<VipOrder> query = new QueryWrapper<>();
        query.eq("outTradeNo", outTradeNo);
        return vipOrderMapper.selectOne(query);
    }

    private static boolean amountMatches(VipOrder order, String totalAmount) {
        try {
            return MoneyUtils.sameAmount(totalAmount, MoneyUtils.fenToYuan(order.getTotalFen()));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean isPaidTradeStatus(String tradeStatus) {
        return AlipayManager.TRADE_STATUS_SUCCESS.equals(tradeStatus)
                || AlipayManager.TRADE_STATUS_FINISHED.equals(tradeStatus);
    }

    private static boolean isStatus(VipOrder order, VipOrderStatusEnum status) {
        return order != null && Integer.valueOf(status.getValue()).equals(order.getStatus());
    }

    /**
     * 只能查自己的订单；别人的订单一律按不存在处理。
     */
    VipOrder getOwnedOrder(Long userId, String outTradeNo) {
        QueryWrapper<VipOrder> query = new QueryWrapper<>();
        query.eq("outTradeNo", outTradeNo);
        VipOrder order = vipOrderMapper.selectOne(query);
        ThrowUtils.throwIf(order == null || !userId.equals(order.getUserId()),
                ErrorCode.NOT_FOUND_ERROR, "订单不存在");
        return order;
    }

    /**
     * 条件关闭待支付订单（WHERE status = 0），不会覆盖已支付的订单。
     *
     * @return 实际更新行数
     */
    int closeLocally(Long orderId) {
        VipOrder update = new VipOrder();
        update.setStatus(VipOrderStatusEnum.CLOSED.getValue());
        UpdateWrapper<VipOrder> wrapper = new UpdateWrapper<>();
        wrapper.eq("id", orderId).eq("status", VipOrderStatusEnum.PENDING.getValue());
        return vipOrderMapper.update(update, wrapper);
    }

    private boolean isAdmin(User user) {
        return user != null && UserRoleEnum.ADMIN.getValue().equals(user.getUserRole());
    }

    private static String statusText(Integer status) {
        for (VipOrderStatusEnum item : VipOrderStatusEnum.values()) {
            if (Integer.valueOf(item.getValue()).equals(status)) {
                return item.getText();
            }
        }
        return "未知";
    }
}
