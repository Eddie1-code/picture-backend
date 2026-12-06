package com.xcw.picturebackend.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.xcw.picturebackend.exception.ErrorCode;
import com.xcw.picturebackend.exception.ThrowUtils;
import com.xcw.picturebackend.mapper.UserMapper;
import com.xcw.picturebackend.model.entity.User;
import com.xcw.picturebackend.model.enums.UserRoleEnum;
import com.xcw.picturebackend.service.VipGrantResult;
import com.xcw.picturebackend.service.VipMembershipService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.Date;

/**
 * 会员有效期规则实现
 */
@Service
public class VipMembershipServiceImpl implements VipMembershipService {

    @Resource
    private UserMapper userMapper;

    @Override
    public boolean isVipActive(User user, Date now) {
        if (user == null || now == null) {
            return false;
        }
        // 只认 vip 角色：管理员、普通用户即使带着到期时间也不算会员
        if (!UserRoleEnum.VIP.getValue().equals(user.getUserRole())) {
            return false;
        }
        Date vipExpireTime = user.getVipExpireTime();
        return vipExpireTime != null && vipExpireTime.after(now);
    }

    @Override
    public int downgradeExpiredVips(Date now) {
        ThrowUtils.throwIf(now == null, ErrorCode.PARAMS_ERROR, "当前时间不能为空");
        // 过期判定与 isVipActive 互补：没有到期时间，或到期时间 <= now
        UpdateWrapper<User> updateWrapper = new UpdateWrapper<>();
        updateWrapper.eq("userRole", UserRoleEnum.VIP.getValue())
                .and(wrapper -> wrapper.isNull("vipExpireTime").or().le("vipExpireTime", now))
                .set("userRole", UserRoleEnum.USER.getValue());
        return userMapper.update(null, updateWrapper);
    }

    @Override
    public Date calculateExpireTime(Date currentExpireTime, Date now, int durationDays) {
        ThrowUtils.throwIf(now == null, ErrorCode.PARAMS_ERROR, "当前时间不能为空");
        ThrowUtils.throwIf(durationDays < 1, ErrorCode.PARAMS_ERROR, "套餐天数必须大于 0");
        // 已过期或从未开通：从 now 算起；仍在有效期内：从原到期时间算起
        long base = currentExpireTime != null && currentExpireTime.after(now)
                ? currentExpireTime.getTime()
                : now.getTime();
        return new Date(base + durationDays * 24L * 60 * 60 * 1000);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public VipGrantResult grantVip(Long userId, int durationDays, Date now) {
        ThrowUtils.throwIf(userId == null, ErrorCode.PARAMS_ERROR, "用户 ID 不能为空");
        User user = userMapper.selectByIdForUpdate(userId);
        ThrowUtils.throwIf(user == null, ErrorCode.NOT_FOUND_ERROR, "用户不存在");

        Date before = user.getVipExpireTime();
        Date after = calculateExpireTime(before, now, durationDays);

        UpdateWrapper<User> updateWrapper = new UpdateWrapper<>();
        updateWrapper.eq("id", userId).set("vipExpireTime", after);
        // 管理员只延长到期时间，不改角色
        if (!UserRoleEnum.ADMIN.getValue().equals(user.getUserRole())) {
            updateWrapper.set("userRole", UserRoleEnum.VIP.getValue());
        }
        userMapper.update(null, updateWrapper);
        return new VipGrantResult(before, after);
    }
}
