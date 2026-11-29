package com.example.timetoeat.qa.perf;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 시험용: DataSource 를 감싸 실행한 SQL 문 수를 센다. */
public final class StatementCounter {
    private static final List<String> SQLS = Collections.synchronizedList(new ArrayList<>());
    public static void reset() { SQLS.clear(); }
    public static int count() { return SQLS.size(); }
    public static List<String> sqls() { synchronized (SQLS) { return new ArrayList<>(SQLS); } }

    @TestConfiguration
    public static class Config {
        @Bean static BeanPostProcessor statementCountingDataSource() {
            return new BeanPostProcessor() {
                @Override public Object postProcessAfterInitialization(Object bean, String name) {
                    if (bean instanceof DataSource ds && !(Proxy.isProxyClass(bean.getClass()))) return wrapDs(ds);
                    return bean;
                }
            };
        }
    }

    private static Object call(Object target, java.lang.reflect.Method m, Object[] a) throws Throwable {
        try { return m.invoke(target, a); } catch (InvocationTargetException e) { throw e.getCause(); }
    }

    static DataSource wrapDs(DataSource ds) {
        return (DataSource) Proxy.newProxyInstance(StatementCounter.class.getClassLoader(), new Class[]{DataSource.class}, (p, m, a) -> {
            if (m.getName().equals("unwrap") && a[0] instanceof Class<?> c && c.isInstance(ds)) return ds;
            if (m.getName().equals("isWrapperFor") && a[0] instanceof Class<?> c && c.isInstance(ds)) return true;
            Object r = call(ds, m, a);
            return r instanceof Connection c ? wrapConn(c) : r;
        });
    }

    static Connection wrapConn(Connection conn) {
        return (Connection) Proxy.newProxyInstance(StatementCounter.class.getClassLoader(), new Class[]{Connection.class}, (p, m, a) -> {
            Object r = call(conn, m, a);
            if (r instanceof Statement st) {
                String sql = (m.getName().startsWith("prepare") && a != null && a.length > 0) ? String.valueOf(a[0]) : null;
                return wrapStmt(st, sql);
            }
            return r;
        });
    }

    static Statement wrapStmt(Statement st, String preparedSql) {
        List<Class<?>> ifaces = new ArrayList<>();
        for (Class<?> c : new Class[]{java.sql.CallableStatement.class, java.sql.PreparedStatement.class, Statement.class})
            if (c.isInstance(st)) { ifaces.add(c); }
        return (Statement) Proxy.newProxyInstance(StatementCounter.class.getClassLoader(), ifaces.toArray(new Class[0]), (p, m, a) -> {
            String n = m.getName();
            if (n.startsWith("execute") && !n.equals("executeBatch")) SQLS.add(a != null && a.length > 0 && a[0] instanceof String s ? s : preparedSql);
            if (n.equals("executeBatch")) SQLS.add("BATCH " + preparedSql);
            return call(st, m, a);
        });
    }
}
