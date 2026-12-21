package com.campus.contest.common.crypto;

/**
 * 请求参数字段加解密异常：密文格式错误、密钥不合法或认证标签校验失败时抛出。
 */
public class PayloadCryptoException extends RuntimeException {

    public PayloadCryptoException(String message) {
        super(message);
    }
}
