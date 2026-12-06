package com.xcw.picturebackend.config;

import com.xcw.picturebackend.utils.MoneyUtils;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 会员套餐配置（vip.plans）。
 * <p>
 * 价格用元字符串（如 "9.90"），启动时校验；校验不通过直接启动失败。
 */
@Component
@ConfigurationProperties(prefix = "vip")
public class VipPlanProperties {

    /**
     * 套餐 ID：只允许小写字母、数字和连字符
     */
    private static final Pattern ID_PATTERN = Pattern.compile("^[a-z0-9-]+$");

    private static final int MIN_DURATION_DAYS = 1;

    private static final int MAX_DURATION_DAYS = 3660;

    private List<Plan> plans = new ArrayList<>();

    @PostConstruct
    public void validateOnStartup() {
        List<String> errors = validate(plans);
        if (!errors.isEmpty()) {
            throw new IllegalStateException("会员套餐配置校验失败：" + String.join("、", errors));
        }
    }

    /**
     * 返回当前访客可见的套餐：仅管理员可见的套餐对其他人隐藏。
     */
    public List<Plan> listVisibleTo(boolean admin) {
        List<Plan> visible = new ArrayList<>();
        if (plans == null) {
            return visible;
        }
        for (Plan plan : plans) {
            if (plan != null && (admin || !plan.isAdminOnly())) {
                visible.add(plan);
            }
        }
        return visible;
    }

    /**
     * 按 ID 查找套餐，不存在返回 null。
     */
    public Plan findById(String id) {
        if (plans == null || !StringUtils.hasText(id)) {
            return null;
        }
        for (Plan plan : plans) {
            if (plan != null && id.equals(plan.getId())) {
                return plan;
            }
        }
        return null;
    }

    /**
     * 校验套餐配置，返回错误项描述；空列表表示通过。
     */
    public static List<String> validate(List<Plan> plans) {
        List<String> errors = new ArrayList<>();
        if (plans == null || plans.isEmpty()) {
            errors.add("vip.plans 不能为空");
            return errors;
        }
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < plans.size(); i++) {
            Plan plan = plans.get(i);
            String prefix = "第 " + (i + 1) + " 个套餐";
            if (plan == null) {
                errors.add(prefix + "为空");
                continue;
            }
            if (!StringUtils.hasText(plan.getId()) || !ID_PATTERN.matcher(plan.getId()).matches()) {
                errors.add(prefix + "的 id 只能由小写字母、数字和连字符组成");
            } else if (!ids.add(plan.getId())) {
                errors.add("套餐 id 重复：" + plan.getId());
            }
            if (!StringUtils.hasText(plan.getName())) {
                errors.add(prefix + "的名称不能为空");
            } else if (containsSubjectSpecialChar(plan.getName())) {
                errors.add(prefix + "的名称不能包含 / = &");
            }
            if (!isPriceValid(plan.getPrice())) {
                errors.add(prefix + "的价格必须是大于 0、最多两位小数的元");
            }
            Integer days = plan.getDurationDays();
            if (days == null || days < MIN_DURATION_DAYS || days > MAX_DURATION_DAYS) {
                errors.add(prefix + "的天数必须在 " + MIN_DURATION_DAYS + " 到 " + MAX_DURATION_DAYS + " 之间");
            }
        }
        return errors;
    }

    private static boolean isPriceValid(String price) {
        try {
            MoneyUtils.yuanToFen(price);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean containsSubjectSpecialChar(String name) {
        return name.contains("/") || name.contains("=") || name.contains("&");
    }

    public List<Plan> getPlans() {
        return plans;
    }

    public void setPlans(List<Plan> plans) {
        this.plans = plans == null ? new ArrayList<>() : plans;
    }

    /**
     * 单个套餐。价格保留字符串形式，避免浮点误差。
     */
    @Data
    public static class Plan {

        private String id;

        private String name;

        /**
         * 价格，单位元，最多两位小数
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

        /**
         * 是否仅管理员可见、可买
         */
        private boolean adminOnly;

        public void setId(String id) {
            this.id = trimOrNull(id);
        }

        public void setName(String name) {
            this.name = trimOrNull(name);
        }

        public void setPrice(String price) {
            this.price = trimOrNull(price);
        }

        public void setBenefits(List<String> benefits) {
            this.benefits = benefits == null ? new ArrayList<>() : benefits;
        }
    }

    private static String trimOrNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
