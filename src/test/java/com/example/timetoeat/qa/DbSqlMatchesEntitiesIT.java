package com.example.timetoeat.qa;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * db/*.sql 이 엔티티와 같은 모양을 만들고, 두 번 돌려도 같은지 본다.
 *
 * 운영 DB 는 ddl-auto=validate 라 표·열·색인을 db/*.sql 로만 바꾼다. 시험 DB 는 엔티티로 만든다(ddl create).
 * 둘이 어긋나면(색인 이름·열 순서가 다름, 운영에만 있는 색인) 시험은 통과해도 운영 쿼리 계획이 다르다. validate 는 색인을 보지 않는다.
 *
 * 방법: 엔티티로 만든 시험 DB 의 표를 빈 연습 스키마에 그대로 복사하고, 그 위에 db/*.sql 을 하나씩 두 번 돌린다.
 * 엔티티와 SQL 이 같은 모양이면 SQL 은 아무것도 바꾸지 않아야 한다(운영처럼 "이미 적용된 DB"에 다시 돌린 것과 같다).
 * 실행 규칙은 운영 migrate.sh 와 같다: SET @·PREPARE 를 쓰는 파일은 스스로 "있으면 건너뜀"을 하므로 통째로,
 * 나머지는 문장마다 돌리고 "이미 있음" 오류(1050 표, 1060 열, 1061 색인, 1826 외래 키)와
 * 나중 파일이 VARCHAR 로 넓힌 열을 ENUM 으로 되돌리는 예전 MODIFY 는 건너뛴다.
 */
class DbSqlMatchesEntitiesIT extends QaIntegrationSupport {
    private static final String SCRATCH = "qa_db_sql_replay";
    private static final Set<Integer> ALREADY_EXISTS = Set.of(1050, 1060, 1061, 1826);
    private static final Pattern MODIFY_TO_ENUM =
            Pattern.compile("(?is)^ALTER\\s+TABLE\\s+(\\w+)\\s+MODIFY\\s+(?:COLUMN\\s+)?(\\w+)\\s+ENUM\\s*\\(.*");

    /**
     * 엔티티로 적을 수 없어 SQL 만 만드는 DB 안전장치(파일 → 생겨도 되는 것). 이것 말고는 SQL 이 엔티티 모양을 바꾸면 안 된다.
     * 시험 DB 에는 이것들이 없다는 뜻이기도 하다(validate 는 엔티티에 없는 열·색인을 보지 않는다).
     */
    private static final Map<String, Set<String>> SQL_ONLY = Map.of(
            // 대기 중(PENDING) 쌍만 유일하게 하는 식 인덱스
            "invitation_pending_unique.sql", Set.of("idx invitation.uk_invitation_pending_pair", "con invitation.uk_invitation_pending_pair"),
            // 사용 중 코드·쿠폰 유일 키용 생성 열(STORED GENERATED)과 그 유일 키
            "coupon_redemption.sql", Set.of(
                    "col coupon_redemption.active_code", "col coupon_redemption.active_coupon_id", "col coupon_redemption.approved_coupon_id",
                    "con coupon_redemption.uk_coupon_redemption_active_code", "con coupon_redemption.uk_coupon_redemption_active_coupon",
                    "con coupon_redemption.uk_coupon_redemption_approved_coupon",
                    "idx coupon_redemption.uk_coupon_redemption_active_code", "idx coupon_redemption.uk_coupon_redemption_active_coupon",
                    "idx coupon_redemption.uk_coupon_redemption_approved_coupon"));

    @Autowired DataSource dataSource;

    @Test
    void everyDbSqlIsANoOpOnTheEntitySchemaAndCanRunTwice() throws Exception {
        List<String> problems = new ArrayList<>();
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            String app = c.getCatalog();
            try {
                copyEntitySchema(st, app);
                Map<String, String> entity = shape(st);
                assertTrue(entity.containsKey("tbl invitation"), "엔티티 표가 복사됨");
                for (Path file : sqlFiles()) {
                    String name = file.getFileName().toString();
                    Map<String, String> before = shape(st);
                    for (int round = 1; round <= 2; round++) {
                        try {
                            run(c, st, Files.readString(file, StandardCharsets.UTF_8));
                        } catch (SQLException e) {
                            problems.add(name + " " + round + "번째 실행 오류: " + e.getErrorCode() + " " + e.getMessage());
                            break;
                        }
                        Map<String, String> after = shape(st);
                        Set<String> allowed = round == 1 ? SQL_ONLY.getOrDefault(name, Set.of()) : Set.of();
                        String diff = diff(before, after, allowed);
                        if (!diff.isEmpty()) problems.add(name + (round == 1 ? " 엔티티와 다름: " : " 두 번째 실행이 또 바꿈: ") + diff);
                        before = after;
                    }
                }
            } finally {
                st.execute("use `" + app + "`");
                st.execute("drop database if exists " + SCRATCH);
            }
        }
        assertEquals(List.of(), problems, String.join("\n", problems));
    }

    private static List<Path> sqlFiles() throws Exception {
        try (Stream<Path> s = Files.list(Path.of("db"))) {
            List<Path> files = s.filter(p -> p.getFileName().toString().endsWith(".sql")).sorted().toList();
            assertFalse(files.isEmpty(), "db/*.sql 이 있어야 함(작업 폴더가 저장소 맨 위)");
            return files;
        }
    }

    /** 시험 DB 의 표를 외래 키까지 그대로 연습 스키마에 만든다. SHOW CREATE TABLE 은 같은 스키마 표를 이름만으로 가리킨다. */
    private static void copyEntitySchema(Statement st, String app) throws SQLException {
        st.execute("drop database if exists " + SCRATCH);
        st.execute("create database " + SCRATCH);
        List<String> tables = new ArrayList<>();
        try (ResultSet rs = st.executeQuery("select table_name from information_schema.tables where table_schema = '" + app
                + "' and table_type = 'BASE TABLE' order by 1")) {
            while (rs.next()) tables.add(rs.getString(1));
        }
        List<String> ddl = new ArrayList<>();
        for (String t : tables) {
            try (ResultSet rs = st.executeQuery("show create table `" + app + "`.`" + t + "`")) {
                rs.next();
                ddl.add(rs.getString(2));
            }
        }
        st.execute("use " + SCRATCH);
        st.execute("set foreign_key_checks = 0");
        for (String d : ddl) st.execute(d);
        st.execute("set foreign_key_checks = 1");
    }

    private static void run(Connection c, Statement st, String script) throws SQLException {
        if (Pattern.compile("(?im)^\\s*PREPARE\\s").matcher(script).find()) {
            // 세션 변수가 이어져야 해서 한 연결에서 문장을 차례로 돈다(스스로 확인하는 파일)
            for (String sql : statements(script)) st.execute(sql);
            return;
        }
        for (String sql : statements(script)) {
            Matcher m = MODIFY_TO_ENUM.matcher(sql);
            if (m.matches() && columnType(st, m.group(1), m.group(2)).startsWith("varchar")) continue;
            try {
                st.execute(sql);
            } catch (SQLException e) {
                if (!ALREADY_EXISTS.contains(e.getErrorCode())) throw e;
            }
        }
    }

    private static String columnType(Statement st, String table, String column) throws SQLException {
        try (ResultSet rs = st.executeQuery("select column_type from information_schema.columns where table_schema = database()"
                + " and table_name = '" + table + "' and column_name = '" + column + "'")) {
            return rs.next() ? rs.getString(1).toLowerCase() : "";
        }
    }

    /** `--` 주석을 빼고 따옴표 밖 세미콜론으로 나눈다. db/*.sql 은 DELIMITER·프로시저를 쓰지 않는다. */
    static List<String> statements(String script) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < script.length(); i++) {
            char ch = script.charAt(i);
            if (quote == 0 && ch == '-' && i + 1 < script.length() && script.charAt(i + 1) == '-') {
                while (i < script.length() && script.charAt(i) != '\n') i++;
                cur.append('\n');
                continue;
            }
            if (quote == 0 && (ch == '\'' || ch == '"' || ch == '`')) quote = ch;
            else if (quote != 0 && ch == quote) quote = 0;
            if (quote == 0 && ch == ';') {
                if (!cur.toString().isBlank()) out.add(cur.toString().strip());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        if (!cur.toString().isBlank()) out.add(cur.toString().strip());
        return out;
    }

    /** 연습 스키마의 표·열(타입·NULL·기본값)·색인(열 순서·유일)·제약 이름. */
    private static Map<String, String> shape(Statement st) throws SQLException {
        Map<String, String> m = new TreeMap<>();
        String where = " where table_schema = '" + SCRATCH + "'";
        try (ResultSet rs = st.executeQuery("select table_name from information_schema.tables" + where)) {
            while (rs.next()) m.put("tbl " + rs.getString(1), "");
        }
        try (ResultSet rs = st.executeQuery("select table_name, column_name, column_type, is_nullable, column_default, extra"
                + " from information_schema.columns" + where)) {
            while (rs.next()) m.put("col " + rs.getString(1) + "." + rs.getString(2),
                    rs.getString(3) + " null=" + rs.getString(4) + " default=" + rs.getString(5) + " " + rs.getString(6));
        }
        try (ResultSet rs = st.executeQuery("select table_name, index_name, non_unique,"
                + " group_concat(coalesce(column_name, expression) order by seq_in_index separator ',')"
                + " from information_schema.statistics" + where + " group by table_name, index_name, non_unique")) {
            while (rs.next()) m.put("idx " + rs.getString(1) + "." + rs.getString(2),
                    (rs.getInt(3) == 0 ? "unique " : "") + "(" + rs.getString(4) + ")");
        }
        try (ResultSet rs = st.executeQuery("select table_name, constraint_name, constraint_type"
                + " from information_schema.table_constraints" + where)) {
            while (rs.next()) m.put("con " + rs.getString(1) + "." + rs.getString(2), rs.getString(3));
        }
        return m;
    }

    private static String diff(Map<String, String> a, Map<String, String> b, Set<String> allowedNew) {
        List<String> out = new ArrayList<>();
        Set<String> keys = new TreeSet<>(a.keySet());
        keys.addAll(b.keySet());
        for (String k : keys) {
            if (!a.containsKey(k) && allowedNew.contains(k)) continue;
            if (!b.containsKey(k)) out.add("없어짐 " + k + " " + a.get(k));
            else if (!a.containsKey(k)) out.add("생김 " + k + " " + b.get(k));
            else if (!a.get(k).equals(b.get(k))) out.add("바뀜 " + k + " " + a.get(k) + " -> " + b.get(k));
        }
        return String.join("; ", out);
    }
}
