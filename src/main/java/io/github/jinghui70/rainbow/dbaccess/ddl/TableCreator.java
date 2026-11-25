package io.github.jinghui70.rainbow.dbaccess.ddl;

import cn.hutool.core.lang.Assert;
import io.github.jinghui70.rainbow.dbaccess.Dba;
import io.github.jinghui70.rainbow.dbaccess.DbaUtil;
import io.github.jinghui70.rainbow.dbaccess.sql.Sql;
import io.github.jinghui70.rainbow.dbaccess.utils.StringBuilderX;
import org.springframework.jdbc.core.ArgumentPreparedStatementSetter;
import org.springframework.jdbc.core.ConnectionCallback;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 按查询结果建表的执行器，服务于 {@link Dba#createTableAs} 与 {@link Dba#createTableStructure}。
 * <p>
 * 执行分三步：读取列结构 → {@code CREATE TABLE}（含主键）→ {@code INSERT INTO ... SELECT}，
 * 最后追加普通索引。三步用的都是标准 SQL，不依赖各库对 CTAS 的支持，因此 TiDB、Oracle 等
 * 不支持 {@code CREATE TABLE AS SELECT} 的库同样可用。
 * <p>
 * 列类型取自结果集元数据的物理类型名。源查询与目标表在同一库内，物理类型名就是最精确的定义，
 * 不需要再折算成通用类型。
 *
 * @author lijinghui
 */
public final class TableCreator {

    private final Dba dba;

    private final String tableName;

    private final Sql sql;

    private final List<IndexDef> indexes;

    private final boolean withData;

    /**
     * 构造建表执行器。
     *
     * @param dba       数据库访问对象
     * @param tableName 目标表名，支持 {@code table}/{@code schema.table}
     * @param sql       取数的查询语句；{@code withData} 为 {@code false} 时只用来推导列结构
     * @param indexes   索引定义，主键最多一个，可为 {@code null}
     * @param withData  是否灌入数据
     */
    public TableCreator(Dba dba, String tableName, Sql sql, List<IndexDef> indexes, boolean withData) {
        this.dba = dba;
        this.tableName = tableName;
        this.sql = sql;
        this.indexes = indexes;
        this.withData = withData;
    }

    /**
     * 执行建表。
     * <p>
     * 注意：建表与灌数据不是原子的，灌数据失败会留下一张空表；普通索引在建表之后创建，
     * 失败时表和数据已存在。
     *
     * @throws IllegalArgumentException 表名非法、存在多个主键，或索引定义不合法
     */
    public void execute() {
        String name = DbaUtil.validTableName(tableName);
        List<IndexDef> defs = indexes == null ? List.of() : indexes;
        IndexDef primary = null;
        for (IndexDef def : defs) {
            if (!def.primary()) continue;
            // 主键最多一个；静默丢弃会建出「主键列不全」的表，唯一性得不到保证却不报错
            Assert.isNull(primary, "只能有一个主键");
            primary = def;
        }
        List<ColumnDef> columns = readColumns();

        dba.getJdbcTemplate().execute(buildCreateTableSql(name, columns, primary));

        if (withData) {
            String insert = "INSERT INTO " + name + " SELECT * FROM (" + sql.getSql() + ") Z";
            List<Object> params = sql.getParams();
            if (params.isEmpty()) {
                dba.getJdbcTemplate().execute(insert);
            } else {
                dba.getJdbcTemplate().update(insert, DbaUtil.argumentSetter(params));
            }
        }

        for (IndexDef def : defs) {
            if (def.primary()) continue;
            dba.getJdbcTemplate().execute(def.toCreateIndexSql(name));
        }
    }

    /**
     * 读取查询结果的列结构。
     * <p>
     * 先直接对原语句取元数据：不执行、也不需要包装，且能先于数据库报出重复列名。
     * 部分驱动未执行前拿不到元数据，此时退化为包一层执行（{@code WHERE 1 = 0} 不返回数据）。
     *
     * @return 列定义
     */
    private List<ColumnDef> readColumns() {
        List<Object> params = sql.getParams();
        String query = sql.getSql();
        return dba.getJdbcTemplate().execute((ConnectionCallback<List<ColumnDef>>) conn -> {
            try (PreparedStatement ps = conn.prepareStatement(query)) {
                ResultSetMetaData meta = ps.getMetaData();
                if (meta != null) return toColumns(meta);
            }
            String probe = "SELECT * FROM (" + query + ") Z WHERE 1 = 0";
            try (PreparedStatement ps = conn.prepareStatement(probe)) {
                ArgumentPreparedStatementSetter setter = DbaUtil.argumentSetter(params);
                try {
                    setter.setValues(ps);
                    try (ResultSet rs = ps.executeQuery()) {
                        return toColumns(rs.getMetaData());
                    }
                } finally {
                    // 手工绑定不经过 JdbcTemplate，需自行释放流式参数占用的资源
                    setter.cleanupParameters();
                }
            }
        });
    }

    /**
     * 把结果集元数据转为列定义。
     * <p>
     * 列名取 label 而非 name：{@code AS CNT} 这类别名的结果在 label 里，name 会退化成表达式文本。
     *
     * @param meta 元数据
     * @return 列定义
     * @throws SQLException 读取元数据失败
     */
    private List<ColumnDef> toColumns(ResultSetMetaData meta) throws SQLException {
        List<ColumnDef> columns = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            String name = meta.getColumnLabel(i);
            Assert.isTrue(seen.add(name.toUpperCase()),
                    "查询结果存在重复列名:{}，请用 AS 起别名后再建表", name);
            columns.add(new ColumnDef(name, toColumnType(meta, i)));
        }
        return columns;
    }

    /**
     * 取列的物理类型名作为建表类型。
     * <p>
     * 源查询和目标表在同一库内，物理类型名是最精确的定义，不需要折算成通用类型。
     * 仅对需要长度的类型补上精度，其余（含 {@code UUID}、{@code JSON}、{@code ENUM} 等库特有类型）原样使用。
     *
     * @param meta  元数据
     * @param index 列序号
     * @return 列类型
     * @throws SQLException 读取元数据失败
     */
    private String toColumnType(ResultSetMetaData meta, int index) throws SQLException {
        String typeName = meta.getColumnTypeName(index);
        int precision = meta.getPrecision(index);
        int scale = meta.getScale(index);
        String upper = typeName.toUpperCase();
        // 驱动可能已经带上了长度，如 "VARCHAR2(64)"，这种情况不再追加
        if (upper.indexOf('(') >= 0) return typeName;
        // BIT 必须带长度：裸 BIT 等价于 BIT(1)，存不下更长的位串
        if (upper.equals("BIT") && precision > 0) {
            return typeName + "(" + precision + ")";
        }
        // NUMBER 系（Oracle 的 NUMBER、DB2 的 NUMERIC、MySQL 的 DECIMAL）：
        // precision <= 0 表示「无精度限定」，必须保持裸类型，否则会把可存任意精度的列收窄；
        // precision > 38 时 Oracle 会报 ORA-01727（DOUBLE PRECISION/FLOAT 在元数据里报 126 位），同样退化为裸类型
        if (upper.equals("NUMBER") || upper.contains("DECIMAL") || upper.contains("NUMERIC")) {
            if (precision <= 0 || precision > 38) return typeName;
            return typeName + "(" + precision + "," + Math.max(scale, 0) + ")";
        }
        if (upper.contains("CHAR") && precision > 0 && precision < Integer.MAX_VALUE) {
            return typeName + "(" + precision + ")";
        }
        // RAW 必须带长度，裸 RAW 在 Oracle 上报 ORA-00906
        if (upper.equals("RAW") && precision > 0) {
            return typeName + "(" + precision + ")";
        }
        return typeName;
    }

    /**
     * 生成建表语句。主键列一律 {@code NOT NULL}——主键不允许空值，且部分库在建主键时要求列已声明非空。
     *
     * @param tableName 表名
     * @param columns   列定义
     * @param primary   主键定义，可为 {@code null}
     * @return 建表 SQL
     */
    private String buildCreateTableSql(String tableName, List<ColumnDef> columns, IndexDef primary) {
        Set<String> keyColumns = primary == null ? Set.of()
                : primary.columns().stream().map(String::toUpperCase).collect(Collectors.toSet());
        StringBuilderX sb = new StringBuilderX("CREATE TABLE ").append(tableName).append(" (");
        for (ColumnDef column : columns) {
            sb.append(column.name()).append(' ').append(column.type());
            if (keyColumns.contains(column.name().toUpperCase())) {
                sb.append(" NOT NULL");
            }
            sb.appendTempComma();
        }
        if (primary != null) {
            sb.append(primary.toPrimaryKeyClause()).appendTempComma();
        }
        return sb.clearTemp().append(')').toString();
    }

    /**
     * 列定义。
     *
     * @param name 列名
     * @param type 列类型
     */
    private record ColumnDef(String name, String type) {
    }
}
