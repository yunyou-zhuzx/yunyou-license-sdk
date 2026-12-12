package com.yunyoucloud.license.config;

/**
 * 许可证 SDK 的运行模式。
 */
public enum LicenseMode {

    /**
     * 从本地文件读取许可证。
     */
    OFFLINE,

    /**
     * 通过授权服务获取许可证并保存在内存中。
     */
    ONLINE,

    /**
     * 优先从授权服务获取许可证，服务不可用时读取有效的本地许可证。
     */
    HYBRID
}
