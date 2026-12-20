package com.campus.contest.config;

import com.baomidou.mybatisplus.autoconfigure.ConfigurationCustomizer;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.campus.contest.module.system.crypto.EmailFieldCryptoService;
import com.campus.contest.module.system.crypto.EncryptedEmailTypeHandler;
import lombok.RequiredArgsConstructor;
import org.apache.ibatis.type.TypeHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 注册 sys_user.email 的 MyBatis-Plus TypeHandler 实例。
 *
 * <p>TypeHandler 需要依赖 Spring 管理的 EmailFieldCryptoService，不能用无参反射创建。
 * MyBatis 的 TypeHandlerRegistry 会按类型处理器类缓存实例，这里使用一个不对应任何
 * 实体字段的内部标记类型注册实例，使 @TableField(typeHandler = EncryptedEmailTypeHandler.class)
 * 复用同一个 Spring 管理的处理器，避免修改全局 String 映射。</p>
 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class SysUserEmailMybatisConfig {

    private final EmailFieldCryptoService emailFieldCryptoService;

    @Bean
    public ConfigurationCustomizer sysUserEmailTypeHandlerCustomizer() {
        return configuration -> registerTypeHandler(configuration);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void registerTypeHandler(MybatisConfiguration configuration) {
        TypeHandler handler = new EncryptedEmailTypeHandler(emailFieldCryptoService);
        configuration.getTypeHandlerRegistry().register(
                (Class) EmailTypeHandlerRegistrationKey.class,
                handler
        );
    }

    private static final class EmailTypeHandlerRegistrationKey {
    }
}