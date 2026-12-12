package com.yunyoucloud.license.exception;

/**
 * 许可证操作异常。
 */
public class LicenseException extends RuntimeException {

    /**
     * 根据错误消息创建许可证异常。
     */
    public LicenseException(final String message) {
        super(message);
    }

    /**
     * 根据错误消息及原始异常创建许可证异常。
     */
    public LicenseException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
