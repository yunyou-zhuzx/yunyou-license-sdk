package com.yunyoucloud.license.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 许可证服务返回的文档，也是本地缓存文件的内容格式。
 *
 * @param status 许可证状态
 * @param hardwareFingerprint 硬件指纹
 * @param startDate 生效时间
 * @param endDate 到期时间
 * @param featureConfig 功能配置
 * @param usageLimits 使用限制
 * @param customParameters 自定义参数
 * @param signature 许可证签名
 * @param data 附加数据
 */
public record LicenseDocument(
    String status,
    @JsonProperty("hardware_fingerprint") String hardwareFingerprint,
    @JsonProperty("start_date") OffsetDateTime startDate,
    @JsonProperty("end_date") OffsetDateTime endDate,
    @JsonProperty("feature_config") Map<String, Object> featureConfig,
    @JsonProperty("usage_limits") Map<String, Object> usageLimits,
    @JsonProperty("custom_parameters") Map<String, Object> customParameters,
    String signature,
    Map<String, Object> data
) {

    /**
     * 固定已验签的功能开关，避免调用方修改内存中的授权配置。
     */
    public LicenseDocument {
        if (Objects.nonNull(featureConfig)) {
            featureConfig = Collections.unmodifiableMap(new LinkedHashMap<>(featureConfig));
        }
    }
}
