package com.campus.contest.module.system.crypto;

import com.campus.contest.config.SysUserEmailMybatisConfig;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.sql.ResultSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EncryptedEmailTypeHandlerTest {

    private final EmailFieldCryptoService crypto = com.campus.contest.support.EmailFieldTestSupport.crypto();
    private final EncryptedEmailTypeHandler handler = new EncryptedEmailTypeHandler(crypto);

    @Test
    void setNonNullParameterEncryptsEmail() throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);

        handler.setNonNullParameter(statement, 2, "student@example.edu", JdbcType.VARCHAR);

        org.mockito.ArgumentCaptor<String> captor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(statement).setString(eq(2), captor.capture());
        assertThat(captor.getValue()).startsWith("v1:");
        assertThat(crypto.decrypt(captor.getValue())).isEqualTo("student@example.edu");
    }

    @Test
    void getNullableResultDecryptsAndKeepsNull() throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("email"))
                .thenReturn(crypto.encrypt("student@example.edu"), (String) null);

        assertThat(handler.getNullableResult(resultSet, "email"))
                .isEqualTo("student@example.edu");
        assertThat(handler.getNullableResult(resultSet, "email")).isNull();
    }

    @Test
    void getNullableResultRejectsPlaintextLegacyValue() throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("email")).thenReturn("student@example.edu");

        assertThatThrownBy(() -> handler.getNullableResult(resultSet, "email"))
                .isInstanceOf(EmailFieldCryptoException.class);
    }

    @Test
    void customizerRegistersSpringManagedHandlerForTableFieldResolution() {
        SysUserEmailMybatisConfig config = new SysUserEmailMybatisConfig(crypto);
        MybatisConfiguration configuration = new MybatisConfiguration();

        config.sysUserEmailTypeHandlerCustomizer().customize(configuration);

        assertThat(configuration.getTypeHandlerRegistry()
                .getMappingTypeHandler(EncryptedEmailTypeHandler.class))
                .isInstanceOf(EncryptedEmailTypeHandler.class);
        assertThat(configuration.getTypeHandlerRegistry().getTypeHandler(String.class))
                .isNotInstanceOf(EncryptedEmailTypeHandler.class);
    }
}
