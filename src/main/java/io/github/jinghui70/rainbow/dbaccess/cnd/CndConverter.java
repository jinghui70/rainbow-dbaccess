package io.github.jinghui70.rainbow.dbaccess.cnd;

/**
 * 业务条件转换器。返回非 null 的普通条件或条件组，不得包含 CUSTOM。
 * <p>转换器负责保证此约定，resolver 不再遍历校验返回的条件树。
 */
@FunctionalInterface
public interface CndConverter {

    /** value 已完成参数替换；返回值不会再次进行参数替换。 */
    Cnd convert(String field, Object value);
}
