package io.github.jinghui70.rainbow.dbaccess;

import cn.hutool.core.collection.ListUtil;
import io.github.jinghui70.rainbow.dbaccess.cnd.Op;
import io.github.jinghui70.rainbow.dbaccess.ddl.IndexDef;
import io.github.jinghui70.rainbow.dbaccess.memory.Field;
import io.github.jinghui70.rainbow.dbaccess.model.*;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Dba CRUD 操作全面测试 — 覆盖 insert/update/delete/selectByKey/transaction 等。
 */
class DbaCrudTest extends BaseTest {

    // ===== insert 单条 Bean =====

    @Test
    void testInsertSingleBean() {
        createUserTable();
        dba.insert(new User("1", "Alice", 25, 100.0));
        User u = dba.selectByKey(User.class, "1");
        assertNotNull(u);
        assertEquals("Alice", u.getName());
        assertEquals(25, u.getAge());
        assertEquals(100.0, u.getScore());
    }

    // ===== insert Bean 数组 =====

    @Test
    void testInsertBeanArray() {
        createUserTable();
        User[] users = {new User("1", "A", 20, 80.0), new User("2", "B", 30, 90.0)};
        dba.insert(users);
        assertEquals(2, dba.select().from("T_USER").count());
    }

    // ===== insert Bean 集合 =====

    @Test
    void testInsertBeanCollection() {
        createUserTable();
        List<User> users = Arrays.asList(new User("1", "X", 22, 70.0), new User("2", "Y", 28, 75.0));
        dba.insert(users);
        assertEquals(2, dba.select().from("T_USER").count());
    }

    // ===== insert Map（必须指定表名） =====

    @Test
    void testInsertSingleMap() {
        createUserTable();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ID", "m1");
        map.put("NAME", "MapUser");
        map.put("AGE", 30);
        map.put("SCORE", 88.5);
        dba.insertOf(map).into("T_USER").execute();
        assertEquals(1, dba.select().from("T_USER").count());
    }

    // ===== insert Map 批量 =====

    @Test
    void testInsertMapBatch() {
        createUserTable();
        Map<String, Object> m1 = new LinkedHashMap<>();
        m1.put("ID", "k1");
        m1.put("NAME", "K1");
        List<Map<String, Object>> maps = ListUtil.of(m1);
        dba.insertOf(maps).into("T_USER").execute();
        assertEquals(1, dba.select().from("T_USER").count());
    }

    // ===== insert merge =====

    @Test
    void testInsertMerge() {
        createUserTable();
        User u = new User("1", "Alice", 25, 100.0);
        dba.insert(u);
        User u2 = new User("1", "AliceNew", 30, 200.0);
        dba.merge(u2);
        User result = dba.selectByKey(User.class, "1");
        assertEquals("AliceNew", result.getName());
        assertEquals(30, result.getAge());
    }

    // ===== insert 空集合不报错 =====

    @Test
    void testInsertEmptyCollection() {
        createUserTable();
        dba.insert(Collections.emptyList());
        assertEquals(0, dba.select().from("T_USER").count());
    }

    // ===== insert 到自定义表名 =====

    @Test
    void testInsertIntoCustomTable() {
        createUserTable();
        dba.insertOf(new User("1", "Z", 40, 60.0)).into("T_USER").execute();
        assertNotNull(dba.selectByKey(User.class, "1"));
    }

    // ===== selectByKey =====

    @Test
    void testSelectByKeyExists() {
        createUserTable();
        dba.insert(new User("u1", "Bob", 22, 99.0));
        assertNotNull(dba.selectByKey(User.class, "u1"));
    }

    @Test
    void testSelectByKeyNotExists() {
        createUserTable();
        assertNull(dba.selectByKey(User.class, "notExist"));
    }

    // ===== update Bean 模式（setBean） =====

    @Test
    void testUpdateBean() {
        createUserTable();
        dba.insert(new User("u1", "Old", 10, 50.0));
        dba.update(new User("u1", "New", 20, 100.0));
        User u = dba.selectByKey(User.class, "u1");
        assertEquals("New", u.getName());
        assertEquals(20, u.getAge());
        assertEquals(100.0, u.getScore());
    }

    // ===== update Bean 带字段过滤 =====

    @Test
    void testUpdateBeanInclude() {
        createUserTable();
        dba.insert(new User("u1", "Old", 10, 50.0));
        User partial = new User("u1", "NameOnly", 99, 999.0);
        dba.updateOf(partial).include("name").execute();
        User u = dba.selectByKey(User.class, "u1");
        assertEquals("NameOnly", u.getName());
        assertEquals(10, u.getAge());   // 未更新
        assertEquals(50.0, u.getScore()); // 未更新
    }

    @Test
    void testUpdateBeanExclude() {
        createUserTable();
        dba.insert(new User("u1", "Old", 10, 50.0));
        User partial = new User("u1", "NameOnly", 99, 999.0);
        dba.updateOf(partial).exclude("name").execute();
        User u = dba.selectByKey(User.class, "u1");
        assertEquals("Old", u.getName()); // 被排除
        assertEquals(99, u.getAge());
        assertEquals(999.0, u.getScore());
    }

    @Test
    void testUpdateBeanExcludeNull() {
        createUserTable();
        dba.insert(new User("u1", "Old", 10, 50.0));
        // 只更新 name，age/score 为 null 被排除
        User partial = new User("u1", "NewName", null, null);
        dba.updateOf(partial).excludeNull().execute();
        User u = dba.selectByKey(User.class, "u1");
        assertEquals("NewName", u.getName());
        assertEquals(10, u.getAge());
    }

    /**
     * 无 @Id 的实体无法生成 WHERE 条件，必须直接报错。
     * 否则会静默拼出没有 WHERE 的 UPDATE，把整张表都改掉。
     */
    @Test
    void testUpdateBeanWithoutIdThrows() {
        dba.createTable("T_NO_KEY", Field.createString("NAME"));
        assertThrows(IllegalArgumentException.class,
                () -> dba.updateOf(new NoKeyEntity("X")).execute());
    }

    // ===== update 到同结构的另一张表 =====

    @Test
    void testUpdateIntoCustomTable() {
        createUserTable();
        // 同结构的副本表
        dba.createTable("T_USER_COPY",
                Field.createKeyString("ID"),
                Field.createString("NAME"),
                Field.createInt("AGE"),
                Field.createDouble("SCORE"));
        // 两张表都插入同主键初始行
        dba.insert(new User("u1", "Old", 10, 50.0));
        dba.insertOf(new User("u1", "Old", 10, 50.0)).into("T_USER_COPY").execute();
        // 用 User bean 更新到副本表，而非 Bean 默认的 T_USER
        int rows = dba.updateOf(new User("u1", "New", 20, 100.0)).into("T_USER_COPY").execute();
        assertEquals(1, rows);
        // 副本表被更新
        User copy = dba.select().from("T_USER_COPY").where("ID", "u1").queryForObject(User.class);
        assertEquals("New", copy.getName());
        assertEquals(20, copy.getAge());
        assertEquals(100.0, copy.getScore());
        // 原表不受影响
        User origin = dba.selectByKey(User.class, "u1");
        assertEquals("Old", origin.getName());
        assertEquals(10, origin.getAge());
    }

    @Test
    void testUpdateSqlMode() {
        createUserTable();
        dba.insert(new User("u1", "Old", 10, 50.0));
        dba.update("T_USER").set("NAME", "SqlMode").set("AGE", 99).where("ID", "u1").execute();
        User u = dba.selectByKey(User.class, "u1");
        assertEquals("SqlMode", u.getName());
        assertEquals(99, u.getAge());
    }

    // ===== update 条件 set =====

    @Test
    void testUpdateConditionalSetTrue() {
        createUserTable();
        dba.insert(new User("u1", "Old", 10, 50.0));
        dba.update("T_USER").set(true, "NAME", "NewName").where("ID", "u1").execute();
        assertEquals("NewName", dba.selectByKey(User.class, "u1").getName());
    }

    @Test
    void testUpdateConditionalSetFalse() {
        createUserTable();
        dba.insert(new User("u1", "Old", 10, 50.0));
        // 全部条件为 false → 没有任何 SET 字段 → 抛异常
        assertThrows(BadSqlGrammarException.class, () ->
                dba.update("T_USER").
                        set(false, "NAME", "ShouldNot")
                        .where("ID", "u1")
                        .execute());
    }

    // ===== delete 对象 =====

    @Test
    void testDeleteObject() {
        createUserTable();
        dba.insert(new User("u1", "X", 1, 1.0));
        assertEquals(1, dba.select().from("T_USER").count());
        dba.delete(new User("u1", null, null, null));
        assertEquals(0, dba.select().from("T_USER").count());
    }

    // ===== deleteByKey =====

    @Test
    void testDeleteByKey() {
        createUserTable();
        dba.insert(new User("u1", "X", 1, 1.0));
        dba.deleteByKey(User.class, "u1");
        assertNull(dba.selectByKey(User.class, "u1"));
    }

    // ===== delete List =====

    @Test
    void testDeleteList() {
        createUserTable();
        List<User> list = List.of(
                new User("1", "A", 1, 1.0),
                new User("2", "B", 2, 2.0)
        );
        dba.insert(list);
        assertEquals(2, dba.select().from("T_USER").count());
        int result = dba.delete(list);
        assertEquals(2, result);
        assertEquals(0, dba.select().from("T_USER").count());
    }

    @Test
    void testDeleteEmptyList() {
        assertEquals(0, dba.delete(Collections.emptyList()));
    }

    // ===== deleteFrom + where =====

    @Test
    void testDeleteFromWhere() {
        createUserTable();
        dba.insert(new User("1", "A", 1, 1.0));
        dba.deleteFrom("T_USER").where("ID", "1").execute();
        assertEquals(0, dba.select().from("T_USER").count());
    }

    @Test
    void testDeleteFromClass() {
        createUserTable();
        dba.insert(new User("1", "A", 1, 1.0));
        dba.deleteFrom(User.class).where("ID", "1").execute();
        assertEquals(0, dba.select().from("T_USER").count());
    }

    // ===== autoIncrement =====

    @Test
    void testAutoIncrement() {
        createAutoTable();
        dba.insert(new AutoEntity("Auto1", 90.0));
        dba.insert(new AutoEntity("Auto2", 80.0));
        List<AutoEntity> list = dba.select().from("T_AUTO").queryForList(AutoEntity.class);
        assertEquals(2, list.size());
        assertNotNull(list.get(0).getId());
        assertNotNull(list.get(1).getId());
    }

    // ===== 复合主键 =====

    @Test
    void testComplexKeyCRUD() {
        createComplexKeyTable();

        // C：走 dba.insert，不要用裸 SQL 绕过——绕过等于这条路径没被测到
        dba.insert(new ComplexKeyEntity("A", "B", "val1"));

        // R
        ComplexKeyEntity result = dba.selectByKey(ComplexKeyEntity.class, "A", "B");
        assertNotNull(result);
        assertEquals("val1", result.getRemark());

        // U：按复合主键定位，非主键字段整体更新
        result.setRemark("val2");
        assertEquals(1, dba.update(result));
        assertEquals("val2", dba.selectByKey(ComplexKeyEntity.class, "A", "B").getRemark());

        // D
        dba.deleteByKey(ComplexKeyEntity.class, "A", "B");
        assertNull(dba.selectByKey(ComplexKeyEntity.class, "A", "B"));
    }

    // ===== transaction =====

    @Test
    void testTransactionRunnable() {
        createUserTable();
        dba.transaction(() -> {
            dba.insert(new User("t1", "Tx1", 1, 1.0));
            dba.insert(new User("t2", "Tx2", 2, 2.0));
        });
        assertEquals(2, dba.select().from("T_USER").count());
    }

    @Test
    void testTransactionCallback() {
        createUserTable();
        dba.insert(new User("t1", "Tx1", 1, 1.0));
        int count = dba.transaction(status -> dba.select().from("T_USER").count());
        assertEquals(1, count);
    }

    // ===== exist 表 =====

    @Test
    void testExistTableTrue() {
        createUserTable();
        assertTrue(dba.exist("T_USER"));
    }

    @Test
    void testExistTableFalse() {
        assertFalse(dba.exist("NO_SUCH_TABLE"));
    }

    // ===== dropTable =====

    @Test
    void testDropTable() {
        createUserTable();
        assertTrue(dba.exist("T_USER"));
        dba.dropTable("T_USER");
        assertFalse(dba.exist("T_USER"));
    }

    @Test
    void testDropTableWhenAbsent() {
        assertDoesNotThrow(() -> dba.dropTable("NO_SUCH_TABLE"));
    }

    @Test
    void testDropTableFallbackWithoutIfExists() {
        createUserTable();
        // 模拟不支持 DROP TABLE IF EXISTS 的数据库（如低版本 Oracle）：该语句报语法错，其余照常执行
        JdbcTemplate fallback = new JdbcTemplate(dba.getJdbcTemplate().getDataSource()) {
            @Override
            public void execute(String sql) {
                if (sql.contains("IF EXISTS")) {
                    throw new BadSqlGrammarException("drop table", sql, new SQLException("syntax error"));
                }
                super.execute(sql);
            }
        };
        Dba fallbackDba = new Dba(fallback, dba.getTransactionTemplate());
        assertTrue(fallbackDba.exist("T_USER"));
        fallbackDba.dropTable("T_USER");
        assertFalse(fallbackDba.exist("T_USER"));
        // 表已不存在，回退分支应静默返回
        assertDoesNotThrow(() -> fallbackDba.dropTable("T_USER"));
    }

    // ===== dropView =====

    /** 建一个视图 V_USER 用来测 dropView */
    private void createUserView() {
        createUserTable();
        dba.sql("CREATE VIEW V_USER AS SELECT ID, NAME FROM T_USER").execute();
    }

    @Test
    void testDropView() {
        createUserView();
        assertTrue(dba.exist("V_USER"));
        dba.dropView("V_USER");
        assertFalse(dba.exist("V_USER"));
        // 底层表不受影响
        assertTrue(dba.exist("T_USER"));
    }

    @Test
    void testDropViewWhenAbsent() {
        assertDoesNotThrow(() -> dba.dropView("NO_SUCH_VIEW"));
    }

    @Test
    void testDropViewFallbackWithoutIfExists() {
        createUserView();
        JdbcTemplate fallback = new JdbcTemplate(dba.getJdbcTemplate().getDataSource()) {
            @Override
            public void execute(String sql) {
                if (sql.contains("IF EXISTS")) {
                    throw new BadSqlGrammarException("drop view", sql, new SQLException("syntax error"));
                }
                super.execute(sql);
            }
        };
        Dba fallbackDba = new Dba(fallback, dba.getTransactionTemplate());
        assertTrue(fallbackDba.exist("V_USER"));
        fallbackDba.dropView("V_USER");
        assertFalse(fallbackDba.exist("V_USER"));
        assertDoesNotThrow(() -> fallbackDba.dropView("V_USER"));
    }

    // ===== 枚举字段映射 =====

    @Test
    void testEnumMapping() {
        createEnumTable();
        EnumEntity e = new EnumEntity("e1", Status.ACTIVE, Color.RED);
        dba.insert(e);
        EnumEntity result = dba.selectByKey(EnumEntity.class, "e1");
        assertEquals(Status.ACTIVE, result.getStatus());
        assertEquals(Color.RED, result.getColor());
    }

    // ===== Boolean 映射 =====

    @Test
    void testBoolMapping() {
        createBoolTable();
        BoolEntity b = new BoolEntity("b1", true, false);
        dba.insert(b);
        BoolEntity result = dba.selectByKey(BoolEntity.class, "b1");
        assertTrue(result.getActive());
        assertFalse(result.getFlag());
    }

    // ===== createTableAs / createTableStructure =====

    private void setupUsersForCtas() {
        createUserTable();
        dba.insert(new User[]{
                new User("1", "Alice", 25, 90.0),
                new User("2", "Bob", 30, 80.0),
                new User("3", "Charlie", 16, 70.0)
        });
    }

    @Test
    void testCreateTableAs() {
        setupUsersForCtas();
        dba.createTableAs("T_ADULT", dba.select("ID", "NAME").from("T_USER").where("AGE", Op.GT, 18), null);
        assertTrue(dba.exist("T_ADULT"));
        assertEquals(2, dba.select().from("T_ADULT").count());
        User u = dba.select().from("T_ADULT").where("ID", "1").queryForObject(User.class);
        assertEquals("Alice", u.getName());
    }

    /** 只要结构不要数据 */
    @Test
    void testCreateTableStructure() {
        setupUsersForCtas();
        dba.createTableStructure("T_EMPTY", dba.select("ID", "NAME", "AGE").from("T_USER"), null);
        assertTrue(dba.exist("T_EMPTY"));
        assertEquals(0, dba.select().from("T_EMPTY").count());
        // 列结构完整：能按原列名查询
        assertNull(dba.select().from("T_EMPTY").where("ID", "1").queryForObject(User.class));
    }

    /** 主键在建表时创建，约束生效 */
    @Test
    void testCreateTableAsWithPrimaryKey() {
        setupUsersForCtas();
        dba.createTableAs("T_PK", dba.select("ID", "NAME").from("T_USER"),
                List.of(IndexDef.primary("ID")));
        assertEquals(3, dba.select().from("T_PK").count());
        // 主键约束生效：重复插入被拒
        assertThrows(DataAccessException.class,
                () -> dba.sql("INSERT INTO T_PK(ID, NAME) VALUES('1', 'dup')").execute());
    }

    /** 复合主键：单独一列可重复，组合唯一 */
    @Test
    void testCreateTableAsWithCompositePrimaryKey() {
        setupUsersForCtas();
        dba.createTableAs("T_CPK", dba.select("ID", "NAME").from("T_USER"),
                List.of(IndexDef.primary("ID", "NAME")));
        assertEquals(3, dba.select().from("T_CPK").count());
        // (1, Alice) 已存在，重复组合被拒
        assertThrows(DataAccessException.class,
                () -> dba.sql("INSERT INTO T_CPK(ID, NAME) VALUES('1', 'Alice')").execute());
        // 但 ID 相同、NAME 不同可以插入
        assertDoesNotThrow(
                () -> dba.sql("INSERT INTO T_CPK(ID, NAME) VALUES('1', 'Other')").execute());
    }

    /** 多个主键必须报错，不能静默取第一个 */
    @Test
    void testCreateTableAsMultiplePrimaryKeysFails() {
        setupUsersForCtas();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> dba.createTableAs("T_BAD", dba.select("ID", "NAME").from("T_USER"),
                        List.of(IndexDef.primary("ID"), IndexDef.primary("NAME"))));
        assertTrue(ex.getMessage().contains("只能有一个主键"), "实际信息: " + ex.getMessage());
    }

    /** 普通索引在建表后追加，唯一索引约束生效 */
    @Test
    void testCreateTableAsWithIndexes() {
        setupUsersForCtas();
        dba.createTableAs("T_IDX", dba.select("ID", "NAME").from("T_USER"),
                List.of(IndexDef.of("IDX_T_IDX_ID", "ID"),
                        IndexDef.unique("UQ_T_IDX_NAME", "NAME")));
        assertEquals(3, dba.select().from("T_IDX").count());
        // 唯一索引生效
        assertThrows(DataAccessException.class,
                () -> dba.sql("INSERT INTO T_IDX(ID, NAME) VALUES('9', 'Alice')").execute());
    }

    /** 主键与普通索引可同时存在 */
    @Test
    void testCreateTableAsWithPrimaryKeyAndIndex() {
        setupUsersForCtas();
        dba.createTableAs("T_MIX", dba.select("ID", "NAME").from("T_USER"),
                List.of(IndexDef.primary("ID"), IndexDef.of("IDX_T_MIX_NAME", "NAME")));
        assertEquals(3, dba.select().from("T_MIX").count());
    }

    /** 复杂查询：子查询 + GROUP BY + 聚合 */
    @Test
    void testCreateTableAsComplexQuery() {
        setupUsersForCtas();
        dba.createTableAs("T_STAT",
                dba.sql("""
                        SELECT U.AGE, COUNT(*) AS CNT, AVG(U.SCORE) AS AVG_SCORE
                        FROM (SELECT * FROM T_USER WHERE AGE > ?) U
                        GROUP BY U.AGE
                        """).addParam(18), null);
        assertTrue(dba.exist("T_STAT"));
        assertEquals(2, dba.select().from("T_STAT").count());
    }

    /** 列类型按物理类型名保真 */
    @Test
    void testCreateTableAsPreservesColumnTypes() {
        setupUsersForCtas();
        dba.createTableAs("T_TYPE", dba.select("ID", "AGE", "SCORE").from("T_USER"), null);
        // 建表时已灌入数据，直接验证类型能正常承载原值
        User u = dba.select().from("T_TYPE").where("ID", "1").queryForObject(User.class);
        assertEquals(25, u.getAge());
        assertEquals(90.0, u.getScore());
    }

    /** 重复列名必须报错 */
    @Test
    void testCreateTableAsDuplicateColumnFails() {
        setupUsersForCtas();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> dba.createTableAs("T_DUP",
                        dba.sql("SELECT ID, ID FROM T_USER"), null));
        assertTrue(ex.getMessage().contains("重复列名"), "实际信息: " + ex.getMessage());
    }

    @Test
    void testCreateTableAsInvalidName() {
        setupUsersForCtas();
        assertThrows(IllegalArgumentException.class,
                () -> dba.createTableAs("T; DROP TABLE T_USER", dba.select("ID").from("T_USER"), null));
    }
}
