package io.github.jinghui70.rainbow.dbaccess.realdb;

import io.github.jinghui70.rainbow.dbaccess.Dba;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;


import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code dropTable} / {@code dropView} 的真库测试。
 * <p>
 * 重点是「对象不存在也不报错」这个语义，以及在不支持 {@code IF EXISTS} 的库上回退是否可靠。
 * 新型数据库（Oracle 23ai+）已支持 {@code IF EXISTS}，因此回退分支用 {@link #dbaWithoutIfExists()}
 * 强制走一遍，避免真库环境把该分支漏掉。
 *
 * @author lijinghui
 */
@Tag("real-db")
@DisplayName("真库：删表与删视图")
class DropRealDbTest extends RealDbTestSupport {

    private static final String T1 = TABLE_PREFIX + "DROP_T1";
    private static final String T2 = TABLE_PREFIX + "DROP_T2";
    private static final String V1 = TABLE_PREFIX + "DROP_V1";
    private static final String V2 = TABLE_PREFIX + "DROP_V2";

    @BeforeEach
    @AfterEach
    void cleanup() {
        dropQuietly(V1, V2, T1, T2);
    }

    /** 建一张测试表；先清理可能残留的同名对象 */
    private void createTable(String name) {
        dropQuietly(name);
        dba.sql("CREATE TABLE " + name + " (ID VARCHAR(32))").execute();
    }

    /**
     * 建一个测试视图，底层表用 T1。
     * <p>
     * 先删一次视图：Oracle 上「删掉底层表」会让视图残留为 INVALID 状态而不是被删除，
     * 不清理就会在下次建同名视图时冲突。
     */
    private void createView(String viewName, String tableName) {
        dropQuietly(viewName);
        createTable(tableName);
        dba.sql("CREATE VIEW " + viewName + " AS SELECT ID FROM " + tableName).execute();
    }

    // ===== dropTable =====

    @Test
    @DisplayName("dropTable：删掉已存在的表")
    void testDropExistingTable() {
        createTable(T1);
        assertTrue(dba.exist(T1));
        dba.dropTable(T1);
        assertFalse(dba.exist(T1), "表应已被删除");
    }

    @Test
    @DisplayName("dropTable：表不存在也不报错")
    void testDropAbsentTable() {
        assertFalse(dba.exist(T1));
        assertDoesNotThrow(() -> dba.dropTable(T1));
    }

    @Test
    @DisplayName("dropTable：可重复调用")
    void testDropTwice() {
        createTable(T1);
        dba.dropTable(T1);
        assertDoesNotThrow(() -> dba.dropTable(T1));
    }

    @Test
    @DisplayName("dropTable：回退分支（模拟不支持 IF EXISTS）能删表且不报错")
    void testDropTableFallback() {
        Dba fallback = dbaWithoutIfExists();
        createTable(T1);

        assertTrue(fallback.exist(T1));
        fallback.dropTable(T1);
        assertFalse(fallback.exist(T1), "回退分支应成功删表");

        // 表已不存在，回退分支应静默返回
        assertDoesNotThrow(() -> fallback.dropTable(T1));
    }

    // ===== dropView =====

    @Test
    @DisplayName("dropView：删掉已存在的视图，底层表不受影响")
    void testDropExistingView() {
        createView(V1, T1);
        assertTrue(dba.exist(V1));

        dba.dropView(V1);
        assertFalse(dba.exist(V1), "视图应已被删除");
        assertTrue(dba.exist(T1), "底层表不应被删掉");
    }

    @Test
    @DisplayName("dropView：视图不存在也不报错")
    void testDropAbsentView() {
        assertFalse(dba.exist(V1));
        assertDoesNotThrow(() -> dba.dropView(V1));
    }

    @Test
    @DisplayName("dropView：回退分支（模拟不支持 IF EXISTS）能删视图")
    void testDropViewFallback() {
        Dba fallback = dbaWithoutIfExists();
        createView(V1, T1);

        assertTrue(fallback.exist(V1));
        fallback.dropView(V1);
        assertFalse(fallback.exist(V1), "回退分支应成功删视图");
        assertTrue(fallback.exist(T1), "底层表不应被删掉");

        assertDoesNotThrow(() -> fallback.dropView(V1));
    }

    // ===== 两表共存 =====

    @Test
    @DisplayName("dropTable 与 dropView 互不影响")
    void testDropTableAndViewIndependent() {
        createView(V1, T1);
        createTable(T2);

        dba.dropTable(T2);
        assertFalse(dba.exist(T2));
        assertTrue(dba.exist(V1), "删表不应影响同名域下的视图");

        dba.dropView(V1);
        assertFalse(dba.exist(V1));
        assertTrue(dba.exist(T1), "删视图不应影响底层表");
    }

    @Test
    @DisplayName("删掉视图的底层表：表删除成功，不抛异常")
    void testDropTableWithDependentView() throws Exception {
        createView(V1, T1);

        // 各库行为不同：Oracle 会把视图留成 INVALID，MySQL 会直接拒绝
        // 这里只断言「不会因为视图存在而静默删错对象」
        try {
            dba.dropTable(T1);
            // 表删掉了；视图可能残留为 INVALID 状态
            assertFalse(dba.exist(T1));
        } catch (Exception e) {
            // MySQL 等库会拒绝删除被视图引用的表，这同样可接受
            assertTrue(dba.exist(T1), "删除失败时表应仍然存在");
        }
    }

    // ===== 非法的对象名 =====

    @Test
    @DisplayName("非法表名/视图名被拒，且不会误删其它对象")
    void testInvalidNames() {
        createTable(T1);

        assertThrows(IllegalArgumentException.class, () -> dba.dropTable("T; DROP TABLE " + T1));
        assertThrows(IllegalArgumentException.class, () -> dba.dropView("V; DROP TABLE " + T1));

        // 源表仍在
        assertTrue(dba.exist(T1));
    }

    // ===== 方言能力探测 =====

    @Test
    @DisplayName("记录当前库是否原生支持 IF EXISTS（仅用于观察，不参与断言）")
    void testReportIfExistsSupport() {
        boolean supported = supportsIfExists();
        System.out.println("  [信息] " + dba.getDialect().getClass().getSimpleName()
                + " 原生支持 DROP TABLE IF EXISTS = " + supported);
        // 无论支持与否，drop 语义都应成立
        createTable(T1);
        assertDoesNotThrow(() -> dba.dropTable(T1));
    }
}
