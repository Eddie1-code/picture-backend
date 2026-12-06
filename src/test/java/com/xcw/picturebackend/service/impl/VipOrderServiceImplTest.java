package com.xcw.picturebackend.service.impl;

import com.alipay.api.AlipayApiException;
import com.xcw.picturebackend.config.AlipayProperties;
import com.xcw.picturebackend.config.VipPlanProperties;
import com.xcw.picturebackend.exception.BusinessException;
import com.xcw.picturebackend.exception.ErrorCode;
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
import com.xcw.picturebackend.model.enums.VipGrantSourceEnum;
import com.xcw.picturebackend.model.enums.VipOrderStatusEnum;
import com.xcw.picturebackend.model.vo.vip.VipOrderCreateResult;
import com.xcw.picturebackend.model.vo.vip.VipOrderStatusVO;
import com.xcw.picturebackend.service.VipGrantResult;
import com.xcw.picturebackend.service.VipMembershipService;
import com.xcw.picturebackend.service.VipOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 下单流程的单元测试（不启动 Spring、不访问数据库和网络）
 */
@ExtendWith(MockitoExtension.class)
class VipOrderServiceImplTest {

    @Mock
    private VipOrderMapper vipOrderMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private AlipayManager alipayManager;

    @Mock
    private RateLimitManager rateLimitManager;

    @Mock
    private RedisLockUtil redisLockUtil;

    @Mock
    private VipMembershipService vipMembershipService;

    @Mock
    private VipOrderService self;

    private VipPlanProperties vipPlanProperties;

    private AlipayProperties alipayProperties;

    private VipOrderServiceImpl vipOrderService;

    @BeforeEach
    void setUp() {
        vipPlanProperties = new VipPlanProperties();
        vipPlanProperties.setPlans(Arrays.asList(
                plan("month", "栖图月度会员", "9.90", 30, false),
                plan("internal-test", "内部测试会员", "0.01", 1, true)
        ));
        alipayProperties = new AlipayProperties();
        alipayProperties.setEnabled(true);
        vipOrderService = new VipOrderServiceImpl(
                vipPlanProperties, vipOrderMapper, userMapper, alipayManager,
                alipayProperties, rateLimitManager, redisLockUtil, vipMembershipService);
        ReflectionTestUtils.setField(vipOrderService, "self", self);
    }

    @Test
    @DisplayName("普通用户不能购买仅管理员可买的套餐")
    void nonAdminCannotBuyAdminOnlyPlan() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> vipOrderService.createOrder(user("user"), request("internal-test")));

        assertEquals(ErrorCode.FORBIDDEN_ERROR.getCode(), e.getCode());
        verify(vipOrderMapper, never()).insert(any(VipOrder.class));
        verify(rateLimitManager, never()).checkRateLimit(anyLong(), anyString(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("超过限流时拒绝下单，不写订单也不加锁")
    void rateLimitRejected() {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(false);

        BusinessException e = assertThrows(BusinessException.class,
                () -> vipOrderService.createOrder(user("user"), request("month")));

        assertEquals(ErrorCode.TOO_MANY_REQUEST.getCode(), e.getCode());
        verify(vipOrderMapper, never()).insert(any(VipOrder.class));
        verify(redisLockUtil, never()).tryLock(anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    @DisplayName("拿不到 10 秒短锁时拒绝下单，不写订单")
    void shortLockRejected() {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(true);
        when(redisLockUtil.tryLock(anyString(), anyLong(), any(TimeUnit.class))).thenReturn(null);

        BusinessException e = assertThrows(BusinessException.class,
                () -> vipOrderService.createOrder(user("user"), request("month")));

        assertEquals(ErrorCode.TOO_MANY_REQUEST.getCode(), e.getCode());
        verify(vipOrderMapper, never()).insert(any(VipOrder.class));
    }

    @Test
    @DisplayName("表单生成失败时订单被关闭，且释放短锁")
    void formFailureClosesOrder() throws Exception {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(true);
        when(redisLockUtil.tryLock(anyString(), anyLong(), any(TimeUnit.class))).thenReturn("token");
        when(alipayManager.pagePay(anyString(), anyString(), anyString(), any(Date.class)))
                .thenThrow(new AlipayApiException("boom"));

        BusinessException e = assertThrows(BusinessException.class,
                () -> vipOrderService.createOrder(user("user"), request("month")));

        assertEquals(ErrorCode.OPERATION_ERROR.getCode(), e.getCode());
        verify(vipOrderMapper).insert(any(VipOrder.class));
        ArgumentCaptor<VipOrder> updateCaptor = ArgumentCaptor.forClass(VipOrder.class);
        verify(vipOrderMapper).update(updateCaptor.capture(), any());
        assertEquals(VipOrderStatusEnum.CLOSED.getValue(), updateCaptor.getValue().getStatus());
        verify(redisLockUtil).unlock(anyString(), eq("token"));
    }

    @Test
    @DisplayName("成功下单：快照套餐、金额按分保存，返回表单和订单号")
    void createOrderSuccess() throws Exception {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(true);
        when(redisLockUtil.tryLock(anyString(), anyLong(), any(TimeUnit.class))).thenReturn("token");
        when(alipayManager.pagePay(anyString(), anyString(), anyString(), any(Date.class)))
                .thenReturn("<form></form>");

        VipOrderCreateResult result = vipOrderService.createOrder(user("user"), request("month"));

        assertTrue(result.getOutTradeNo().startsWith("VIP"));
        assertEquals("<form></form>", result.getPayForm());
        assertTrue(!result.isAlreadyPaid());
        ArgumentCaptor<VipOrder> orderCaptor = ArgumentCaptor.forClass(VipOrder.class);
        verify(vipOrderMapper).insert(orderCaptor.capture());
        VipOrder saved = orderCaptor.getValue();
        assertEquals("month", saved.getPlanId());
        assertEquals("栖图月度会员", saved.getPlanName());
        assertEquals(30, saved.getDurationDays());
        assertEquals(990L, saved.getTotalFen());
        assertEquals(VipOrderStatusEnum.PENDING.getValue(), saved.getStatus());
        assertEquals(1, saved.getPayScene());
        assertTrue(saved.getExpireTime().after(new Date()));
        verify(redisLockUtil).unlock(anyString(), eq("token"));
    }

    @Test
    @DisplayName("管理员可以购买内部测试套餐")
    void adminCanBuyAdminOnlyPlan() throws Exception {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(true);
        when(redisLockUtil.tryLock(anyString(), anyLong(), any(TimeUnit.class))).thenReturn("token");
        when(alipayManager.pagePay(anyString(), anyString(), anyString(), any(Date.class)))
                .thenReturn("<form></form>");

        VipOrderCreateResult result = vipOrderService.createOrder(user("admin"), request("internal-test"));

        assertNotNull(result.getPayForm());
        ArgumentCaptor<VipOrder> orderCaptor = ArgumentCaptor.forClass(VipOrder.class);
        verify(vipOrderMapper).insert(orderCaptor.capture());
        assertEquals(1L, orderCaptor.getValue().getTotalFen());
    }

    @Test
    @DisplayName("状态接口：待支付订单经节流查单，确认已付后调用 confirmPaid")
    void pendingOrderTriggersQuery() {
        Date payTime = new Date();
        VipOrder pending = order(VipOrderStatusEnum.PENDING, 990L);
        VipOrder paid = order(VipOrderStatusEnum.PAID, 990L);
        paid.setVipExpireAfter(new Date(payTime.getTime() + 30L * 24 * 60 * 60 * 1000));
        when(vipOrderMapper.selectOne(any())).thenReturn(pending);
        when(redisLockUtil.tryIdempotent(anyString(), anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(alipayManager.query("VIP1"))
                .thenReturn(AlipayTradeResult.paid("trade1", "TRADE_SUCCESS", "9.90", payTime));
        when(vipOrderMapper.selectById(1L)).thenReturn(paid);

        VipOrderStatusVO vo = vipOrderService.getOrderStatus(10001L, "VIP1");

        assertEquals(VipOrderStatusEnum.PAID.getValue(), vo.getStatus());
        verify(self).confirmPaid(
                eq("VIP1"), eq("trade1"), eq("TRADE_SUCCESS"), eq("9.90"), eq(payTime),
                eq(VipGrantSourceEnum.QUERY), any(Date.class));
    }

    @Test
    @DisplayName("状态接口：3 秒节流内不重复查单")
    void queryThrottled() {
        when(vipOrderMapper.selectOne(any())).thenReturn(order(VipOrderStatusEnum.PENDING, 990L));
        when(redisLockUtil.tryIdempotent(anyString(), anyLong(), any(TimeUnit.class))).thenReturn(false);

        vipOrderService.getOrderStatus(10001L, "VIP1");

        verify(alipayManager, never()).query(anyString());
    }

    @Test
    @DisplayName("confirmPaid：金额不一致时拒绝，不开通")
    void confirmRejectsAmountMismatch() {
        when(vipOrderMapper.selectOne(any())).thenReturn(order(VipOrderStatusEnum.PENDING, 990L));

        boolean result = vipOrderService.confirmPaid(
                "VIP1", "trade1", "TRADE_SUCCESS", "9.91", new Date(), VipGrantSourceEnum.QUERY, new Date());

        assertFalse(result);
        verify(vipOrderMapper, never()).update(any(VipOrder.class), any());
        verify(vipMembershipService, never()).grantVip(anyLong(), anyInt(), any(Date.class));
    }

    @Test
    @DisplayName("confirmPaid：重复确认按成功返回，不重复开通")
    void confirmIsIdempotent() {
        when(vipOrderMapper.selectOne(any())).thenReturn(
                order(VipOrderStatusEnum.PENDING, 990L),
                order(VipOrderStatusEnum.PAID, 990L));
        when(vipOrderMapper.update(any(VipOrder.class), any())).thenReturn(0);

        boolean result = vipOrderService.confirmPaid(
                "VIP1", "trade1", "TRADE_SUCCESS", "9.90", new Date(), VipGrantSourceEnum.QUERY, new Date());

        assertTrue(result);
        verify(vipMembershipService, never()).grantVip(anyLong(), anyInt(), any(Date.class));
        verify(vipOrderMapper, never()).updateById(any(VipOrder.class));
    }

    @Test
    @DisplayName("confirmPaid：已关闭订单收到支付成功，照常开通")
    void closedOrderGrants() {
        VipOrder closed = order(VipOrderStatusEnum.CLOSED, 990L);
        Date before = new Date(1000L);
        Date after = new Date(2000L);
        when(vipOrderMapper.selectOne(any())).thenReturn(closed);
        when(vipOrderMapper.update(any(VipOrder.class), any())).thenReturn(1);
        when(vipMembershipService.grantVip(eq(10001L), eq(30), any(Date.class)))
                .thenReturn(new VipGrantResult(before, after));

        boolean result = vipOrderService.confirmPaid(
                "VIP1", "trade1", "TRADE_SUCCESS", "9.90", new Date(), VipGrantSourceEnum.NOTIFY, new Date());

        assertTrue(result);
        ArgumentCaptor<VipOrder> captor = ArgumentCaptor.forClass(VipOrder.class);
        verify(vipOrderMapper).updateById(captor.capture());
        assertSame(before, captor.getValue().getVipExpireBefore());
        assertSame(after, captor.getValue().getVipExpireAfter());
    }

    @Test
    @DisplayName("confirmPaid：非成功交易状态直接拒绝")
    void confirmRejectsNonSuccessStatus() {
        assertFalse(vipOrderService.confirmPaid(
                "VIP1", "trade1", "WAIT_BUYER_PAY", "9.90", new Date(), VipGrantSourceEnum.QUERY, new Date()));
        verify(vipOrderMapper, never()).selectOne(any());
    }

    @Test
    @DisplayName("下单遇到已付旧单：直接开通并返回 alreadyPaid，不新建订单")
    void paidOldOrderReturnsAlreadyPaid() throws Exception {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(true);
        when(redisLockUtil.tryLock(anyString(), anyLong(), any(TimeUnit.class))).thenReturn("token");
        VipOrder old = order(VipOrderStatusEnum.PENDING, 990L);
        old.setOutTradeNo("VIP_OLD");
        when(vipOrderMapper.selectList(any())).thenReturn(Collections.singletonList(old));
        when(alipayManager.query("VIP_OLD"))
                .thenReturn(AlipayTradeResult.paid("trade-old", "TRADE_SUCCESS", "9.90", new Date()));
        when(self.confirmPaid(eq("VIP_OLD"), eq("trade-old"), eq("TRADE_SUCCESS"), eq("9.90"),
                any(Date.class), eq(VipGrantSourceEnum.QUERY), any(Date.class))).thenReturn(true);

        VipOrderCreateResult result = vipOrderService.createOrder(user("user"), request("month"));

        assertTrue(result.isAlreadyPaid());
        assertEquals("VIP_OLD", result.getOutTradeNo());
        verify(vipOrderMapper, never()).insert(any(VipOrder.class));
        verify(alipayManager, never()).pagePay(anyString(), anyString(), anyString(), any(Date.class));
    }

    @Test
    @DisplayName("下单遇到等待付款的旧单：先远程关单再建新单")
    void waitingOldOrderClosedBeforeCreate() throws Exception {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(true);
        when(redisLockUtil.tryLock(anyString(), anyLong(), any(TimeUnit.class))).thenReturn("token");
        VipOrder old = order(VipOrderStatusEnum.PENDING, 990L);
        old.setOutTradeNo("VIP_OLD");
        when(vipOrderMapper.selectList(any())).thenReturn(Collections.singletonList(old));
        when(alipayManager.query("VIP_OLD"))
                .thenReturn(AlipayTradeResult.waitPay("trade-old", "WAIT_BUYER_PAY"));
        when(alipayManager.close("VIP_OLD")).thenReturn(AlipayCloseResult.CLOSED);
        when(vipOrderMapper.update(any(VipOrder.class), any())).thenReturn(1);
        when(alipayManager.pagePay(anyString(), anyString(), anyString(), any(Date.class)))
                .thenReturn("<form></form>");

        VipOrderCreateResult result = vipOrderService.createOrder(user("user"), request("month"));

        assertFalse(result.isAlreadyPaid());
        verify(alipayManager).close("VIP_OLD");
        verify(vipOrderMapper).insert(any(VipOrder.class));
    }

    @Test
    @DisplayName("下单遇到交易不存在的旧单：保留旧单，照常建新单")
    void notExistOldOrderKept() throws Exception {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(true);
        when(redisLockUtil.tryLock(anyString(), anyLong(), any(TimeUnit.class))).thenReturn("token");
        VipOrder old = order(VipOrderStatusEnum.PENDING, 990L);
        old.setOutTradeNo("VIP_OLD");
        when(vipOrderMapper.selectList(any())).thenReturn(Collections.singletonList(old));
        when(alipayManager.query("VIP_OLD")).thenReturn(AlipayTradeResult.notExist());
        when(alipayManager.pagePay(anyString(), anyString(), anyString(), any(Date.class)))
                .thenReturn("<form></form>");

        vipOrderService.createOrder(user("user"), request("month"));

        verify(alipayManager, never()).close(anyString());
        verify(vipOrderMapper).insert(any(VipOrder.class));
    }

    @Test
    @DisplayName("旧单关单失败：拒绝本次下单，不建新单")
    void closeFailureRejectsCreate() {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(true);
        when(redisLockUtil.tryLock(anyString(), anyLong(), any(TimeUnit.class))).thenReturn("token");
        VipOrder old = order(VipOrderStatusEnum.PENDING, 990L);
        old.setOutTradeNo("VIP_OLD");
        when(vipOrderMapper.selectList(any())).thenReturn(Collections.singletonList(old));
        when(alipayManager.query("VIP_OLD"))
                .thenReturn(AlipayTradeResult.waitPay("trade-old", "WAIT_BUYER_PAY"));
        when(alipayManager.close("VIP_OLD")).thenReturn(AlipayCloseResult.FAILED);

        BusinessException e = assertThrows(BusinessException.class,
                () -> vipOrderService.createOrder(user("user"), request("month")));

        assertEquals(ErrorCode.OPERATION_ERROR.getCode(), e.getCode());
        verify(vipOrderMapper, never()).insert(any(VipOrder.class));
        verify(redisLockUtil).unlock(anyString(), eq("token"));
    }

    @Test
    @DisplayName("旧单查单出错：拒绝本次下单")
    void unknownOldOrderRejectsCreate() {
        when(rateLimitManager.checkRateLimit(anyLong(), anyString(), anyInt(), anyInt())).thenReturn(true);
        when(redisLockUtil.tryLock(anyString(), anyLong(), any(TimeUnit.class))).thenReturn("token");
        VipOrder old = order(VipOrderStatusEnum.PENDING, 990L);
        old.setOutTradeNo("VIP_OLD");
        when(vipOrderMapper.selectList(any())).thenReturn(Collections.singletonList(old));
        when(alipayManager.query("VIP_OLD")).thenReturn(AlipayTradeResult.unknown());

        assertThrows(BusinessException.class,
                () -> vipOrderService.createOrder(user("user"), request("month")));
        verify(vipOrderMapper, never()).insert(any(VipOrder.class));
    }

    @Test
    @DisplayName("补偿：超过截止 1 分钟仍等待付款，远程关单成功后本地关闭")
    void compensateClosesExpiredWaitingOrder() {
        Date now = new Date();
        VipOrder expired = order(VipOrderStatusEnum.PENDING, 990L);
        expired.setExpireTime(new Date(now.getTime() - 2 * 60_000L));
        when(vipOrderMapper.selectList(any())).thenReturn(Collections.singletonList(expired));
        when(alipayManager.query("VIP1"))
                .thenReturn(AlipayTradeResult.waitPay("trade1", "WAIT_BUYER_PAY"));
        when(alipayManager.close("VIP1")).thenReturn(AlipayCloseResult.CLOSED);
        when(vipOrderMapper.update(any(VipOrder.class), any())).thenReturn(1);

        int processed = vipOrderService.compensatePendingOrders(now);

        assertEquals(1, processed);
        verify(alipayManager).close("VIP1");
        ArgumentCaptor<VipOrder> captor = ArgumentCaptor.forClass(VipOrder.class);
        verify(vipOrderMapper).update(captor.capture(), any());
        assertEquals(VipOrderStatusEnum.CLOSED.getValue(), captor.getValue().getStatus());
    }

    @Test
    @DisplayName("补偿：已付订单以定时补偿为来源开通")
    void compensateGrantsPaidOrder() {
        Date now = new Date();
        VipOrder paidOrder = order(VipOrderStatusEnum.PENDING, 990L);
        paidOrder.setExpireTime(new Date(now.getTime() + 10 * 60_000L));
        when(vipOrderMapper.selectList(any())).thenReturn(Collections.singletonList(paidOrder));
        when(alipayManager.query("VIP1"))
                .thenReturn(AlipayTradeResult.paid("trade1", "TRADE_SUCCESS", "9.90", now));
        when(self.confirmPaid(eq("VIP1"), eq("trade1"), eq("TRADE_SUCCESS"), eq("9.90"),
                any(Date.class), eq(VipGrantSourceEnum.COMPENSATE), any(Date.class))).thenReturn(true);

        int processed = vipOrderService.compensatePendingOrders(now);

        assertEquals(1, processed);
        verify(self).confirmPaid(eq("VIP1"), eq("trade1"), eq("TRADE_SUCCESS"), eq("9.90"),
                any(Date.class), eq(VipGrantSourceEnum.COMPENSATE), any(Date.class));
    }

    @Test
    @DisplayName("补偿：交易已关闭或不存在时本地关闭")
    void compensateClosesClosedOrNotExist() {
        Date now = new Date();
        VipOrder closedRemote = order(VipOrderStatusEnum.PENDING, 990L);
        closedRemote.setId(1L);
        closedRemote.setExpireTime(new Date(now.getTime() - 2 * 60_000L));
        VipOrder notExist = order(VipOrderStatusEnum.PENDING, 990L);
        notExist.setId(2L);
        notExist.setOutTradeNo("VIP2");
        notExist.setExpireTime(new Date(now.getTime() - 2 * 60_000L));
        when(vipOrderMapper.selectList(any())).thenReturn(Arrays.asList(closedRemote, notExist));
        when(alipayManager.query("VIP1"))
                .thenReturn(AlipayTradeResult.closed("trade1", "TRADE_CLOSED"));
        when(alipayManager.query("VIP2")).thenReturn(AlipayTradeResult.notExist());
        when(vipOrderMapper.update(any(VipOrder.class), any())).thenReturn(1);

        int processed = vipOrderService.compensatePendingOrders(now);

        assertEquals(2, processed);
        verify(alipayManager, never()).close(anyString());
    }

    @Test
    @DisplayName("补偿：下单不足 1 分钟和不到截止后 1 分钟的订单都不关单")
    void compensateSkipsYoungAndGracePeriod() {
        Date now = new Date();
        VipOrder tooYoung = order(VipOrderStatusEnum.PENDING, 990L);
        tooYoung.setExpireTime(new Date(now.getTime() + 14 * 60_000L + 30_000L));
        VipOrder inGrace = order(VipOrderStatusEnum.PENDING, 990L);
        inGrace.setId(2L);
        inGrace.setOutTradeNo("VIP2");
        inGrace.setExpireTime(new Date(now.getTime() - 30_000L));
        when(vipOrderMapper.selectList(any())).thenReturn(Arrays.asList(tooYoung, inGrace));
        when(alipayManager.query("VIP2"))
                .thenReturn(AlipayTradeResult.waitPay("trade2", "WAIT_BUYER_PAY"));

        int processed = vipOrderService.compensatePendingOrders(now);

        assertEquals(0, processed);
        verify(alipayManager, never()).query("VIP1");
        verify(alipayManager, never()).close(anyString());
    }

    private static VipOrder order(VipOrderStatusEnum status, long totalFen) {
        VipOrder order = new VipOrder();
        order.setId(1L);
        order.setOutTradeNo("VIP1");
        order.setUserId(10001L);
        order.setPlanId("month");
        order.setPlanName("栖图月度会员");
        order.setDurationDays(30);
        order.setTotalFen(totalFen);
        order.setStatus(status.getValue());
        order.setPayScene(1);
        order.setExpireTime(new Date());
        return order;
    }

    private static User user(String role) {
        User user = new User();
        user.setId(10001L);
        user.setUserRole(role);
        return user;
    }

    private static VipOrderCreateRequest request(String planId) {
        VipOrderCreateRequest request = new VipOrderCreateRequest();
        request.setPlanId(planId);
        request.setPayScene(1);
        return request;
    }

    private static VipPlanProperties.Plan plan(String id, String name, String price, int days, boolean adminOnly) {
        VipPlanProperties.Plan plan = new VipPlanProperties.Plan();
        plan.setId(id);
        plan.setName(name);
        plan.setPrice(price);
        plan.setDurationDays(days);
        plan.setAdminOnly(adminOnly);
        plan.setBenefits(new ArrayList<>(Collections.singletonList("专属 VIP 标识")));
        return plan;
    }
}
