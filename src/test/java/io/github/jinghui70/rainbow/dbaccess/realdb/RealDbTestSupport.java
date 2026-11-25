package io.github.jinghui70.rainbow.dbaccess.realdb;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.jinghui70.rainbow.dbaccess.Dba;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.NonNull;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * 真库集成测试基类。
 * <p>
 * 这些测试要求本机（或可达的主机）存在真实数据库，因此默认<b>不</b>在 {@code mvn test} 中运行：
 * 全部子类带 {@code @Tag("real-db")}，surefire 默认排除该 tag，需要显式启用：
 * <pre>
 * mvn test -Preal-db
 * </pre>
 * <p>
 * 连接信息通过系统属性提供，未设置时使用本机开发库的默认值：
 * <pre>
 * mvn test -Preal-db                                            # 默认 MySQL
 * mvn test -Preal-db -Drealdb.url=... -Drealdb.user=... -Drealdb.password=...
 * </pre>
 * <p>
 * 驱动用反射加载，因此<b>测试代码不依赖任何驱动 jar</b>，pom 里无需引入 MySQL/Oracle 驱动；
 * 运行时把驱动放到类路径即可。
 * <p>
 * 测试表统一用 {@link #TABLE_PREFIX} 前缀，每个用例自行清理，不会碰业务表。
 *
 * @author lijinghui
 */
public abstract class RealDbTestSupport {

    /** 测试表统一前缀，避免与业务表重名 */
    protected static final String TABLE_PREFIX = "ZZ_IT_";

    /** 被测的 Dba，子类直接用 */
    protected static Dba dba;

    /** 连接池；测试结束后关闭 */
    private static HikariDataSource dataSource;

    /** 通过系统属性选择目标库；未指定 url 时默认 MySQL */
    private static String url() {
        return System.getProperty("realdb.url", "jdbc:mysql://127.0.0.1:3306/frs"
                + "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=Asia/Shanghai");
    }

    private static String user() {
        return System.getProperty("realdb.user", "root");
    }

    private static String password() {
        return System.getProperty("realdb.password", "");
    }

    /**
     * 按 url 推断驱动类名。
     * <p>
     * 用反射加载，编译期不依赖驱动。url 里认不出驱动时返回 {@code null}，交由 JDBC 4 的
     * ServiceLoader 机制自动发现。
     *
     * @param url JDBC url
     * @return 驱动类名，认不出返回 {@code null}
     */
    private static String driverFor(String url) {
        if (url.startsWith("jdbc:mysql:")) return "com.mysql.cj.jdbc.Driver";
        if (url.startsWith("jdbc:oracle:")) return "oracle.jdbc.OracleDriver";
        if (url.startsWith("jdbc:postgresql:")) return "org.postgresql.Driver";
        if (url.startsWith("jdbc:sqlserver:")) return "com.microsoft.sqlserver.jdbc.SQLServerDriver";
        if (url.startsWith("jdbc:h2:")) return "org.h2.Driver";
        return null;
    }

    @BeforeAll
    static void connect() {
        String url = url();
        String driver = driverFor(url);
        if (driver != null) {
            try {
                Class.forName(driver);
            } catch (ClassNotFoundException e) {
                fail("缺少 JDBC 驱动 " + driver + "，请把驱动加入测试类路径，或指定 -Drealdb.driverJar=<jar 路径>", e);
            }
        }
        // 先单独试连一次，给出比连接池更直白的失败信息
        try {
            DriverManager.getConnection(url, user(), password()).close();
        } catch (SQLException e) {
            fail("连不上 " + url + "，请检查 realdb.url/user/password，或启动对应数据库", e);
        }

        HikariConfig config = new HikariConfig();
        if (driver != null) config.setDriverClassName(driver);
        config.setJdbcUrl(url);
        config.setUsername(user());
        config.setPassword(password());
        // 测试场景并发很低，池子开小一点即可，主要目的是复用连接
        config.setMaximumPoolSize(2);
        config.setPoolName("real-db-test");
        dataSource = new HikariDataSource(config);

        try {
            dataSource.getConnection().close();
        } catch (SQLException e) {
            dataSource.close();
            fail("连接池无法取到连接: " + e.getMessage(), e);
        }
        dba = new Dba(dataSource);
    }

    @AfterAll
    static void disconnect() {
        dba = null;
        if (dataSource != null) {
            dataSource.close();
            dataSource = null;
        }
    }

    /**
     * 清理指定名字的测试对象。
     * <p>
     * 同时尝试 {@code dropView} 和 {@code dropTable}：同一个名字可能在某个用例里是视图、
     * 在另一个用例里是表，而 {@code DROP TABLE} 删不掉视图（MySQL/Oracle 都如此）。
     * 顺序上先视图后表，避免视图依赖导致表删不掉。
     *
     * @param names 对象名
     */
    protected static void dropQuietly(String... names) {
        for (String name : names) {
            try {
                dba.dropView(name);
            } catch (Exception ignored) {
                // 不是视图，或已不存在
            }
            try {
                dba.dropTable(name);
            } catch (Exception ignored) {
                // 不是表，或已不存在
            }
        }
    }

    /**
     * 构造一个「不支持 {@code DROP ... IF EXISTS}」的 Dba，用于覆盖回退分支。
     * <p>
     * 新型数据库（如 Oracle 23ai+）已经支持 {@code IF EXISTS}，光靠真库跑不到回退逻辑。
     * 这里包装 JdbcTemplate，让含 {@code IF EXISTS} 的语句必然抛语法错，
     * 从而在真库上验证回退语句本身是否可执行、语义是否正确。
     *
     * @return 走回退分支的 Dba
     */
    protected static Dba dbaWithoutIfExists() {
        JdbcTemplate fallback = new JdbcTemplate(dataSource) {
            @Override
            public void execute(@NonNull String sql) {
                if (sql.contains("IF EXISTS")) {
                    throw new BadSqlGrammarException("drop", sql,
                            new SQLException("simulated: IF EXISTS not supported"));
                }
                super.execute(sql);
            }
        };
        return new Dba(fallback, dba.getTransactionTemplate());
    }

    /**
     * 判断当前库是否原生支持 {@code DROP TABLE IF EXISTS}。
     *
     * @return 支持返回 {@code true}
     */
    protected static boolean supportsIfExists() {
        try {
            dba.getJdbcTemplate().execute("DROP TABLE IF EXISTS " + TABLE_PREFIX + "PROBE_IF");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 读取当前连接上该表的列元数据，用于断言类型是否保真。
     * <p>
     * 复用 {@link #dba} 的数据源而不是新建连接，避免连接累积把数据库的会话数打满
     * （Oracle 上表现为 ORA-12516）。
     *
     * @param table 表名
     * @return 每列一行：{@code 列名|类型名|precision|scale}
     * @throws SQLException 读取失败
     */
    protected static List<String> describe(String table) throws SQLException {
        return dba.getJdbcTemplate().execute((org.springframework.jdbc.core.ConnectionCallback<List<String>>) conn -> {
            try (var st = conn.createStatement();
                 var rs = st.executeQuery("SELECT * FROM " + table + " WHERE 1 = 0")) {
                var meta = rs.getMetaData();
                List<String> result = new java.util.ArrayList<>();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    result.add(meta.getColumnLabel(i) + "|" + meta.getColumnTypeName(i)
                            + "|" + meta.getPrecision(i) + "|" + meta.getScale(i));
                }
                return result;
            }
        });
    }
}
