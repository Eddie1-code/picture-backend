package com.xcw.picturebackend.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 套餐配置校验的单元测试（不启动 Spring）
 */
class VipPlanPropertiesTest {

    @Test
    @DisplayName("合法套餐通过校验")
    void validPlansPass() {
        assertTrue(VipPlanProperties.validate(plans(plan("month", "栖图月度会员", "9.90", 30, false))).isEmpty());
        assertTrue(VipPlanProperties.validate(plans(
                plan("month", "栖图月度会员", "9.90", 30, false),
                plan("year", "栖图年度会员", "68.00", 365, false),
                plan("internal-test", "内部测试会员", "0.01", 1, true)
        )).isEmpty());
    }

    @Test
    @DisplayName("空套餐列表被拒绝")
    void emptyPlansRejected() {
        assertFalse(VipPlanProperties.validate(new ArrayList<>()).isEmpty());
        assertFalse(VipPlanProperties.validate(null).isEmpty());
    }

    @Test
    @DisplayName("id 重复、格式不对被拒绝")
    void invalidIdRejected() {
        assertFalse(VipPlanProperties.validate(plans(
                plan("month", "月度", "9.90", 30, false),
                plan("month", "重复月度", "9.90", 30, false)
        )).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan("Month_01", "月度", "9.90", 30, false))).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan(" ", "月度", "9.90", 30, false))).isEmpty());
    }

    @Test
    @DisplayName("价格必须大于 0 且最多两位小数")
    void invalidPriceRejected() {
        assertFalse(VipPlanProperties.validate(plans(plan("a", "套餐", "0", 30, false))).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan("a", "套餐", "0.001", 30, false))).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan("a", "套餐", "9.999", 30, false))).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan("a", "套餐", null, 30, false))).isEmpty());
    }

    @Test
    @DisplayName("天数必须在 1 到 3660 之间")
    void invalidDurationRejected() {
        assertFalse(VipPlanProperties.validate(plans(plan("a", "套餐", "9.90", 0, false))).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan("a", "套餐", "9.90", 3661, false))).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan("a", "套餐", "9.90", null, false))).isEmpty());
    }

    @Test
    @DisplayName("名称含 / = & 被拒绝，否则保留")
    void subjectSpecialCharRejected() {
        assertFalse(VipPlanProperties.validate(plans(plan("a", "月度/年度", "9.90", 30, false))).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan("a", "A=B", "9.90", 30, false))).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan("a", "A&B", "9.90", 30, false))).isEmpty());
        assertFalse(VipPlanProperties.validate(plans(plan("a", " ", "9.90", 30, false))).isEmpty());
    }

    @Test
    @DisplayName("仅管理员可见的套餐对普通访客隐藏，管理员可见")
    void adminOnlyVisibility() {
        VipPlanProperties properties = new VipPlanProperties();
        properties.setPlans(plans(
                plan("month", "栖图月度会员", "9.90", 30, false),
                plan("internal-test", "内部测试会员", "0.01", 1, true)
        ));

        List<VipPlanProperties.Plan> anonymous = properties.listVisibleTo(false);
        assertEquals(1, anonymous.size());
        assertEquals("month", anonymous.get(0).getId());

        List<VipPlanProperties.Plan> admin = properties.listVisibleTo(true);
        assertEquals(2, admin.size());
        assertEquals("internal-test", admin.get(1).getId());
    }

    @Test
    @DisplayName("按 ID 查找，不存在返回 null")
    void findById() {
        VipPlanProperties properties = new VipPlanProperties();
        properties.setPlans(plans(plan("month", "月度", "9.90", 30, false)));

        assertEquals("9.90", properties.findById("month").getPrice());
        assertEquals(null, properties.findById("unknown"));
        assertEquals(null, properties.findById(null));
    }

    @Test
    @DisplayName("配置值去掉首尾空白")
    void valuesTrimmed() {
        VipPlanProperties.Plan plan = plan(" month ", " 月度 ", " 9.90 ", 30, false);
        assertEquals("month", plan.getId());
        assertEquals("月度", plan.getName());
        assertEquals("9.90", plan.getPrice());
    }

    private static List<VipPlanProperties.Plan> plans(VipPlanProperties.Plan... items) {
        return new ArrayList<>(Arrays.asList(items));
    }

    private static VipPlanProperties.Plan plan(String id, String name, String price, Integer days, boolean adminOnly) {
        VipPlanProperties.Plan plan = new VipPlanProperties.Plan();
        plan.setId(id);
        plan.setName(name);
        plan.setPrice(price);
        plan.setDurationDays(days);
        plan.setBenefits(Collections.singletonList("专属 VIP 标识"));
        plan.setAdminOnly(adminOnly);
        return plan;
    }
}
