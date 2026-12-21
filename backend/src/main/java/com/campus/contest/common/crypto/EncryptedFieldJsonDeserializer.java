package com.campus.contest.common.crypto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;

/**
 * 在 Jackson 反序列化阶段解密 {@link EncryptedField} 标记字段，
 * 确保明文先进入 DTO，再执行 Bean Validation。
 */
public class EncryptedFieldJsonDeserializer extends JsonDeserializer<String> {

    private final PayloadCryptoService payloadCryptoService;

    public EncryptedFieldJsonDeserializer(PayloadCryptoService payloadCryptoService) {
        this.payloadCryptoService = payloadCryptoService;
    }

    @Override
    public String deserialize(JsonParser parser, DeserializationContext context)
            throws IOException {
        JsonNode payload = parser.getCodec().readTree(parser);
        if (payload == null
                || !payload.isObject()
                || payload.size() != 2
                || !payload.hasNonNull("iv")
                || !payload.hasNonNull("ciphertext")
                || !payload.get("iv").isTextual()
                || !payload.get("ciphertext").isTextual()) {
            throw JsonMappingException.from(
                    parser,
                    "加密字段必须为包含 iv 和 ciphertext 的密文对象"
            );
        }

        try {
            return payloadCryptoService.decrypt(
                    payload.get("iv").textValue(),
                    payload.get("ciphertext").textValue()
            );
        } catch (PayloadCryptoException exception) {
            throw JsonMappingException.from(parser, "加密字段密文校验失败");
        }
    }
}
