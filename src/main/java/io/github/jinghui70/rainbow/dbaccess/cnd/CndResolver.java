package io.github.jinghui70.rainbow.dbaccess.cnd;

import cn.hutool.core.lang.Assert;
import cn.hutool.core.map.MapUtil;
import cn.hutool.core.util.StrUtil;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 业务层在 where/and 前显式解析条件。不会修改输入树，只重建变化路径。
 * <p>结果可能与输入共享未变化的节点和值，调用方应避免修改共享对象。
 */
public class CndResolver {

    private static final ConcurrentMap<String, CndConverter> CONVERTERS = new ConcurrentHashMap<>();

    private CndResolver() {
    }

    /** 注册业务转换器，类型非空且不允许重复注册。 */
    public static void register(String customType, CndConverter converter) {
        Assert.isTrue(StrUtil.isNotBlank(customType), "customType cannot be blank");
        Assert.notNull(converter, "converter cannot be null");
        Assert.isTrue(CONVERTERS.putIfAbsent(customType, converter) == null,
                "customType already registered: {}", customType);
    }

    /** 只转换 CUSTOM，null 条件返回 null。 */
    public static Cnd resolve(Cnd cnd) {
        return resolve(cnd, null);
    }

    /**
     * 一次遍历解析条件树。params 为 null 或空时跳过参数解析。
     * 仅当整个 value 为 @code@ 字符串时替换；不解析容器内部，替换结果不再解析。
     */
    public static Cnd resolve(Cnd cnd, Map<String, ?> params) {
        if (cnd == null) return null;
        if (cnd.getOp() == Op.CUSTOM) {
            Object value = cnd.getValue();
            String customType;
            Object innerValue;
            if (value instanceof CustomValue custom) {
                customType = custom.getType();
                innerValue = custom.getValue();
            } else if (value instanceof Map<?, ?> map) {
                customType = MapUtil.getStr(map, "type");
                innerValue = map.get("value");
            } else {
                throw new IllegalArgumentException("CUSTOM value must be CustomValue or Map");
            }
            Assert.isTrue(StrUtil.isNotBlank(customType), "customType cannot be blank");
            CndConverter converter = CONVERTERS.get(customType);
            Assert.notNull(converter, "unknown customType: {}", customType);
            Cnd converted = converter.convert(cnd.getField(), resolveValue(innerValue, params));
            Assert.notNull(converted, "converter must not return null: {}", customType);
            return converted;
        }
        List<Cnd> children = cnd.getChildren();
        if (children != null) {
            List<Cnd> resolved = children;
            for (int i = 0; i < children.size(); i++) {
                Cnd child = resolve(children.get(i), params);
                if (child != children.get(i)) {
                    if (resolved == children) resolved = new ArrayList<>(children);
                    resolved.set(i, child);
                }
            }
            return (resolved == children) ? cnd : new Cnd(cnd.getField(), resolved);
        } else {
            Object value = resolveValue(cnd.getValue(), params);
            return (value == cnd.getValue()) ? cnd : Cnd.where(cnd.getField(), cnd.getOp(), value);
        }
    }

    private static Object resolveValue(Object value, Map<String, ?> params) {
        if (params == null || params.isEmpty()) return value;
        if (value instanceof String str) {
            if (str.length() > 2 && str.charAt(0) == '@' && str.charAt(str.length() - 1) == '@'
                    && str.indexOf('@', 1) == str.length() - 1) {
                String code = str.substring(1, str.length() - 1);
                Assert.isTrue(params.containsKey(code), "missing condition parameter: {}", code);
                return params.get(code);
            }
        }
        return value;
    }
}
