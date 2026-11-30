package com.xcw.picturebackend.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.xcw.picturebackend.exception.ErrorCode;
import com.xcw.picturebackend.exception.ThrowUtils;
import com.xcw.picturebackend.mapper.UserMapper;
import com.xcw.picturebackend.model.entity.User;
import com.xcw.picturebackend.model.enums.UserRoleEnum;
import com.xcw.picturebackend.service.VipMembershipService;
import org.springframework.stereotype.Service;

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
}
