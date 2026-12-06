package com.xcw.picturebackend.security;

import com.xcw.picturebackend.config.SecurityProtectionProperties;
import com.xcw.picturebackend.exception.BusinessException;
import com.xcw.picturebackend.exception.ErrorCode;
import com.xcw.picturebackend.manager.RateLimitManager;
import com.xcw.picturebackend.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 安全拦截器：支付回调的 UA 与限流豁免
 */
class SecurityProtectionInterceptorTest {

    private SecurityProtectionProperties properties;

    private RateLimitManager rateLimitManager;

    private SecurityProtectionInterceptor interceptor;

    private HandlerMethod handler;

    @BeforeEach
    void setUp() {
        properties = new SecurityProtectionProperties();
        rateLimitManager = mock(RateLimitManager.class);
        interceptor = new SecurityProtectionInterceptor(
                properties,
                mock(RequestIpResolver.class),
                mock(RequestSignatureService.class),
                mock(SecurityAlertService.class),
                rateLimitManager,
                mock(StringRedisTemplate.class),
                mock(UserService.class));
        handler = mock(HandlerMethod.class);
    }

    @Test
    @DisplayName("空 UA 访问回调路径能通过，且不计入限流")
    void notifyPathExemptFromCrawlerAndRateLimit() {
        properties.getCrawler().getExcludePathPrefixes().add("/api/pay/alipay/notify");
        properties.getRateLimit().getExcludePathPrefixes().add("/api/pay/alipay/notify");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/pay/alipay/notify");

        boolean passed = interceptor.preHandle(request, new MockHttpServletResponse(), handler);

        assertTrue(passed);
        verify(rateLimitManager, never()).checkRouteUserIpRateLimit(
                anyString(), anyString(), anyString(), anyInt(), anyInt(), anyBoolean());
    }

    @Test
    @DisplayName("空 UA 访问其他路径仍被拦截")
    void emptyUserAgentBlockedElsewhere() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/user/get/vo");

        BusinessException e = assertThrows(BusinessException.class,
                () -> interceptor.preHandle(request, new MockHttpServletResponse(), handler));

        assertEquals(ErrorCode.FORBIDDEN_ERROR.getCode(), e.getCode());
    }
}
