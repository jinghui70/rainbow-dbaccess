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
