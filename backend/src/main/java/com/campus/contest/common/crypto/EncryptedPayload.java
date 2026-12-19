package com.campus.contest.common.crypto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record EncryptedPayload(
        @JsonProperty("iv") String iv,
        @JsonProperty("ciphertext") String ciphertext
) {
}
