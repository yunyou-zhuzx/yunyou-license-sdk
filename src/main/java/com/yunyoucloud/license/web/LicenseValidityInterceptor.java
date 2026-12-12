package com.yunyoucloud.license.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunyoucloud.license.config.LicenseAutoConfiguration.LicenseManager;
import com.yunyoucloud.license.exception.LicenseException;
import com.yunyoucloud.license.exception.LicenseRevokedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 在 Spring MVC 请求进入控制器前校验许可证有效期。
 */
public final class LicenseValidityInterceptor implements HandlerInterceptor {

    /**
     * 提供当前许可证及其有效期校验。
     */
    private final LicenseManager licenseManager;

    /**
     * 用于序列化请求被拒绝时的响应。
     */
    private final ObjectMapper objectMapper;

    /**
     * 创建许可证有效期拦截器。
     */
    public LicenseValidityInterceptor(final LicenseManager licenseManager, final ObjectMapper objectMapper) {
        this.licenseManager = licenseManager;
        this.objectMapper = objectMapper;
    }

    /**
     * 校验未通过时直接返回禁止访问的 JSON 响应。
     */
    @Override
    public boolean preHandle(
        final HttpServletRequest request,
        final HttpServletResponse response,
        final Object handler
    ) throws IOException {
        try {
            licenseManager.validate();
            return true;
        } catch (final LicenseException exception) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            final boolean revoked = exception instanceof LicenseRevokedException;
            objectMapper.writeValue(response.getWriter(), Map.of(
                "code", revoked ? "LICENSE_REVOKED" : "LICENSE_INVALID",
                "message", revoked ? "许可证已被撤销" : "许可证无效或已到期"
            ));
            return false;
        }
    }
}
