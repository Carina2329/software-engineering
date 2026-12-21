package com.campus.contest.common.crypto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * AES-GCM 字段级密文传输结构：iv 与 ciphertext 均为 Base64 编码。
 */
public record EncryptedPayload(
        @JsonProperty("iv") String iv,
        @JsonProperty("ciphertext") String ciphertext
) {
}
