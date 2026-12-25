package com.nuocao.core.config;

import com.mybatisflex.core.audit.AuditManager;
import com.mybatisflex.core.audit.ConsoleMessageCollector;
import com.zaxxer.hikari.HikariDataSource;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Condition;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Inject;

import javax.sql.DataSource;

/**
 * @author noear 2022/10/7 created
 */
@Configuration
public class DataSourceConfigure {

    private static final String MYBATIS_FLEX_GLOBAL_CONFIG_LOG_ENABLED = "mybatis-flex.globalConfig.logEnabled";

    @Bean(name = "nuoao", typed = true)
    public DataSource master(@Inject("${nuocao.datasource.dynamic.master}") HikariDataSource ds) {
        // native 镜像的默认字符集在构建期确定（中文 Windows 下为 GB18030），app.yml 里的
        // file.encoding 在 native 运行期不生效，MySQL 驱动会按 GB18030 建立会话，
        // 导致中文写入（如 sys_mfa_event.detail）报 Incorrect string value。
        // 这里在驱动层直接固定字符集，不再依赖 JVM 默认值。
        ds.addDataSourceProperty("characterEncoding", "UTF-8");
        ds.addDataSourceProperty("connectionCollation", "utf8mb4_general_ci");
        // 是否打印sql
        Boolean logEnabled = Solon.cfg().getBool(MYBATIS_FLEX_GLOBAL_CONFIG_LOG_ENABLED, false);
        if (logEnabled) {
            AuditManager.setAuditEnable(true);
            ConsoleMessageCollector consoleMessageCollector = new ConsoleMessageCollector();
            AuditManager.setMessageCollector(consoleMessageCollector);
        }
        return ds;
    }

    /**
     * AI 独立 PG 库。
     * <p>
     * 只在 nuocao.ai.enabled=true 时注册：HikariCP 在启动时就建连，
     * PG 不可用会导致整个应用启动失败。关闭时连这个 Bean 都不存在，
     * 也就不会有任何连接尝试。
     */
    @Bean(name = "ai")
    @Condition(onExpression = "${nuocao.ai.enabled:false}")
    public DataSource ai(@Inject("${nuocao.datasource.dynamic.ai}") HikariDataSource ds) {
        ds.addDataSourceProperty("reWriteBatchedInserts", "true");
        // PG 的 jsonb 列不接受 varchar 参数，让驱动按服务端推断类型
        ds.addDataSourceProperty("stringtype", "unspecified");
        return ds;
    }

}
