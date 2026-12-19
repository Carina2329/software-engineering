package com.campus.contest.module.system.crypto;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * MyBatis-Plus 字段类型处理器：只用于 sys_user.email 的透明加解密。
 */
public class EncryptedEmailTypeHandler extends BaseTypeHandler<String> {

    private final EmailFieldCryptoService cryptoService;

    public EncryptedEmailTypeHandler(EmailFieldCryptoService cryptoService) {
        this.cryptoService = Objects.requireNonNull(cryptoService, "cryptoService");
    }

    @Override
    public void setNonNullParameter(
            PreparedStatement ps,
            int i,
            String parameter,
            JdbcType jdbcType
    ) throws SQLException {
        ps.setString(i, cryptoService.encrypt(parameter));
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return decryptNullable(rs.getString(columnName));
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return decryptNullable(rs.getString(columnIndex));
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return decryptNullable(cs.getString(columnIndex));
    }

    private String decryptNullable(String value) {
        return value == null ? null : cryptoService.decrypt(value);
    }
}
