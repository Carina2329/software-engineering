package com.campus.contest.module.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.campus.contest.config.SysUserEmailMybatisConfig;
import com.campus.contest.module.system.crypto.EmailFieldCryptoService;
import com.campus.contest.module.system.entity.SysUserDO;
import com.campus.contest.module.system.mapper.SysUserMapper;
import com.campus.contest.support.EmailFieldTestSupport;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 用户名和邮箱密文/盲索引用户查询。
 *
 * <p>验证方式：JUnit 5 + Mockito + AssertJ，覆盖对应业务规则、边界条件与异常分支。</p>
 */
class AuthUserLookupServiceTest {

    @BeforeAll
    static void initializeTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        new SysUserEmailMybatisConfig(EmailFieldTestSupport.crypto())
                .sysUserEmailTypeHandlerCustomizer()
                .customize(configuration);
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(configuration, "");
        TableInfoHelper.initTableInfo(assistant, SysUserDO.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findByEmailQueriesBlindIndexInsteadOfPlaintextEmail() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        EmailFieldCryptoService crypto = EmailFieldTestSupport.crypto();
        SysUserDO user = new SysUserDO();
        user.setId(18L);
        user.setEmail("student@example.edu");
        when(userMapper.selectOne(any())).thenReturn(user);
        AuthUserLookupService service = new AuthUserLookupService(userMapper, crypto);

        Optional<SysUserDO> result = service.findByEmail("  Student@Example.EDU  ");

        assertThat(result).containsSame(user);
        ArgumentCaptor<Wrapper<SysUserDO>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userMapper).selectOne(captor.capture());
        Wrapper<SysUserDO> wrapper = captor.getValue();
        String sql = wrapper.getSqlSegment();
        assertThat(sql).contains("email_hash");
        assertThat(sql).doesNotContain("email =");
        assertThat(wrapper).isInstanceOf(LambdaQueryWrapper.class);
        LambdaQueryWrapper<SysUserDO> lambdaWrapper = (LambdaQueryWrapper<SysUserDO>) wrapper;
        assertThat(lambdaWrapper.getParamNameValuePairs().values())
                .contains(crypto.blindIndex("student@example.edu"))
                .doesNotContain("student@example.edu");
    }

    @Test
    void findByEmailReturnsEmptyWithoutQueryingForBlankEmail() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        AuthUserLookupService service = new AuthUserLookupService(
                userMapper,
                EmailFieldTestSupport.crypto()
        );

        assertThat(service.findByEmail("   ")).isEmpty();
        assertThat(service.findByEmail(null)).isEmpty();
        verifyNoInteractions(userMapper);
    }
}
