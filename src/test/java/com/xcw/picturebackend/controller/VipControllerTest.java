package com.xcw.picturebackend.controller;

import com.xcw.picturebackend.config.AlipayProperties;
import com.xcw.picturebackend.config.VipPlanProperties;
import com.xcw.picturebackend.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 套餐接口的 MockMvc 测试（standalone，不启动 Spring）。
 * 匿名访问时登录态获取会失败并被吞掉，正好覆盖"可匿名访问"。
 */
class VipControllerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        VipPropertiesHolder holder = new VipPropertiesHolder();
        VipController controller = new VipController();
        ReflectionTestUtils.setField(controller, "vipPlanProperties", holder.vipPlanProperties);
        ReflectionTestUtils.setField(controller, "alipayProperties", holder.alipayProperties);
        ReflectionTestUtils.setField(controller, "userService", mock(UserService.class));
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    @DisplayName("匿名访问返回两档公开套餐，内部测试套餐不出现")
    void anonymousGetsPublicPlans() throws Exception {
        mockMvc.perform(get("/vip/plan/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.payEnabled").value(true))
                .andExpect(jsonPath("$.data.sandbox").value(true))
                .andExpect(jsonPath("$.data.plans.length()").value(2))
                .andExpect(jsonPath("$.data.plans[0].id").value("month"))
                .andExpect(jsonPath("$.data.plans[0].price").value("9.90"))
                .andExpect(jsonPath("$.data.plans[0].durationDays").value(30))
                .andExpect(jsonPath("$.data.plans[1].id").value("year"))
                .andExpect(jsonPath("$.data.plans[1].price").value("68.00"));
    }

    private static class VipPropertiesHolder {
        private final VipPlanProperties vipPlanProperties = new VipPlanProperties();
        private final AlipayProperties alipayProperties = new AlipayProperties();

        private VipPropertiesHolder() {
            vipPlanProperties.setPlans(Arrays.asList(
                    plan("month", "栖图月度会员", "9.90", 30, false),
                    plan("year", "栖图年度会员", "68.00", 365, false),
                    plan("internal-test", "内部测试会员", "0.01", 1, true)
            ));
            alipayProperties.setEnabled(true);
            // 默认网关即沙箱
        }

        private static VipPlanProperties.Plan plan(String id, String name, String price, int days, boolean adminOnly) {
            VipPlanProperties.Plan plan = new VipPlanProperties.Plan();
            plan.setId(id);
            plan.setName(name);
            plan.setPrice(price);
            plan.setDurationDays(days);
            plan.setAdminOnly(adminOnly);
            plan.setBenefits(new ArrayList<>(List.of("专属 VIP 标识")));
            return plan;
        }
    }
}
