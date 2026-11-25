# 原始 SQL

当需要完全控制 SQL 时：

```java
dba.sql("SELECT * FROM T_USER WHERE ID=?").addParam("1").queryForObject(User.class);

dba.sql("INSERT INTO T_USER(ID,NAME) VALUES(?,?)").addParam("1", "Alice").execute();

dba.sql("INSERT INTO T_USER(ID,NAME,AGE) VALUES(?,?,?)")
    .batchUpdate(List.of(
        new Object[]{"a", "A", 20},
        new Object[]{"b", "B", 30}
    ));

dba.sql("INSERT INTO T_USER(ID,NAME,AGE) VALUES(?,?,?)")
    .batchUpdate(largeList, 500);
```

## 删表与删视图

`dropTable` / `dropView` 都做"不存在也不报错"处理：先尝试 `DROP ... IF EXISTS`，数据库不支持该语法（如低版本 Oracle）时回退为普通语句，并在对象不存在时直接返回。

```java
dba.dropTable("T_USER");
dba.dropView("V_USER");
```

## 按查询建表

`createTableAs` 等价于 `CREATE TABLE t AS SELECT ...`，把查询结果落成实体表；`createTableStructure` 只建结构、不灌数据：

```java
Sql sql = dba.select("ID", "NAME").from("T_USER").where("AGE", Op.GT, 18);

dba.createTableAs("T_ADULT", sql, null);         // 建表 + 灌数据
dba.createTableStructure("T_ADULT_EMPTY", sql, null);  // 只建结构
```

实现分三步：读列结构 → `CREATE TABLE`（含主键）→ `INSERT INTO ... SELECT`。三步都是标准 SQL，不依赖数据库对 CTAS 的支持，所以 TiDB、Oracle 这类不支持 `CREATE TABLE AS SELECT` 的库同样可用。

**列类型直接取结果集的物理类型名**。源查询和目标表在同一库内，物理类型名就是最精确的定义，不做折算——`JSON`、`UUID`、`NUMBER`、`RAW` 这类库特有类型能原样保留。

需要补长度的类型会自动补上，各库规则不同（以下均在真库验证过）：

| 类型 | MySQL | Oracle |
| --- | --- | --- |
| `VARCHAR` | 必须带长度 | `VARCHAR2` 必须带长度 |
| `CHAR` | 可省略 | 可省略 |
| `BIT` | 必须带长度，裸 `BIT` 等价 `BIT(1)` 会截断数据 | 无此类型 |
| `RAW` | 无此类型 | 必须带长度，裸 `RAW` 报 ORA-00906 |
| `NUMBER`/`DECIMAL` | — | 精度上限 38，超出时保持裸类型 |

`NUMBER` 的 `precision <= 0`（无精度限定）和 `> 38`（如 `DOUBLE PRECISION` 报 126 位）都会保持裸类型，否则要么收窄范围、要么报 ORA-01727。

### 主键与索引

`IndexDef` 同时表达主键和普通索引：

```java
dba.createTableAs("T_ORDER", sql, List.of(
    IndexDef.primary("ID"),                        // 主键，建表时创建
    IndexDef.of("IDX_ORDER_UID", "USER_ID"),       // 普通索引，建表后追加
    IndexDef.unique("UQ_ORDER_NO", "ORDER_NO")     // 唯一索引
));
```

- 主键列会自动声明 `NOT NULL`
- 复合主键写在一个定义里：`IndexDef.primary("A", "B")`
- **多个主键直接报错**（`只能有一个主键`），不会静默取第一个——静默丢弃会建出主键列不全的表，唯一性得不到保证却不报错
- `IndexDef` 只用于建表，不暴露给独立的建索引 API

### 注意事项

- 建表和灌数据不是原子的，灌数据失败会留一张空表
- 列名取 `AS` 别名；结果集有重复列名会直接报错，提示用 `AS` 起别名
- 普通索引在建表后创建，失败时表和数据已存在
