package io.github.jinghui70.rainbow.dbaccess.ddl;

import cn.hutool.core.lang.Assert;

import java.util.List;

/**
 * 索引定义，仅用于 {@code Dba.createTableAs} / {@code Dba.createTableStructure}。
 * <p>
 * 主键与普通索引共用同一套定义：{@code primary=true} 时参与建表语句（{@code PRIMARY KEY(...)}），
 * 否则建表后追加 {@code CREATE UNIQUE INDEX} / {@code CREATE INDEX}。
 * <p>
 * 一个表只能有一个主键，复合主键请写在同一个定义里：{@code IndexDef.primary("A", "B")}。
 *
 * @param name    索引名；主键无需索引名，可为 {@code null}
 * @param unique  是否唯一索引；主键自带唯一约束，此标志被忽略
 * @param primary 是否主键
 * @param columns 索引列，按顺序
 * @author lijinghui
 */
public record IndexDef(String name, boolean unique, boolean primary, List<String> columns) {

    /**
     * 校验索引定义。
     *
     * @throws IllegalArgumentException 列为空，或非主键未指定索引名
     */
    public IndexDef {
        Assert.notEmpty(columns, "索引列不能为空");
        if (!primary) {
            Assert.notBlank(name, "索引名不能为空");
        }
        columns = List.copyOf(columns);
    }

    /**
     * 创建普通索引定义。
     *
     * @param name    索引名
     * @param columns 索引列
     * @return 索引定义
     */
    public static IndexDef of(String name, String... columns) {
        return new IndexDef(name, false, false, List.of(columns));
    }

    /**
     * 创建唯一索引定义。
     *
     * @param name    索引名
     * @param columns 索引列
     * @return 索引定义
     */
    public static IndexDef unique(String name, String... columns) {
        return new IndexDef(name, true, false, List.of(columns));
    }

    /**
     * 创建主键定义。复合主键传多个列。
     *
     * @param columns 主键列
     * @return 主键定义
     */
    public static IndexDef primary(String... columns) {
        return new IndexDef(null, false, true, List.of(columns));
    }

    /**
     * 生成建表语句里的主键子句。
     *
     * @return 形如 {@code PRIMARY KEY(A, B)}
     */
    public String toPrimaryKeyClause() {
        return "PRIMARY KEY(" + String.join(", ", columns) + ")";
    }

    /**
     * 生成建表后追加的建索引语句。
     *
     * @param tableName 表名
     * @return 建索引 SQL
     */
    public String toCreateIndexSql(String tableName) {
        return "CREATE " + (unique ? "UNIQUE " : "") + "INDEX " + name
                + " ON " + tableName + " (" + String.join(", ", columns) + ")";
    }
}
