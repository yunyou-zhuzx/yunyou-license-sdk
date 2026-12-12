package com.yunyoucloud.license.exception;

/**
 * 授权服务已撤销当前许可证。
 */
public final class LicenseRevokedException extends LicenseException {

    /**
     * 创建许可证撤销异常。
     */
    public LicenseRevokedException() {
        super("许可证已被撤销");
    }
}
