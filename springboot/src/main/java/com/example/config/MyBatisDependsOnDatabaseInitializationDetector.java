package com.example.config;

import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitializationDetector;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 让 MyBatis 的会话工厂和 Mapper 排在"数据库初始化"（也就是 Flyway 迁移）之后创建。
 *
 * 为什么需要：Spring Boot 只会让它自己认识的数据访问组件（JdbcTemplate、JPA 等）排在数据库初始化之后。
 * MyBatis 的这几个 Bean 不在它的认识范围内，于是空库启动时，Mapper 的初始化逻辑可能先跑，
 * 对着还没有表的库一查就报"表不存在"——线上库本来就有表，所以这个问题一直没暴露。
 *
 * 做法：实现 Spring Boot 的扩展点，在 META-INF/spring.factories 里登记。
 * 它返回的 Bean 名字，框架会自动加上对 Flyway 初始化器的 dependsOn。
 *
 * 按类型而不是按类名找：Mapper 的工厂类不止一种（通用 Mapper 用的是它自己的子类），
 * 而会话工厂是用配置类的工厂方法注册的，Bean 定义上的类名是配置类本身。
 */
public class MyBatisDependsOnDatabaseInitializationDetector implements DependsOnDatabaseInitializationDetector {

    private static final List<Class<?>> MYBATIS_BEAN_TYPES = List.of(
            SqlSessionFactoryBean.class, SqlSessionTemplate.class, MapperFactoryBean.class);

    @Override
    public Set<String> detect(ConfigurableListableBeanFactory beanFactory) {
        Set<String> names = new HashSet<>();
        for (Class<?> type : MYBATIS_BEAN_TYPES) {
            // 第三个参数 false：不为了判断类型而提前创建 Bean
            names.addAll(Arrays.asList(beanFactory.getBeanNamesForType(type, true, false)));
        }
        return names;
    }
}
