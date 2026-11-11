# Cnd 条件系统

## 设计哲学

Cnd 的设计原则就是**简单**。多数情况下操作符都是 EQ，所以不写默认就是 EQ，而且对 EQ 做了智能推导——传 null 自动变 IS NULL，传集合自动变 IN，传 Range 自动变 BETWEEN。**让简单的事情更简单，减少使用者的心智负担。**

## Cnd 三要素

每个 Cnd 条件由三要素组成：**字段名、操作符、条件值**。

- **字段名**：数据库列名
- **操作符**：`Op` 枚举，不指定时默认为 `EQ`
- **条件值**：普通值、集合、Range、子查询 Sql 对象均可，当 `Op` 为 `IS_NULL` 或 `IS_NOT_NULL` 时不需要这个参数

## 操作符一览

| 操作符 | SQL | 说明 |
|--------|-----|------|
| `EQ` | `=` | 等于（默认，支持智能推导） |
| `NE` | `!=` | 不等于 |
| `GT` | `>` | 大于 |
| `GE` | `>=` | 大于等于 |
| `LT` | `<` | 小于 |
| `LE` | `<=` | 小于等于 |
| `LIKE` | `LIKE` | 模糊匹配（两端加 %） |
| `LIKE_LEFT` | `LIKE` | 左模糊（右侧加 %） |
| `LIKE_RIGHT` | `LIKE` | 右模糊（左侧加 %） |
| `NOT_LIKE` | `NOT LIKE` | 不模糊匹配 |
| `NOT_LIKE_LEFT` | `NOT LIKE` | 左不模糊匹配 |
| `NOT_LIKE_RIGHT` | `NOT LIKE` | 右不模糊匹配 |
| `IN` | `IN` | 在集合中 |
| `NOT_IN` | `NOT IN` | 不在集合中 |
| `IS_NULL` | `IS NULL` | 为空 |
| `IS_NOT_NULL` | `IS NOT NULL` | 不为空 |

## Cnd 的产生方式

Sql 的 `where`、`and`、`or` 函数都会自动产生 Cnd 对象，这是最常见的使用方式：

```java
dba.select().from("T_USER")
    .where("AGE", Op.GT, 20)
    .and("NAME", "Alice")
    .or("STATUS", Status.ACTIVE)
    .queryForList(User.class);
```

也可以通过 `Cnd.where()` 函数手动创建 Cnd，`Cnd.where()`常用于创建**复合条件**的分支项：

## 复合条件：嵌套组合

`Cnd.and()` / `Cnd.or()` 可以嵌套组合，生成任意复杂的条件表达式。复合条件会自动简化：0 个条件返回 null，1 个条件返回自身。

```java
Cnd.or(
    Cnd.and(Cnd.where("A", v1), Cnd.where("B", v2)),
    Cnd.and(Cnd.where("C", v3), Cnd.where("D", v4))
)
// 生成: ((A=? AND B=?) OR (C=? AND D=?))
```

## 条件开关

```java
Cnd.where(name != null, "NAME", name)
Cnd.where(minAge != null, "AGE", Op.GT, minAge)
```

条件为 false 时返回 null，传入 `where(Cnd)` 时 null 被自动跳过。

## EQ 智能推导

当操作符为 EQ（默认）时，根据条件值类型自动推导：

| 传入值 | 推导结果 | 生成的 SQL |
|--------|---------|-----------|
| `Cnd.where("NAME", "Alice")` | EQ | `NAME=?` |
| `Cnd.where("NAME", null)` | IS NULL | `NAME IS NULL` |
| `Cnd.where("ID", Arrays.asList("1","2"))` | IN | `ID IN (?,?)` |
| `Cnd.where("AGE", Range.of(20, 30))` | BETWEEN | `AGE between ? and ?` |
| `Cnd.where("AGE", Range.of(30, null))` | >= | `AGE>=?` |
| `Cnd.where("AGE", Range.of(null, 50))` | <= | `AGE<=?` |
| `Cnd.where("AGE", Range.of(25, 25))` | = | `AGE=?` |
| `Cnd.where("NAME", Op.NE, null)` | IS NOT NULL | `NAME IS NOT NULL` |
| `Cnd.where("ID", Op.NE, list)` | NOT IN | `ID NOT IN (?,?)` |

```java
Cnd.where("NAME", Op.IS_NULL)     // 等价于 Cnd.isNull("NAME")
Cnd.where("NAME", Op.IS_NOT_NULL) // 等价于 Cnd.isNotNull("NAME")
```

## LIKE 变体

```java
Cnd.where("NAME", Op.LIKE, "lice")         // %lice%
Cnd.where("NAME", Op.LIKE_LEFT, "Ali")     // Ali%
Cnd.where("NAME", Op.LIKE_RIGHT, "ice")    // %ice
Cnd.where("NAME", Op.NOT_LIKE, "Alice")    // %Alice%
```

如果值本身已包含 `%`，则直接使用，不再额外添加。

## IN 条件中的 null 处理

```java
Cnd.where("NAME", Op.IN, Arrays.asList("Alice", null))
// 生成: (NAME=? OR NAME IS NULL)
```

IN 中的 null 会额外生成 `OR IS NULL` 条件。NOT IN 中的 null 被忽略（因为 `NOT IN NULL` 没有实际意义）。

## IN 列表自动拆分

Oracle 等数据库对 IN 列表元素数量有上限（ORA-01795，1000 个）。当 IN/NOT IN 的参数超过 1000 时，Cnd 会自动拆分为多组子表达式连接而成，无需手动处理：

- `IN` 拆分后用 `OR` 连接，`NOT IN` 拆分后用 `AND` 连接，两者语义都与原条件等价
- 参数不超过 1000 时行为不变

```java
// 1001 个 ID 自动拆成 2 组（1000 + 1）用 OR 连接：
// WHERE (ID IN (?,?,...) OR ID IN (?))
dba.select().from("T_USER").where("ID", Op.IN, ids).queryForList(User.class);
```

## 子查询作为条件值

条件值也可以是子查询 Sql 对象：

```java
Sql sub = dba.select("ID").from("T_USER").where("NAME", "Alice");
dba.select().from("T_ORDER")
    .where("USER_ID", Op.IN, sub)
    .queryForList(Order.class);
```

## 自定义条件与参数替换

业务自定义条件仍使用 `field / op / value / children` 结构。`Op.CUSTOM` 的值必须是
`CustomValue` 或包含 `type`、`value` 的 Map（兼容 JSON 反序列化）。
`type` 必须是非空白字符串，且已注册：

```java
CndResolver.register("ageAtLeast", (field, value) -> Cnd.where(field, Op.GE, value));
Cnd input = Cnd.where("AGE", Op.CUSTOM, new CustomValue("ageAtLeast", "@minAge@"));
Cnd resolved = CndResolver.resolve(input, Map.of("minAge", 18));
dba.select().from("T_USER").where(resolved).queryForList(User.class);
```

注册表线程安全，不允许重复注册同一类型。转换器接收已替换参数的内层 `value`，
返回普通 Cnd 或 AND/OR 条件组，不得返回 null 或包含 CUSTOM 的条件树。
未知类型、非法 CUSTOM 值和转换器返回 null 会抛出 `IllegalArgumentException`；业务转换器自身异常直接向上传播。
转换器负责保证返回的条件树不含 CUSTOM，resolver 不再遍历校验其结果；违反约定时由 `Cnd.toSql` 报错。
转换器返回的条件不会再次替换参数。

参数规则：

- `resolve(cnd)` 只转换 CUSTOM。params 为 null 或空 Map 时跳过参数解析，仍转换 CUSTOM。
- 仅整个字符串形如 `@code@` 时替换，code 非空且不包含 `@`；不替换字符串片段。
- 保留参数原始类型，包括集合和显式 null。非空 params 缺少引用的 code 时抛错。
- 替换结果不再次解析，例如参数值 `@other@` 会原样保留。
- 不解析 List、数组、Map、Range 等结构内部的参数；这些值保持原对象。
  可以把整个 value 写成 `@range@` 或 `@ids@`，由参数直接提供 Range、范围 Map、集合或数组。
- CUSTOM 使用内层 `CustomValue.value`（或 Map 的 `value`）应用同一规则，type 不做参数替换。

解析保留 AND/OR 层级，不修改输入，只重建变化节点及所在路径的列表；无变化时返回原对象。
结果与输入可能共享未变化节点和值，调用方应避免修改共享对象，转换器也应避免修改传入的值。
`where`、`and`、`Cnd.toSql` 不会自动解析；未解析的 CUSTOM 传入 SQL 会明确报错。

QueryDTO 在设置条件时递归校验输入条件的字段名，在生成 SQL 前自动转换 CUSTOM；转换结果由业务转换器负责。
需要参数替换时，由业务层显式调用 `CndResolver.resolve(cnd, params)`，再将结果传入查询。
