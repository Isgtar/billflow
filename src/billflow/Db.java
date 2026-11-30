package billflow;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

/**
 * Minimal JDBC wrapper: connect, query, update, run a script.
 * No ORM and no connection pool - on purpose, so every SQL statement
 * stays visible and can be explained line by line.
 */
public class Db implements AutoCloseable {

    private final Connection conn;

    public Db(String url, String user, String password) throws SQLException {
        this.conn = DriverManager.getConnection(url, user, password);
        this.conn.setAutoCommit(true);
    }

    public Connection raw() {
        return conn;
    }

    /** Runs a query and returns rows keyed by lower-cased column label. */
    public List<Map<String, Object>> query(String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                int n = md.getColumnCount();
                List<Map<String, Object>> rows = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= n; i++) {
                        row.put(md.getColumnLabel(i).toLowerCase(Locale.ROOT), rs.getObject(i));
                    }
                    rows.add(row);
                }
                return rows;
            }
        }
    }

    /** Returns the first column of the first row, or null. */
    public Object scalar(String sql, Object... args) throws SQLException {
        List<Map<String, Object>> rows = query(sql, args);
        if (rows.isEmpty()) return null;
        return rows.get(0).values().iterator().next();
    }

    public int update(String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, args);
            return ps.executeUpdate();
        }
    }

    /** Executes every statement in a .sql file (split on ';', '--' comment lines dropped). */
    public void runScript(Path file) throws SQLException, IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n")) {
            String t = line.strip();
            if (t.startsWith("--") || t.isEmpty()) continue;
            sb.append(line).append('\n');
        }
        for (String stmt : sb.toString().split(";")) {
            String s = stripTrailingComment(stmt.strip());
            if (s.isEmpty()) continue;
            try (Statement st = conn.createStatement()) {
                st.execute(s);
            }
        }
    }

    /** Drops a trailing "-- ..." comment that follows the last token of a statement. */
    private static String stripTrailingComment(String s) {
        String[] parts = s.split("\\R");
        StringBuilder out = new StringBuilder();
        for (String line : parts) {
            String t = line.strip();
            if (t.startsWith("--")) continue;
            out.append(line).append('\n');
        }
        return out.toString().strip();
    }

    private static void bind(PreparedStatement ps, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
    }

    @Override
    public void close() throws SQLException {
        conn.close();
    }
}
