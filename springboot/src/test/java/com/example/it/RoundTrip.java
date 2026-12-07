package com.example.it;

import javax.persistence.Transient;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 往返断言：实体从数据库读出来之后，它的每一个"入库字段"都必须有值。
 *
 * 这类问题（列名没映射上，字段静默为 null）不会抛异常、不会让接口报错，
 * 只会在很久以后表现为"定时任务没生效""页面上某一项总是空的"。
 * 所以断言方式要反过来：不是"我关心的字段对不对"，而是"有没有哪个字段是空的"。
 */
public final class RoundTrip {

    private static final String[] NONE = {};

    private RoundTrip() {
    }

    public static void assertFullyMapped(Object entity, String... extraRequired) {
        assertFullyMapped(entity, extraRequired, NONE);
    }

    /**
     * @param entity         从数据库查出来的实体
     * @param extraRequired  额外要求非空的字段名。用于联表查询带出来的展示字段（它们标了 @Transient，
     *                       默认会被跳过），比如举报列表里的举报人昵称
     * @param notSelected    这条查询有意不取的列对应的字段名。它们允许为 null，但必须显式声明——
     *                       不声明的话，工具分不清"有意不取"和"忘了映射"
     */
    public static void assertFullyMapped(Object entity, String[] extraRequired, String[] notSelected) {
        assertNotNull(entity, "查询没有返回实体");
        List<String> extra = Arrays.asList(extraRequired);
        List<String> skipped = Arrays.asList(notSelected);
        List<String> empty = new ArrayList<>();
        for (Field field : entity.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                continue;
            }
            boolean notPersisted = field.isAnnotationPresent(Transient.class);
            if (notPersisted && !extra.contains(field.getName())) {
                continue;
            }
            if (skipped.contains(field.getName())) {
                continue;
            }
            field.setAccessible(true);
            try {
                if (field.get(entity) == null) {
                    empty.add(field.getName());
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("读取字段失败: " + field.getName(), e);
            }
        }
        assertTrue(empty.isEmpty(), () -> entity.getClass().getSimpleName()
                + " 的这些字段没有从数据库映射出来（库里对应的列有值）: " + empty);
    }
}
