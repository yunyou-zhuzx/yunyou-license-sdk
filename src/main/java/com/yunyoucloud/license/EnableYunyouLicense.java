package com.yunyoucloud.license;

import com.yunyoucloud.license.config.LicenseAutoConfiguration;
import org.springframework.context.annotation.Import;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 在 Spring Boot 应用中启用云悠许可证 SDK。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(LicenseAutoConfiguration.class)
public @interface EnableYunyouLicense {
}
