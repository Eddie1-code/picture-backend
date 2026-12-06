package com.xcw.picturebackend.service;

import java.util.Date;

/**
 * 会员开通结果：开通前后的到期时间，用于回写订单核对天数是否叠加正确。
 */
public class VipGrantResult {

    private final Date before;

    private final Date after;

    public VipGrantResult(Date before, Date after) {
        this.before = before;
        this.after = after;
    }

    public Date getBefore() {
        return before;
    }

    public Date getAfter() {
        return after;
    }
}
