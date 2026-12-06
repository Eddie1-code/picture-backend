package com.xcw.picturebackend.controller;

import com.xcw.picturebackend.common.BaseResponse;
import com.xcw.picturebackend.common.ResultUtils;
import com.xcw.picturebackend.config.AlipayProperties;
import com.xcw.picturebackend.config.VipPlanProperties;
import com.xcw.picturebackend.manager.auth.StpKit;
import com.xcw.picturebackend.model.dto.vip.VipOrderCreateRequest;
import com.xcw.picturebackend.model.entity.User;
import com.xcw.picturebackend.model.vo.vip.VipOrderCreateResult;
import com.xcw.picturebackend.model.vo.vip.VipOrderStatusVO;
import com.xcw.picturebackend.model.vo.vip.VipPlanListVO;
import com.xcw.picturebackend.model.vo.vip.VipPlanVO;
import com.xcw.picturebackend.service.UserService;
import com.xcw.picturebackend.service.VipOrderService;
import com.xcw.picturebackend.utils.MoneyUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;

/**
 * 会员套餐接口
 */
@Slf4j
@RestController
@RequestMapping("/vip")
public class VipController {

    @Resource
    private VipPlanProperties vipPlanProperties;

    @Resource
    private AlipayProperties alipayProperties;

    @Resource
    private UserService userService;

    @Resource
    private VipOrderService vipOrderService;

    /**
     * 套餐列表：可匿名访问，仅管理员可见的套餐对其他人隐藏。
     */
    @GetMapping("/plan/list")
    public BaseResponse<VipPlanListVO> listPlans(HttpServletRequest request) {
        User loginUser = getLoginUserIfPresent(request);
        boolean admin = userService.isAdmin(loginUser);
        VipPlanListVO result = new VipPlanListVO();
        result.setPayEnabled(alipayProperties.isEnabled());
        result.setSandbox(alipayProperties.isSandbox());
        List<VipPlanVO> plans = new ArrayList<>();
        for (VipPlanProperties.Plan plan : vipPlanProperties.listVisibleTo(admin)) {
            plans.add(toVO(plan));
        }
        result.setPlans(plans);
        return ResultUtils.success(result);
    }

    /**
     * 创建订单并返回支付宝收银台表单，需登录。
     */
    @PostMapping("/order/create")
    public BaseResponse<VipOrderCreateResult> createOrder(@RequestBody VipOrderCreateRequest createRequest,
                                                          HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(vipOrderService.createOrder(loginUser, createRequest));
    }

    /**
     * 查询订单状态，需登录，只能查自己的订单。
     */
    @GetMapping("/order/status")
    public BaseResponse<VipOrderStatusVO> getOrderStatus(@RequestParam String outTradeNo,
                                                         HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(vipOrderService.getOrderStatus(loginUser.getId(), outTradeNo));
    }

    /**
     * 未登录时返回 null；登录态异常也不影响匿名浏览。
     */
    private User getLoginUserIfPresent(HttpServletRequest request) {
        try {
            if (!StpKit.SPACE.isLogin()) {
                return null;
            }
            return userService.getLoginUser(request);
        } catch (Exception e) {
            return null;
        }
    }

    private VipPlanVO toVO(VipPlanProperties.Plan plan) {
        VipPlanVO vo = new VipPlanVO();
        vo.setId(plan.getId());
        vo.setName(plan.getName());
        vo.setPrice(MoneyUtils.normalizeYuan(plan.getPrice()));
        vo.setDurationDays(plan.getDurationDays());
        vo.setBenefits(new ArrayList<>(plan.getBenefits()));
        return vo;
    }
}
