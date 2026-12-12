package com.yunyoucloud.license.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.util.Objects;

/**
 * 许可证 SDK 配置。
 */
@ConfigurationProperties("yunyou.license")
public class LicenseProperties {

    /**
     * 默认心跳间隔，单位为秒。
     */
    static final int DEFAULT_HEARTBEAT_INTERVAL_SECONDS = 60;

    /**
     * 当前运行模式，默认优先从授权服务获取许可证。
     */
    private LicenseMode mode = LicenseMode.HYBRID;

    /**
     * 许可证服务地址。
     */
    private String server = "http://license.yunyoucloud.local:18888";

    /**
     * 产品编码。
     */
    private String productCode;

    /**
     * 产品版本。
     */
    private String version = "1.0.0";

    /**
     * 授权码。
     */
    private String authorizationCode;

    /**
     * 部署实例的稳定硬件指纹，用于激活和心跳请求。
     */
    private String hardwareFingerprint;

    /**
     * 许可证文件路径。
     */
    private Path licenseFile = Path.of("license_code/LICENSE");

    /**
     * 由部署方提供的许可证签发公钥文件路径。
     */
    private Path publicKeyFile;

    /**
     * 心跳间隔配置值。
     */
    private int heartbeatIntervalSeconds = DEFAULT_HEARTBEAT_INTERVAL_SECONDS;

    /**
     * 是否启用心跳。
     */
    private boolean heartbeatEnabled = true;

    /**
     * 获取运行模式。
     */
    public LicenseMode getMode() {
        return mode;
    }

    /**
     * 设置运行模式。
     */
    public void setMode(final LicenseMode mode) {
        this.mode = Objects.requireNonNull(mode, "许可证运行模式不能为空");
    }

    /**
     * 获取许可证服务地址。
     */
    public String getServer() {
        return server;
    }

    /**
     * 设置许可证服务地址。
     */
    public void setServer(final String server) {
        this.server = server;
    }

    /**
     * 获取产品编码。
     */
    public String getProductCode() {
        return productCode;
    }

    /**
     * 设置产品编码。
     */
    public void setProductCode(final String productCode) {
        this.productCode = productCode;
    }

    /**
     * 获取产品版本。
     */
    public String getVersion() {
        return version;
    }

    /**
     * 设置产品版本。
     */
    public void setVersion(final String version) {
        this.version = version;
    }

    /**
     * 获取授权码。
     */
    public String getAuthorizationCode() {
        return authorizationCode;
    }

    /**
     * 设置授权码。
     */
    public void setAuthorizationCode(final String authorizationCode) {
        this.authorizationCode = authorizationCode;
    }

    /**
     * 获取部署实例的硬件指纹。
     */
    public String getHardwareFingerprint() {
        return hardwareFingerprint;
    }

    /**
     * 设置部署实例的硬件指纹。
     */
    public void setHardwareFingerprint(final String hardwareFingerprint) {
        this.hardwareFingerprint = hardwareFingerprint;
    }

    /**
     * 获取许可证文件路径。
     */
    public Path getLicenseFile() {
        return licenseFile;
    }

    /**
     * 设置许可证文件路径。
     */
    public void setLicenseFile(final Path licenseFile) {
        this.licenseFile = licenseFile;
    }

    /**
     * 获取许可证签发公钥文件路径。
     */
    public Path getPublicKeyFile() {
        return publicKeyFile;
    }

    /**
     * 设置许可证签发公钥文件路径。
     */
    public void setPublicKeyFile(final Path publicKeyFile) {
        this.publicKeyFile = publicKeyFile;
    }

    /**
     * 获取心跳间隔配置值。
     */
    public int getHeartbeatIntervalSeconds() {
        return heartbeatIntervalSeconds;
    }

    /**
     * 设置心跳间隔配置值。
     */
    public void setHeartbeatIntervalSeconds(final int heartbeatIntervalSeconds) {
        this.heartbeatIntervalSeconds = heartbeatIntervalSeconds;
    }

    /**
     * 判断是否启用心跳。
     */
    public boolean isHeartbeatEnabled() {
        return heartbeatEnabled;
    }

    /**
     * 设置是否启用心跳。
     */
    public void setHeartbeatEnabled(final boolean heartbeatEnabled) {
        this.heartbeatEnabled = heartbeatEnabled;
    }
}
