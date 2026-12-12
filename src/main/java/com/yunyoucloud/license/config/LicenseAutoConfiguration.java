package com.yunyoucloud.license.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunyoucloud.license.client.LicenseClient;
import com.yunyoucloud.license.exception.LicenseException;
import com.yunyoucloud.license.model.LicenseDocument;
import com.yunyoucloud.license.web.LicenseValidityInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.servlet.handler.MappedInterceptor;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;

/**
 * 注册许可证 SDK 所需的组件并开启心跳调度。
 */
@EnableConfigurationProperties(LicenseProperties.class)
@Import({
    LicenseAutoConfiguration.HeartbeatConfiguration.class,
    LicenseAutoConfiguration.LicenseWebConfiguration.class
})
public class LicenseAutoConfiguration {

    /**
     * 记录许可证初始化和心跳失败的原因。
     */
    private static final Logger LOGGER = LoggerFactory.getLogger(LicenseAutoConfiguration.class);

    /**
     * 注册许可证客户端。
     */
    @Bean
    public LicenseClient licenseClient(
        final ObjectProvider<RestClient.Builder> restClientBuilders,
        final LicenseProperties properties,
        final ObjectMapper objectMapper
    ) {
        final RestClient.Builder restClientBuilder = properties.getMode() == LicenseMode.OFFLINE
            ? null
            : restClientBuilders.getObject();
        try {
            return new LicenseClient(restClientBuilder, properties, objectMapper);
        } catch (final LicenseException exception) {
            LOGGER.error("许可证客户端初始化失败，模式={}，原因={}", properties.getMode(), describeFailure(exception));
            throw exception;
        }
    }

    /**
     * 注册许可证管理器。
     */
    @Bean(initMethod = "initialize")
    public LicenseManager licenseManager(final LicenseClient licenseClient, final LicenseProperties properties) {
        return new LicenseManager(licenseClient, properties);
    }

    /**
     * 仅在 Servlet Web 应用中注册 Spring MVC 全局许可证拦截器。
     */
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class LicenseWebConfiguration {

        /**
         * 对 Spring MVC 映射的请求执行许可证校验。
         */
        @Bean
        MappedInterceptor yunyouLicenseInterceptor(
            final LicenseManager licenseManager,
            final ObjectMapper objectMapper
        ) {
            return new MappedInterceptor(null, new LicenseValidityInterceptor(licenseManager, objectMapper));
        }
    }

    /**
     * 在联网模式且心跳启用时注册定时任务。
     */
    @Conditional(NetworkModeCondition.class)
    @ConditionalOnProperty(
        prefix = "yunyou.license",
        name = "heartbeat-enabled",
        havingValue = "true",
        matchIfMissing = true
    )
    @EnableScheduling
    static class HeartbeatConfiguration {

        /**
         * 负责发送心跳的许可证管理器。
         */
        private final LicenseManager licenseManager;

        /**
         * 创建心跳调度器。
         */
        HeartbeatConfiguration(final LicenseManager licenseManager) {
            this.licenseManager = licenseManager;
        }

        /**
         * 按秒配置的间隔发送心跳。
         */
        @Scheduled(
            fixedDelayString = "${yunyou.license.heartbeat-interval-seconds:"
                + LicenseProperties.DEFAULT_HEARTBEAT_INTERVAL_SECONDS + "}",
            timeUnit = TimeUnit.SECONDS
        )
        public void sendHeartbeat() {
            licenseManager.heartbeat();
        }
    }

    /**
     * 根据绑定后的运行模式判断是否注册联网任务。
     */
    static class NetworkModeCondition implements Condition {

        /**
         * 判断当前模式是否允许启动联网任务。
         */
        @Override
        public boolean matches(final ConditionContext context, final AnnotatedTypeMetadata metadata) {
            final LicenseMode mode = Binder.get(context.getEnvironment())
                .bind("yunyou.license.mode", LicenseMode.class)
                .orElse(LicenseMode.HYBRID);
            return mode != LicenseMode.OFFLINE;
        }
    }

    /**
     * 管理当前许可证并按配置发送心跳。
     */
    public static class LicenseManager {

        /**
         * 处理许可证服务请求和文件读写的客户端。
         */
        private final LicenseClient licenseClient;

        /**
         * 许可证 SDK 配置。
         */
        private final LicenseProperties properties;

        /**
         * 创建许可证管理器。
         */
        LicenseManager(final LicenseClient licenseClient, final LicenseProperties properties) {
            this.licenseClient = licenseClient;
            this.properties = properties;
        }

        /**
         * 激活许可证并更新内存缓存。
         */
        public LicenseDocument activate() {
            return licenseClient.activate();
        }

        /**
         * 获取当前许可证，缓存为空时按运行模式加载。
         */
        public LicenseDocument validate() {
            final LicenseDocument cachedDocument = licenseClient.currentLicense();
            return Objects.nonNull(cachedDocument) ? cachedDocument : licenseClient.validate();
        }

        /**
         * 判断许可证是否将指定功能显式设置为布尔值 true。
         */
        public boolean hasFeature(final String featureKey) {
            if (!StringUtils.hasText(featureKey)) {
                return false;
            }
            final Map<String, Object> featureConfig = validate().featureConfig();
            return Objects.nonNull(featureConfig) && Objects.equals(Boolean.TRUE, featureConfig.get(featureKey));
        }

        /**
         * 在执行业务操作前检查授权，功能未授权时抛出异常。
         */
        public void requireFeature(final String featureKey) {
            if (!hasFeature(featureKey)) {
                throw new LicenseException("许可证未授权功能: " + featureKey);
            }
        }

        /**
         * 在心跳启用时发送请求，请求失败后由下一次调度继续发送。
         */
        public void heartbeat() {
            if (!properties.isHeartbeatEnabled() || properties.getMode() == LicenseMode.OFFLINE) {
                return;
            }

            try {
                licenseClient.heartbeat();
            } catch (final LicenseException | IllegalArgumentException exception) {
                LOGGER.warn("许可证心跳处理失败，模式={}，原因={}", properties.getMode(), describeFailure(exception));
            }
        }

        /**
         * 在应用启动时按运行模式加载许可证。
         */
        void initialize() {
            try {
                licenseClient.validate();
            } catch (final LicenseException exception) {
                LOGGER.error("许可证加载失败，模式={}，原因={}", properties.getMode(), describeFailure(exception));
                throw exception;
            }
        }
    }

    /**
     * 提取异常链中的诊断信息，避免记录授权服务响应体或许可证内容。
     */
    private static String describeFailure(final Throwable failure) {
        final StringJoiner causes = new StringJoiner(" -> ");
        for (Throwable cause = failure; Objects.nonNull(cause); cause = cause.getCause()) {
            if (cause instanceof RestClientResponseException response) {
                causes.add("HTTP " + response.getStatusCode().value());
                break;
            }
            if (cause instanceof JsonProcessingException json) {
                final var location = json.getLocation();
                causes.add(Objects.isNull(location)
                    ? "许可证或服务响应的 JSON 格式无效"
                    : "JSON 格式无效，行 " + location.getLineNr() + "，列 " + location.getColumnNr());
                break;
            }
            if ((cause instanceof LicenseException || cause instanceof IOException)
                && StringUtils.hasText(cause.getMessage())) {
                causes.add(cause.getClass().getSimpleName() + " " + cause.getMessage());
            } else {
                causes.add(cause.getClass().getSimpleName());
            }
        }
        return causes.toString();
    }
}
