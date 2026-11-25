# 查询：链式 SQL 构建

## 设计哲学

Sql 对象的本质是一个 SQL 字符串加对应的参数列表。链式 API 让 SQL 拼接像说话一样自然，而 `appendTemp/checkTemp` 机制解决了"前一条有了才加分隔符"的经典问题——你不需要判断这是第一个条件还是第二个，框架自动处理 WHERE/AND/逗号。这个机制也通过 `StringBuilderX` 类暴露给使用者，在拼接其他字符串时也可以使用。

## 基本查询

```java
dba.select().from("T_USER").where("ID", "1").queryForObject(User.class);

dba.select("NAME", "AGE").from("T_USER").where("AGE", Op.GT, 20).queryForList(User.class);

dba.select().from(User.class).count();
```

## 去重查询

`selectDistinct` 生成 `SELECT DISTINCT ...`，在数据库侧去重后再返回，比取回全量数据再用 `queryForSet` 去重更省传输：

```java
List<Integer> ages = dba.selectDistinct("AGE").from("T_USER").queryForList(Integer.class);

// 多列时按组合去重：(NAME, AGE) 相同的行只保留一行
List<User> users = dba.selectDistinct("NAME", "AGE").from("T_USER").queryForList(User.class);
```

与 `queryForSet` 的选择：单列值去重优先 `selectDistinct`（数据库去重、传输量小）；查 Bean 对象并按 `equals` 去重用 `queryForSet`。两者也可叠加，但通常选其一。

## 关联查询

`from` 方法接受原始 SQL 片段，可以直接写 JOIN：

```java
dba.select("P.*", "O.QTY")
    .from("PRODUCT P LEFT JOIN ORDERS O ON P.ID=O.PRODUCT_ID")
    .where("O.QTY", Op.GT, 0)
    .queryForList(ProductVO.class);
```

关联查询的表名和 JOIN 条件写在 `from` 中，WHERE 条件仍然用链式 API 拼接。也可以用 `append` 分步拼接：

```java
dba.select("P.*", "O.QTY")
    .from("PRODUCT P")
    .append(" LEFT JOIN ORDERS O ON P.ID=O.PRODUCT_ID")
    .where("O.QTY", Op.GT, 0)
    .queryForList(ProductVO.class);
```

## 条件拼接

```java
dba.select().from("T_USER")
    .where("AGE", Op.GT, 20)
    .and("AGE", Op.LE, 30)
    .or("NAME", "Alice")
    .queryForList(User.class);
```

`where`/`and`/`or` 方法会自动管理 WHERE 关键字和 AND/OR 连接符的位置。

### 按主键拼条件

主键条件不必手写字段名，`Sql` 提供两个方法直接按 `@Id` 生成 WHERE：

```java
// 按主键值，keys 按 @Id 声明顺序传入（复合主键按顺序传多个）
dba.select().from(User.class).whereByKey(User.class, "1").queryForObject(User.class);

// 按实体对象的主键属性值
dba.select().from("T_USER").whereByObj(user).queryForList(User.class);
```

`whereByKey` 会校验键值个数与 `@Id` 字段数一致，不一致直接抛 `IllegalArgumentException`；`whereByObj` 从对象读取主键属性，其它属性不进入 WHERE，且主键属性值不能为 null，否则同样直接抛异常（避免拼出 `WHERE ID = null` 静默匹配不到行）。两者都是链式中间方法，可继续接任意终结方法，也不限于查询——`dba.deleteFrom("T_USER").whereByObj(user).execute()` 同样成立。

## 调试与底层访问

```java
String sql = dba.select().from("T_USER").where("ID", "1").getSql();
// 获取最终生成的 SQL 字符串，设置了 limit/range 时会自动通过方言包装分页 SQL

List<Object> params = dba.select().from("T_USER").where("AGE", Op.GT, 20).getParams();
// 获取当前参数列表
```

`Dba` 也暴露了底层组件的 getter：`getJdbcTemplate()`、`getTransactionTemplate()`、`getDialect()`，在需要直接使用 Spring JDBC 原生能力或获取方言信息时可用。

## 条件开关：避免 if 打断链式调用

```java
public List<User> getUser(String name, int minAge) {
    return dba.select().from("T_USER")
        .where(StrUtil.isNotBlank(name), "NAME", name) // name 参数为空则不包括此条件
        .and(minAge > 0, "AGE", Op.GT, minAge) // minAge 大于0 才有此条件
        .queryForList(User.class);
}
```

## 查询结果类型

### 单条查询

| 方法 | 返回类型 | 无结果时 |
|------|---------|---------|
| `queryForObject(Class)` | `T` | `null` |
| `queryForObjectOptional(Class)` | `Optional<T>` | `Optional.empty()` |
| `queryForValue(Class)` | 简单类型值 | `null` |
| `queryForValue(FieldMapper)` | 使用 FieldMapper 转换 | `null` |
| `queryForString()` | `String` | `""` |
| `queryForInt()` | `int` | `0` |
| `queryForDouble()` | `double` | `0.0` |
| `queryForDate()` | `LocalDate` | `null` |
| `queryForMap()` | `Map<String, Object>` | 空 Map |

为什么 `queryForInt()` 返回 0 而不是抛异常？因为业务代码中"查不到就默认0"是最常见的场景，不需要每次都 try-catch。如果需要区分"无结果"和"值为0"，建议使用 `queryForIntOptional()`。

### 列表查询

| 方法 | 返回类型 | 说明 |
|------|---------|------|
| `queryForList(Class)` | `List<T>` | 自动判断简单类型 vs Bean |
| `queryForList(RowMapper)` | `List<T>` | 自定义 RowMapper |
| `queryForList(FieldMapper)` | `List<T>` | 单列值列表 |
| `queryForList()` | `List<Map<String, Object>>` | Map 列表 |

### 集合查询

与 `queryForList` 对应，返回自动去重的 `Set<T>`（`LinkedHashSet` 实现，迭代顺序与查询结果顺序一致）：

```java
Set<Integer> ages = dba.select("AGE").from("T_USER").queryForSet(Integer.class);
// 25 岁的用户有多个也只出现一次

Set<User> users = dba.select().from("T_USER").queryForSet(User.class);
```

| 方法 | 返回类型 | 说明 |
|------|---------|------|
| `queryForSet(Class)` | `Set<T>` | 自动判断简单类型 vs Bean |
| `queryForSet(RowMapper)` | `Set<T>` | 自定义 RowMapper |
| `queryForSet(FieldMapper)` | `Set<T>` | 单列值去重 |

### Map 映射

将查询结果映射为一个 Map，key 由 `keyFunc` 从 ResultSet 中提取，value 可以是单列值、Bean 对象或整行 Map。
返回的 Map 是 `LinkedHashMap`，迭代顺序与查询结果顺序一致（要稳定就带 `orderBy`）：

```java
Map<String, String> nameMap = dba.select().from("T_USER")
    .queryToMap(rs -> rs.getString("ID"), rs -> rs.getString("NAME"));
// 结果: {"1" -> "Alice", "2" -> "Bob"}

Map<String, User> userMap = dba.select().from("T_USER")
    .queryToMap(rs -> rs.getString("ID"), User.class);
// 结果: {"1" -> User对象, "2" -> User对象}

Map<String, Map<String, Object>> allMap = dba.select().from("T_USER")
    .queryToMap(rs -> rs.getString("ID"));
// 结果: {"1" -> {ID:"1", NAME:"Alice", ...}, "2" -> {ID:"2", NAME:"Bob", ...}}
```

返回的总是保序的 `LinkedHashMap`，没有"换 Map 实现"的参数。确实需要 `TreeMap`、`EnumMap` 等特定实现时，在结果上自己包一层：

```java
Map<String, User> idMap = dba.select().from("T_USER")
    .queryToMap(rs -> rs.getString("ID"), User.class);
Map<String, User> sortedMap = new TreeMap<>(idMap);   // 按 key 排序
```

### 分组

将查询结果按 key 分组，value 为该 key 对应的记录列表。
返回的 Map 是 `LinkedHashMap`，分组 key 的迭代顺序按首次出现的顺序；组内元素顺序与查询结果一致（要稳定就带 `orderBy`）：

```java
Map<Integer, List<User>> ageGroups = dba.select().from("T_USER")
    .queryToGroup(rs -> rs.getInt("AGE"), User.class);
// 结果: {20 -> [User1, User3], 30 -> [User2]}

Map<String, List<String>> nameGroups = dba.select().from("T_USER")
    .queryToGroup(rs -> rs.getString("ID"), rs -> rs.getString("NAME"));

Map<String, List<Map<String, Object>>> groupMap = dba.select().from("T_USER")
    .queryToGroup(rs -> rs.getString("ID"));
```

### 逐行处理与整体处理

Sql 提供了两个 `query` 方法，可以直接操作 `ResultSet`，适合内置方法无法满足的场景：

```java
dba.select().from("T_USER").query(rs -> {
    System.out.println(rs.getString("NAME"));
});

List<User> users = dba.select().from("T_USER").query(rs -> {
    List<User> list = new ArrayList<>();
    while (rs.next()) {
        User user = new User();
        user.setId(rs.getString("ID"));
        user.setName(rs.getString("FIRST_NAME") + " " + rs.getString("LAST_NAME"));
        list.add(user);
    }
    return list;
});
```

- `query(RowCallbackHandler)`——逐行回调，无返回值，适合导出、统计等只处理不收集的场景
- `query(ResultSetExtractor)`——整体处理，自己控制 `rs.next()`，返回自定义结果，适合需要手动遍历 ResultSet 的场景

### 特殊查询

| 方法 | 返回类型 | 说明 |
|------|---------|------|
| `count()` | `int` | 总记录数 |
| `exist()` | `boolean` | 是否存在记录 |
| `queryPage(Class, pageNo, pageSize)` | `PageData<T>` | 分页查询 |
| `queryForTree(Class)` | `Tree<T>` | 树形结构 |

## 分页查询

```java
PageData<User> page = dba.select().from("T_USER")
    .orderBy("ID")
    .queryPage(User.class, pageNo, pageSize);
int total = page.getTotal();
List<User> data = page.getData();
```

分页查询和 `count()` 都会尽量使用 count 优化——将 `SELECT ... FROM ... ORDER BY ...` 优化为 `SELECT COUNT(*) FROM ...`，去除不必要的列和排序。包含 DISTINCT/GROUP BY/UNION 时自动禁用优化。如果不需要优化，可以调用 `disableCountOptimization()` 手动关闭。

## 限制行数

```java
dba.select().from("T_USER").limit(10).queryForList(User.class);
dba.select().from("T_USER").range(1, 10).queryForList(User.class);
```

## 树查询

`queryForTree` / `queryForWrapTree` 把平铺的 ID/PID 结果集自动组装为树形结构：

```java
Tree<OrgNode> tree = dba.select().from("T_ORG").orderBy("ID").queryForTree(OrgNode.class);
List<OrgNode> roots = tree.getRoots();
OrgNode node = tree.getNode("2"); // 通过 ID 快速查找任意节点
```

树的组装规则、`TreeObject` 包裹模式及 `TreeUtils` 工具方法详见[树结构](./tree)。

## RowMapper：结果映射的扩展点

`RowMapper` 是 Spring JDBC 提供的接口，负责将 `ResultSet` 的每一行映射为 Java 对象。rainbow-dbaccess 内置了多种实现，覆盖常见场景；当内置实现不满足需求时，可以自己实现 `RowMapper` 接口。

**内置 RowMapper：**

| RowMapper | 映射结果 | 说明 |
|-----------|---------|------|
| `BeanMapper<T>` | Java Bean | 最常用，通过 `PropInfoCache` 自动映射列名到属性 |
| `MapRowMapper` | `Map<String, Object>` | 行转 Map，支持 ignore/ignoreNull/setFieldMapper/post |
| `CamelCaseMapMapper` | `Map<String, Object>` | 继承 MapRowMapper，列名自动转驼峰 |
| `StringArrayRowMapper` | `String[]` | 行转字符串数组 |
| `ObjectArrayRowMapper` | `Object[]` | 行转对象数组，支持 setFieldMapper |
| `SingleColumnFieldRowMapper` | 单值 | 单列映射，通过 FieldMapper 转换 |

**MapRowMapper 增强：**

```java
MapRowMapper.create()
    .ignore("AGE", "SCORE")
    .ignoreNull()
    .post(m -> m.put("_extra", 1))
    .setFieldMapper("STATUS", EnumFieldMapper.of(Status.class))
    .setFieldMapper(3, EnumFieldMapper.of(Color.class));
```

`setFieldMapper` 支持按列名和按列索引两种方式设置 FieldMapper。

**自定义 RowMapper：**

当内置实现无法满足需求时，实现 `RowMapper` 接口即可。比如需要从 ResultSet 中做复杂计算、多列合并、或特殊的类型转换：

```java
public class UserSummaryMapper implements RowMapper<UserSummary> {
    @Override
    public UserSummary mapRow(ResultSet rs, int rowNum) throws SQLException {
        UserSummary summary = new UserSummary();
        summary.setId(rs.getString("ID"));
        summary.setDisplayName(rs.getString("FIRST_NAME") + " " + rs.getString("LAST_NAME"));
        summary.setTotalScore(rs.getInt("MATH_SCORE") + rs.getInt("ENGLISH_SCORE"));
        return summary;
    }
}

List<UserSummary> list = dba.select().from("T_USER").queryForList(new UserSummaryMapper());
```
