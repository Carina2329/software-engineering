package com.campus.contest.module.system.crypto;

/**
 * 数据库敏感字段加解密异常：邮箱密文损坏、密钥缺失或 HMAC 盲索引计算失败时抛出。
 */
public class EmailFieldCryptoException extends RuntimeException {

    public EmailFieldCryptoException(String message) {
        super(message);
    }
}
