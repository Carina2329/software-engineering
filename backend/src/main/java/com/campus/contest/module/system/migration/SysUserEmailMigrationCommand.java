package com.campus.contest.module.system.migration;

import com.campus.contest.module.system.crypto.EmailFieldCryptoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * sys_user.email 加密迁移命令。
 *
 * <p>运行方式（在 backend 目录）：</p>
 * <pre>
 * mvn -B -Dmaven.test.skip=true spring-boot:run \
 *   -Dspring-boot.run.main-class=com.campus.contest.module.system.migration.SysUserEmailMigrationCommand \
 *   -Dspring-boot.run.arguments=encrypt
 * </pre>
 *
 * <p>数据库连接从 SPRING_DATASOURCE_URL（或 MYSQL_URL）等环境变量读取；
 * DB_FIELD_EMAIL_ENCRYPT_KEY 和 DB_FIELD_EMAIL_INDEX_KEY 只从环境变量读取。</p>
 */
public final class SysUserEmailMigrationCommand {

    private static final Logger LOG =
            LoggerFactory.getLogger(SysUserEmailMigrationCommand.class);
    private static final int BATCH_SIZE = 200;
    private static final Set<String> MODES = Set.of("encrypt", "verify", "rollback");

    private SysUserEmailMigrationCommand() {
    }

    public static void main(String[] args) {
        SysUserEmailMigrationService.MigrationLog log =
                (batch, count, userId, result) -> LOG.info(
                        "batch={} count={} userId={} result={}",
                        batch,
                        count,
                        userId == null ? "-" : userId,
                        result
                );
        int exitCode = run(args, System.getenv(), log);
        System.exit(exitCode);
    }

    static int run(
            String[] args,
            Map<String, String> environment,
            SysUserEmailMigrationService.MigrationLog log
    ) {
        if (args == null || args.length != 1) {
            printUsage();
            return 2;
        }
        String mode = args[0] == null ? "" : args[0].trim().toLowerCase(Locale.ROOT);
        if (!MODES.contains(mode)) {
            printUsage();
            return 2;
        }

        try {
            String url = firstNonBlank(
                    environment.get("SPRING_DATASOURCE_URL"),
                    environment.get("MYSQL_URL")
            );
            if (url == null) {
                throw new IllegalStateException("缺少数据源 URL");
            }
            String username = firstNonBlank(
                    environment.get("SPRING_DATASOURCE_USERNAME"),
                    environment.get("MYSQL_USERNAME")
            );
            if (username == null) {
                username = "root";
            }
            String password = firstNonBlank(
                    environment.get("SPRING_DATASOURCE_PASSWORD"),
                    environment.get("MYSQL_PASSWORD")
            );
            if (password == null) {
                password = "";
            }

            EmailFieldCryptoService cryptoService = EmailFieldCryptoService.forKeys(
                    environment.get(EmailFieldCryptoService.ENCRYPT_KEY_ENV),
                    environment.get(EmailFieldCryptoService.INDEX_KEY_ENV)
            );

            DriverManagerDataSource dataSource = new DriverManagerDataSource();
            dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
            dataSource.setUrl(url);
            dataSource.setUsername(username);
            dataSource.setPassword(password);

            SysUserEmailMigrationService service = new SysUserEmailMigrationService(
                    new JdbcTemplate(dataSource),
                    new DataSourceTransactionManager(dataSource),
                    cryptoService,
                    BATCH_SIZE,
                    log
            );

            SysUserEmailMigrationService.Result result = switch (mode) {
                case "encrypt" -> service.encrypt();
                case "verify" -> service.verify();
                case "rollback" -> service.rollback();
                default -> throw new IllegalArgumentException("unsupported mode");
            };
            return result.success() ? 0 : 1;
        } catch (RuntimeException exception) {
            log.record(0, 0, null, "CONFIG_ERROR");
            return 1;
        }
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static void printUsage() {
        System.err.println("Usage: SysUserEmailMigrationCommand <encrypt|verify|rollback>");
    }
}
