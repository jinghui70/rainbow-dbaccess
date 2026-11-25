# 真库集成测试

`src/test/java/io/github/jinghui70/rainbow/dbaccess/realdb/` 下的测试需要**真实数据库**才能运行，
因此默认不参与 `mvn test`。

## 隔离机制

- 这些测试类都带 `@Tag("real-db")`
- pom 里 surefire 默认配置 `<excludedGroups>real-db</excludedGroups>`
- `-Preal-db` profile 反向覆盖：只跑 `real-db`

所以：

```bash
mvn test              # 501 个单测，不含真库测试
mvn test -Preal-db    # 只跑真库测试
```

## 不依赖驱动 jar

测试代码用 `Class.forName` 反射加载驱动，**pom 里没有 MySQL/Oracle 驱动依赖**。
驱动在运行时通过参数加入类路径：

```bash
-Drealdb.driverJar=/path/to/mysql-connector-j.jar
```

pom 里**没有**把 `realdb.*` 映射成 `systemPropertyVariables`，因为未定义的 Maven 属性会展开成
空串，反而覆盖掉测试代码里的默认值。直接把 `-Drealdb.*` 传给 surefire fork 即可。

## 用法

### MySQL（默认）

```bash
mvn test -Preal-db \
  -Drealdb.driverJar=$HOME/.m2/repository/com/mysql/mysql-connector-j/9.6.0/mysql-connector-j-9.6.0.jar
```

默认连接 `jdbc:mysql://127.0.0.1:3306/frs`，用户 `root`，空密码。

### Oracle

```bash
mvn test -Preal-db \
  -Drealdb.driverJar=$HOME/.m2/repository/com/oracle/database/jdbc/ojdbc11/23.7.0.25.01/ojdbc11-23.7.0.25.01.jar \
  -Drealdb.url='jdbc:oracle:thin:@//127.0.0.1:1521/FREEPDB1' \
  -Drealdb.user=aqua \
  -Drealdb.password='Aqua#12345'
```

### 其它库

换 `realdb.url` 即可，驱动按 url 前缀推断（`jdbc:postgresql:`、`jdbc:sqlserver:`、`jdbc:h2:` 等）。
CTAS 的实现只用标准 SQL，因此**同一套用例可以在不同库上复用**。

## 可用参数

| 参数 | 默认值 | 说明 |
| --- | --- | --- |
| `realdb.url` | `jdbc:mysql://127.0.0.1:3306/frs?...` | JDBC url |
| `realdb.user` | `root` | 用户名 |
| `realdb.password` | 空 | 密码 |
| `realdb.driverJar` | 无 | 驱动 jar 路径，必须提供 |

## 连接管理

用 **HikariCP** 连接池（`test` scope），不用 `DriverManagerDataSource`。

`DriverManagerDataSource` 每个操作新开连接、用完即关，Oracle 对这种反复建连很敏感，
会随机报 `ORA-12516`（监听器没有可用处理程序）。换成连接池后稳定，且耗时从 4 秒降到 1.2 秒。

配置很朴素——`maximumPoolSize=2`，测试场景并发很低，主要目的是复用连接而不是提高并发。

测试结束时 `@AfterAll` 关闭池子。

## 数据安全

- 测试表统一用 `ZZ_IT_` 前缀，不会碰业务表
- 每个用例的 `@AfterEach` 清理自己创建的表
- 用例内部先 `dropQuietly`，可重复执行

## 连不上时

`@BeforeAll` 会先试连一次，失败时给出明确信息：

```
连不上 jdbc:mysql://127.0.0.1:13306/nodb，请检查 realdb.url/user/password，或启动对应数据库
```

缺驱动时：

```
缺少 JDBC 驱动 com.mysql.cj.jdbc.Driver，请把驱动加入测试类路径
```
