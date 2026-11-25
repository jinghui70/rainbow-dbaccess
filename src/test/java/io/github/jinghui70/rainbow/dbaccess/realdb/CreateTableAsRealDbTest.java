package io.github.jinghui70.rainbow.dbaccess.realdb;

import io.github.jinghui70.rainbow.dbaccess.ddl.IndexDef;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CTAS（createTableAs / createTableStructure）的真库测试。
 * <p>
 * CTAS 的实现只用标准 SQL，因此同一套用例可在 MySQL、Oracle、PostgreSQL 等库上跑，
 * 换 {@code -Drealdb.url} 即可。默认不参与 {@code mvn test}，见 {@link RealDbTestSupport}。
 *
 * @author lijinghui
 */
@Tag("real-db")
@DisplayName("真库：CTAS 建表")
class CreateTableAsRealDbTest extends RealDbTestSupport {

    private static final String SRC = TABLE_PREFIX + "SRC";

    /**
     * 每个用例前清一次，保证重复执行不会因上次残留而失败。
     * <p>
     * 清理放在前置而非后置：即使上个用例异常中断、@AfterEach 没跑完，下一个用例仍能正常开始。
     */
    @BeforeEach
    void cleanBefore() {
        cleanupTables();
    }

    @AfterEach
    void cleanAfter() {
        cleanupTables();
    }

    private void cleanupTables() {
        dropQuietly(SRC, TABLE_PREFIX + "T1", TABLE_PREFIX + "T2", TABLE_PREFIX + "T3",
                TABLE_PREFIX + "T4", TABLE_PREFIX + "T5", TABLE_PREFIX + "T6",
                TABLE_PREFIX + "T7", TABLE_PREFIX + "T8", TABLE_PREFIX + "T9");
    }

    /** 建源表：三行数据，覆盖字符串/整数/定点数/日期 */
    private void setupSource() {
        dropQuietly(SRC);
        dba.sql("CREATE TABLE " + SRC
                + " (ID VARCHAR(32) PRIMARY KEY, NAME VARCHAR(64), AGE INT, AMT DECIMAL(12,2))").execute();
        dba.sql("INSERT INTO " + SRC + " VALUES('1','Alice',25,90.50)").execute();
        dba.sql("INSERT INTO " + SRC + " VALUES('2','Bob',30,80.00)").execute();
        dba.sql("INSERT INTO " + SRC + " VALUES('3','Charlie',16,70.00)").execute();
    }

    @Test
    @DisplayName("建表并灌数据")
    void testCreateTableAs() {
        setupSource();
        dba.createTableAs(TABLE_PREFIX + "T1",
                dba.select("ID", "NAME").from(SRC).where("AGE", io.github.jinghui70.rainbow.dbaccess.cnd.Op.GT, 18),
                null);
        assertEquals(2, dba.select().from(TABLE_PREFIX + "T1").count());
    }

    @Test
    @DisplayName("createTableStructure 只建结构")
    void testCreateTableStructure() {
        setupSource();
        dba.createTableStructure(TABLE_PREFIX + "T2", dba.select("ID", "NAME", "AGE").from(SRC), null);
        assertEquals(0, dba.select().from(TABLE_PREFIX + "T2").count());
    }

    @Test
    @DisplayName("主键约束生效")
    void testPrimaryKey() {
        setupSource();
        dba.createTableAs(TABLE_PREFIX + "T3", dba.select("ID", "NAME").from(SRC),
                List.of(IndexDef.primary("ID")));
        assertEquals(3, dba.select().from(TABLE_PREFIX + "T3").count());
        assertThrows(Exception.class,
                () -> dba.sql("INSERT INTO " + TABLE_PREFIX + "T3(ID,NAME) VALUES('1','dup')").execute());
    }

    @Test
    @DisplayName("复合主键：单列可重复、组合唯一")
    void testCompositePrimaryKey() {
        setupSource();
        dba.createTableAs(TABLE_PREFIX + "T4", dba.select("ID", "NAME").from(SRC),
                List.of(IndexDef.primary("ID", "NAME")));
        // ID 相同、NAME 不同可插入
        dba.sql("INSERT INTO " + TABLE_PREFIX + "T4(ID,NAME) VALUES('1','Other')").execute();
        // 组合重复被拒
        assertThrows(Exception.class,
                () -> dba.sql("INSERT INTO " + TABLE_PREFIX + "T4(ID,NAME) VALUES('1','Alice')").execute());
    }

    @Test
    @DisplayName("多个主键直接报错")
    void testMultiplePrimaryKeys() {
        setupSource();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> dba.createTableAs(TABLE_PREFIX + "T5", dba.select("ID", "NAME").from(SRC),
                        List.of(IndexDef.primary("ID"), IndexDef.primary("NAME"))));
        assertTrue(e.getMessage().contains("只能有一个主键"), "实际信息: " + e.getMessage());
    }

    @Test
    @DisplayName("唯一索引约束生效")
    void testUniqueIndex() {
        setupSource();
        dba.createTableAs(TABLE_PREFIX + "T6", dba.select("ID", "NAME").from(SRC),
                List.of(IndexDef.of("IDX_" + TABLE_PREFIX + "T6_ID", "ID"),
                        IndexDef.unique("UQ_" + TABLE_PREFIX + "T6_NAME", "NAME")));
        assertEquals(3, dba.select().from(TABLE_PREFIX + "T6").count());
        // NAME 重复被拒
        assertThrows(Exception.class,
                () -> dba.sql("INSERT INTO " + TABLE_PREFIX + "T6(ID,NAME) VALUES('9','Alice')").execute());
    }

    @Test
    @DisplayName("复杂查询：子查询 + GROUP BY + 聚合 + 参数")
    void testComplexQuery() {
        setupSource();
        dba.createTableAs(TABLE_PREFIX + "T7", dba.sql(
                "SELECT U.AGE, COUNT(*) AS CNT, AVG(U.AMT) AS AVG_AMT"
                        + " FROM (SELECT * FROM " + SRC + " WHERE AGE > ?) U GROUP BY U.AGE")
                .addParam(18), null);
        assertEquals(2, dba.select().from(TABLE_PREFIX + "T7").count());
    }

    @Test
    @DisplayName("列类型按物理类型名保真")
    void testColumnTypesPreserved() throws SQLException {
        setupSource();
        dba.createTableAs(TABLE_PREFIX + "T8", dba.select("ID", "AGE", "AMT").from(SRC), null);
        List<String> orig = describe(SRC);
        List<String> copy = describe(TABLE_PREFIX + "T8");
        // 逐列对比类型名/精度/小数位，列集合是原表的子集
        for (String o : orig) {
            String[] parts = o.split("\\|");
            if (!List.of("ID", "AGE", "AMT").contains(parts[0])) continue;
            String expected = o;
            assertTrue(copy.stream().anyMatch(c -> c.equals(expected)),
                    "列类型未保真: 期望 " + expected + "，实际 " + copy);
        }
    }

    @Test
    @DisplayName("重复列名直接报错")
    void testDuplicateColumns() {
        setupSource();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> dba.createTableAs(TABLE_PREFIX + "T9", dba.sql("SELECT ID, ID FROM " + SRC), null));
        assertTrue(e.getMessage().contains("重复列名"), "实际信息: " + e.getMessage());
    }

    @Test
    @DisplayName("非法表名被拒")
    void testInvalidTableName() {
        setupSource();
        assertThrows(IllegalArgumentException.class,
                () -> dba.createTableAs("T; DROP TABLE " + SRC, dba.select("ID").from(SRC), null));
        // 源表仍在
        assertTrue(dba.exist(SRC));
    }

    @Test
    @DisplayName("清理开头不存在的表不应报错")
    void testDropNonExistent() {
        dropQuietly(TABLE_PREFIX + "NOT_EXIST");
        assertFalse(dba.exist(TABLE_PREFIX + "NOT_EXIST"));
    }
}
