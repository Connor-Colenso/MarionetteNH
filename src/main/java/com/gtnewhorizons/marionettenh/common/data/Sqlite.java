package com.gtnewhorizons.marionettenh.common.data;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;

/**
 * Read only queries on a SQLite file, with whatever SQLite driver a mod already put on the classpath. Marionette
 * doesn't
 * ship one, it's 10MB of natives for something only a few mods need.
 */
public final class Sqlite {

    private static final String URL_PREFIX = "jdbc:sqlite:";
    private static final int BLOB_PREVIEW = 64;

    private Sqlite() {}

    public static Deferred query(File gameDir, Map<String, Object> args) {
        File file = resolve(gameDir, (String) args.get("file"));
        String sql = (String) args.get("query");
        int limit = ((Long) args.get("limit")).intValue();
        Driver driver = driver();
        long deadline = System.currentTimeMillis() + (long) (((Number) args.get("timeout")).doubleValue() * 1000);
        // A big table can take a while and the game shouldn't stall for it.
        CompletableFuture<Object> future = CompletableFuture.supplyAsync(() -> {
            try {
                return run(driver, file, sql, limit);
            } catch (SQLException e) {
                throw new CommandException("sql_error", e.getMessage());
            }
        });
        return phase -> {
            if (!future.isDone()) {
                if (System.currentTimeMillis() > deadline) {
                    future.cancel(true);
                    throw new CommandException("timeout", "the query is still running");
                }
                return null;
            }
            try {
                return future.get();
            } catch (ExecutionException e) {
                if (e.getCause() instanceof CommandException) throw (CommandException) e.getCause();
                throw new CommandException("sql_error", String.valueOf(e.getCause()));
            }
        };
    }

    static File resolve(File gameDir, String path) {
        try {
            File root = gameDir.getCanonicalFile();
            File file = new File(path).isAbsolute() ? new File(path).getCanonicalFile()
                : new File(root, path).getCanonicalFile();
            if (!file.toPath()
                .startsWith(root.toPath())) {
                throw new CommandException("bad_args", "file has to be inside the game folder " + root);
            }
            if (!file.isFile()) throw new CommandException("not_found", "no file at " + file);
            return file;
        } catch (IOException e) {
            throw new CommandException("bad_args", "bad file path: " + e.getMessage());
        }
    }

    private static Driver driver() {
        Enumeration<Driver> registered = DriverManager.getDrivers();
        while (registered.hasMoreElements()) {
            Driver driver = registered.nextElement();
            if (accepts(driver)) return driver;
        }
        ClassLoader loader = Sqlite.class.getClassLoader();
        try {
            Object made = Class.forName("org.sqlite.JDBC", true, loader)
                .getDeclaredConstructor()
                .newInstance();
            if (made instanceof Driver && accepts((Driver) made)) return (Driver) made;
        } catch (ReflectiveOperationException | LinkageError e) {
            // No plain org.sqlite on the classpath, a relocated copy can still turn up through its service file.
        }
        try {
            for (Driver driver : ServiceLoader.load(Driver.class, loader)) {
                if (accepts(driver)) return driver;
            }
        } catch (Throwable t) {
            // A broken service entry from some other mod.
        }
        throw new CommandException(
            "no_driver",
            "no SQLite JDBC driver in this game. Marionette uses the one a mod brings, Tempora has one");
    }

    private static boolean accepts(Driver driver) {
        try {
            return driver.acceptsURL(URL_PREFIX + "x.db");
        } catch (SQLException e) {
            return false;
        }
    }

    private static Map<String, Object> run(Driver driver, File file, String sql, int limit) throws SQLException {
        Properties props = new Properties();
        // SQLITE_OPEN_READONLY. Writes fail in SQLite itself, whatever the query says.
        props.setProperty("open_mode", "1");
        try (Connection connection = driver.connect(URL_PREFIX + file.getAbsolutePath(), props);
            Statement statement = connection.createStatement()) {
            statement.setMaxRows(limit + 1);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("file", file.getPath());
            out.put(
                "driver",
                driver.getClass()
                    .getName() + " "
                    + driver.getMajorVersion()
                    + "."
                    + driver.getMinorVersion());
            if (!statement.execute(sql)) {
                out.put("updated", (long) statement.getUpdateCount());
                return out;
            }
            try (ResultSet rows = statement.getResultSet()) {
                ResultSetMetaData meta = rows.getMetaData();
                List<Object> columns = new ArrayList<>();
                for (int i = 1; i <= meta.getColumnCount(); i++) columns.add(meta.getColumnLabel(i));
                List<Object> table = new ArrayList<>();
                boolean truncated = false;
                while (rows.next()) {
                    if (table.size() >= limit) {
                        truncated = true;
                        break;
                    }
                    List<Object> row = new ArrayList<>();
                    for (int i = 1; i <= columns.size(); i++) row.add(value(rows.getObject(i)));
                    table.add(row);
                }
                out.put("columns", columns);
                out.put("rows", table);
                out.put("count", (long) table.size());
                out.put("truncated", truncated);
            }
            return out;
        }
    }

    private static Object value(Object raw) {
        if (raw == null || raw instanceof String || raw instanceof Boolean) return raw;
        if (raw instanceof Double || raw instanceof Float) return ((Number) raw).doubleValue();
        if (raw instanceof Number) return ((Number) raw).longValue();
        if (raw instanceof byte[]) {
            byte[] bytes = (byte[]) raw;
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < Math.min(bytes.length, BLOB_PREVIEW); i++) hex.append(String.format("%02x", bytes[i]));
            Map<String, Object> blob = new LinkedHashMap<>();
            blob.put("blobBytes", (long) bytes.length);
            blob.put("hex", hex.toString());
            return blob;
        }
        return String.valueOf(raw);
    }
}
