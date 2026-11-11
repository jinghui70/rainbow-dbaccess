package io.github.jinghui70.rainbow.dbaccess;

import cn.hutool.json.JSONUtil;
import io.github.jinghui70.rainbow.dbaccess.cnd.*;
import io.github.jinghui70.rainbow.dbaccess.crud.QueryDTO;
import io.github.jinghui70.rainbow.dbaccess.sql.Range;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CndResolverTest extends BaseTest {

    private String register(CndConverter converter) {
        String type = UUID.randomUUID().toString();
        CndResolver.register(type, converter);
        return type;
    }

    @Test
    void customMapAndBeanKeepNestedGroups() {
        String type = register((field, value) -> Cnd.or(Cnd.where(field, value), Cnd.isNull(field)));
        Cnd input = JSONUtil.toBean("{\"field\":\"AGE\",\"op\":\"CUSTOM\",\"value\":{\"type\":\""
                + type + "\",\"value\":\"@age@\"}}", Cnd.class);
        Cnd other = Cnd.where("NAME", "Alice");
        Cnd tree = Cnd.and(other, Cnd.or(input, Cnd.where("ID", 1)));
        Cnd result = CndResolver.resolve(tree, Map.of("age", 18));
        assertEquals(tree.getField(), result.getField());
        assertSame(other, result.getChildren().get(0));
        Cnd converted = result.getChildren().get(1).getChildren().get(0);
        assertEquals(18, converted.getChildren().get(0).getValue());
        assertEquals(Op.CUSTOM, input.getOp());
        assertEquals("@age@", ((Map<?, ?>) input.getValue()).get("value"));
        Cnd bean = Cnd.where("AGE", Op.CUSTOM, new CustomValue(type, 20));
        assertEquals(20, CndResolver.resolve(bean).getChildren().get(0).getValue());
        assertEquals(List.of("Alice", 18, 1),
                dba.select().from("T_USER").where(result).getParams());
    }

    @Test
    void identityAndOnlyChangedPaths() {
        Cnd unchanged = Cnd.where("AGE", List.of(18, 20));
        Cnd leaf = Cnd.where("NAME", "@name@");
        Cnd tree = Cnd.and(unchanged, Cnd.or(leaf, unchanged));
        assertSame(tree, CndResolver.resolve(tree));
        assertSame(tree, CndResolver.resolve(tree, Map.of()));
        assertSame(unchanged, CndResolver.resolve(unchanged, Map.of("name", "Alice")));
        Cnd result = CndResolver.resolve(tree, Map.of("name", "Alice"));
        assertNotSame(tree, result);
        assertNotSame(tree.getChildren(), result.getChildren());
        assertSame(unchanged, result.getChildren().get(0));
        assertSame(unchanged, result.getChildren().get(1).getChildren().get(1));
        assertEquals("@name@", leaf.getValue());
        assertNull(CndResolver.resolve(null));
    }

    @Test
    void parameterTypesMissingNullAndNoSecondPass() {
        Map<String, Object> params = new HashMap<>();
        params.put("x", "@missing@");
        params.put("nil", null);
        params.put("ids", List.of(1, 2));
        assertEquals("@missing@", CndResolver.resolve(Cnd.where("F", "@x@"), params).getValue());
        assertNull(CndResolver.resolve(Cnd.where("F", "@nil@"), params).getValue());
        assertSame(params.get("ids"), CndResolver.resolve(Cnd.where("F", "@ids@"), params).getValue());
        assertThrows(IllegalArgumentException.class, () -> CndResolver.resolve(Cnd.where("F", "@absent@"), params));
        for (String literal : List.of("prefix @x@", "@x@ suffix", "@x@@nil@", "@@")) {
            Cnd cnd = Cnd.where("F", literal);
            assertSame(cnd, CndResolver.resolve(cnd, params));
        }
    }

    @Test
    void containersAreNotParsed() {
        Range<String> range = new Range<>();
        range.setFrom("@min@");
        range.setTo("@max@");
        String type = register(Cnd::where);
        for (Object value : List.of(List.of("@min@", "@max@"),
                new Object[]{"@min@", "@max@"},
                Map.of("from", "@min@", "to", "@max@"), range)) {
            // 即使容器内的 code 未提供，也不解析或报错。
            Cnd original = Cnd.where("AGE", value);
            Map<String, Integer> params = Map.of("other", 1);
            assertSame(original, CndResolver.resolve(original, params));
            Cnd custom = Cnd.where("AGE", Op.CUSTOM, new CustomValue(type, value));
            assertSame(value, CndResolver.resolve(custom, params).getValue());
        }
    }

    @Test
    void customInnerParametersAreResolvedOnceAndEmptyParamsAreSkipped() {
        String type = register((field, value) -> Cnd.where(field, value));
        Cnd custom = Cnd.where("AGE", Op.CUSTOM, new CustomValue(type, "@age@"));
        assertEquals("@age@", CndResolver.resolve(custom, Map.of()).getValue());
        assertEquals("@next@", CndResolver.resolve(custom, Map.of("age", "@next@")).getValue());
        assertThrows(IllegalArgumentException.class,
                () -> CndResolver.resolve(custom, Map.of("other", 1)));
        Map<String, Object> params = new HashMap<>();
        params.put("age", null);
        assertNull(CndResolver.resolve(custom, params).getValue());
        String outputType = register((field, value) -> Cnd.where(field, "@unresolved@"));
        assertEquals("@unresolved@", CndResolver.resolve(Cnd.where("AGE", Op.CUSTOM,
                new CustomValue(outputType, "@age@")), params).getValue());
    }

    @Test
    void wholeValueCanBeReplacedWithRangeMapCollectionOrArray() {
        for (Object value : List.of(List.of(18, 30), new Object[]{18, 30},
                Map.of("from", 18, "to", 30), Range.of(18, 30))) {
            Cnd original = Cnd.where("AGE", "@value@");
            Cnd resolved = CndResolver.resolve(original, Map.of("value", value));
            assertSame(value, resolved.getValue());
            assertEquals(List.of(18, 30), dba.select().from("T_USER").where(resolved).getParams());
            assertEquals("@value@", original.getValue());
        }
    }

    @Test
    void registrationAndConversionFailures() {
        String type = register(Cnd::where);
        assertThrows(IllegalArgumentException.class, () -> CndResolver.register(type, Cnd::where));
        assertThrows(IllegalArgumentException.class, () -> CndResolver.register(" ", Cnd::where));
        assertThrows(IllegalArgumentException.class, () -> CndResolver.register("null-converter", null));
        for (Object invalid : Arrays.asList(null, 1, Map.of(), Map.of("type", " "),
                Map.of("type", 1), new CustomValue(null, 1), new CustomValue("unknown", 1))) {
            assertThrows(IllegalArgumentException.class,
                    () -> CndResolver.resolve(Cnd.where("F", Op.CUSTOM, invalid)));
        }
        String nullType = register((f, v) -> null);
        assertThrows(IllegalArgumentException.class, () -> CndResolver.resolve(
                Cnd.where("F", Op.CUSTOM, new CustomValue(nullType, 1))));
        RuntimeException failure = new IllegalStateException("business error");
        String throwing = register((f, v) -> { throw failure; });
        assertSame(failure, assertThrows(IllegalStateException.class, () -> CndResolver.resolve(
                Cnd.where("F", Op.CUSTOM, new CustomValue(throwing, 1)))));
    }

    @Test
    void registrationIsAtomic() throws Exception {
        String type = UUID.randomUUID().toString();
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            AtomicInteger successes = new AtomicInteger();
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) tasks.add(() -> {
                try {
                    CndResolver.register(type, Cnd::where);
                    successes.incrementAndGet();
                } catch (IllegalArgumentException expected) {
                    assertTrue(expected.getMessage().contains("already registered"));
                }
                return null;
            });
            for (Future<Void> future : executor.invokeAll(tasks)) future.get();
            assertEquals(1, successes.get());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void unresolvedCustomFailsBeforeRangeAndSubqueryHandling() {
        for (Object value : List.of(Map.of("type", "x"), Range.of(1, 2), dba.select().from("T_USER"))) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> dba.select().from("T_USER").where(Cnd.where("F", Op.CUSTOM, value)));
            assertTrue(error.getMessage().contains("unresolved CUSTOM"));
        }
    }

    @Test
    void queryDtoResolvesClientConditions() {
        String type = register(Cnd::where);
        Cnd input = Cnd.where("AGE", Op.CUSTOM, Map.of("type", type, "value", 18));
        QueryDTO dto = new QueryDTO().setEntity("T_USER");
        dto.setCnds(List.of(input));
        assertEquals(List.of(18), dto.getSql(dba).getParams());
        assertSame(input, dto.getCnds().get(0));
        assertEquals(Op.CUSTOM, input.getOp());
        dto.setCnds(List.of(Cnd.where("AGE", Op.CUSTOM, new CustomValue(type, 20))));
        assertEquals(List.of(20), dto.getSql(dba).getParams());
        assertThrows(IllegalArgumentException.class, () -> dto.setCnds(List.of(
                Cnd.and(Cnd.where("AGE", 18), Cnd.where("bad;field", 1)))));
    }
}
