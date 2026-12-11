/* POLAR DIFF */
/*
 * See the LICENSE file in the project root for more information.
 */

package org.postgresql.test.jdbc2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.postgresql.core.BaseConnection;
import org.postgresql.core.Oid;
import org.postgresql.core.TypeInfo;
import org.postgresql.util.PSQLState;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Array;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

@EnabledIfEnvironmentVariable(named = "POLARDBO_JDBC_URL", matches = ".+")
class PolarCdcTest {
  private static Connection connect(String threshold) throws Exception {
    Properties info = new Properties();
    info.setProperty("user", System.getenv("POLARDBO_USERNAME"));
    info.setProperty("password", System.getenv("POLARDBO_PASSWORD"));
    info.setProperty("prepareThreshold", threshold);
    info.setProperty("options", "-c nls_date_format=DD-MON-YYYY -c IntervalStyle=iso_8601");
    return DriverManager.getConnection(System.getenv("POLARDBO_JDBC_URL"), info);
  }

  @Test
  void importsSnapshotAsFirstStatement() throws Exception {
    // Run with a non-superuser to exercise settings hidden from pg_settings.
    try (Connection exporter = connect("0"); Connection reader = connect("0");
         Statement export = exporter.createStatement(); Statement read = reader.createStatement()) {
      exporter.setAutoCommit(false);
      reader.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
      reader.setAutoCommit(false);
      try (ResultSet snapshot = export.executeQuery(
          "SELECT pg_catalog.quote_literal(pg_catalog.pg_export_snapshot())")) {
        assertTrue(snapshot.next());
        read.execute("SET TRANSACTION SNAPSHOT " + snapshot.getString(1));
      }
      reader.rollback();
      exporter.rollback();
    }
  }

  @Test
  void readsAndBindsOracleDatesWithAndWithoutBinaryTransfer() throws Exception {
    Timestamp ts = Timestamp.valueOf("2025-01-02 13:45:06");
    for (String threshold : Arrays.asList("0", "-1")) {
      try (Connection conn = connect(threshold); Statement stmt = conn.createStatement()) {
        stmt.execute("CREATE TEMP TABLE cdc_dates (d sys.date, pgd pg_catalog.date, ds sys.date[])");
        try (PreparedStatement ps = conn.prepareStatement(
            "INSERT INTO cdc_dates VALUES (?, pg_catalog.date '2025-01-02', ARRAY[?::sys.date, NULL])")) {
          assertEquals(Types.TIMESTAMP, ps.getParameterMetaData().getParameterType(1));
          ps.setTimestamp(1, ts);
          ps.setTimestamp(2, ts);
          assertEquals(1, ps.executeUpdate());
        }
        try (PreparedStatement ps = conn.prepareStatement("SELECT d, pgd, ds FROM cdc_dates");
             ResultSet rs = ps.executeQuery()) {
          assertTrue(rs.next());
          assertEquals(Types.TIMESTAMP, rs.getMetaData().getColumnType(1));
          assertEquals(Types.DATE, rs.getMetaData().getColumnType(2));
          assertEquals(ts, rs.getObject(1));
          assertEquals("2025-01-02", rs.getDate(2).toString());
          assertArrayEquals(new Timestamp[]{ts, null}, (Timestamp[]) rs.getArray(3).getArray());
        }
        try (ResultSet rs = stmt.executeQuery("SELECT current_setting('IntervalStyle'), "
            + "current_setting('nls_timestamp_tz_format'), TIMESTAMPTZ '2025-01-02 13:45:06+08'")) {
          assertTrue(rs.next());
          assertEquals("postgres", rs.getString(1));
          assertEquals("YYYY-MM-DD HH24:MI:SS.FFOF", rs.getString(2));
          assertEquals(java.time.Instant.parse("2025-01-02T05:45:06Z"), rs.getTimestamp(3).toInstant());
        }
      }
    }
  }

  @Test
  void distinguishesBothDateTypesInTypeInfo() throws Exception {
    try (Connection conn = connect("0")) {
      TypeInfo types = conn.unwrap(BaseConnection.class).getTypeInfo();
      assertEquals(Types.TIMESTAMP, types.getSQLType(Oid.ORADATE));
      assertEquals(Timestamp.class.getName(), types.getJavaClass(Oid.ORADATE));
      assertEquals(Types.DATE, types.getSQLType(Oid.DATE));
      for (int oid : new int[]{Oid.ORADATE_ARRAY_V1, Oid.ORADATE_ARRAY_V2}) {
        assertEquals(Types.ARRAY, types.getSQLType(oid));
        assertEquals(Array.class.getName(), types.getJavaClass(oid));
        assertEquals(types.getPrecision(Oid.TIMESTAMP_ARRAY, -1), types.getPrecision(oid, -1));
      }
      // Both catalog entries have TYPE_NAME "date", with different JDBC types.
      List<Integer> dateTypes = new ArrayList<>();
      try (ResultSet rs = conn.getMetaData().getTypeInfo()) {
        while (rs.next()) {
          if ("date".equals(rs.getString("TYPE_NAME"))) {
            dateTypes.add(rs.getInt("DATA_TYPE"));
          }
        }
      }
      assertTrue(dateTypes.contains(Types.DATE));
      assertTrue(dateTypes.contains(Types.TIMESTAMP));
      assertEquals(Types.TIMESTAMP, types.getSQLType("sys.date"));
      int arrayOid = types.getPGArrayType("sys.date");
      assertTrue(arrayOid == Oid.ORADATE_ARRAY_V1 || arrayOid == Oid.ORADATE_ARRAY_V2);
      assertEquals(Oid.ORADATE, types.getPGArrayElement(arrayOid));
      assertEquals(Oid.DATE, types.getPGType("date"));
      assertEquals(Oid.DATE_ARRAY, types.getPGType("_date"));
      assertEquals(Types.DATE, types.getSQLType("pg_catalog.date"));
      assertEquals(Oid.ORADATE, types.getPGType("sys.date"));
      assertEquals(Oid.DATE, types.getPGType("pg_catalog.date"));
    }
  }

  @Test
  void reportsOracleDateDomainBaseTypeAndPrecision() throws Exception {
    try (Connection conn = connect("0"); Statement stmt = conn.createStatement()) {
      stmt.execute("CREATE DOMAIN pg_temp.cdc_date_domain AS sys.date");
      stmt.execute("CREATE TEMP TABLE cdc_date_columns (d pg_temp.cdc_date_domain)");
      DatabaseMetaData md = conn.getMetaData();
      TypeInfo types = conn.unwrap(BaseConnection.class).getTypeInfo();
      try (ResultSet rs = md.getUDTs(null, null, "cdc_date_domain", new int[]{Types.DISTINCT})) {
        assertTrue(rs.next());
        assertEquals(Types.TIMESTAMP, rs.getInt("BASE_TYPE"));
      }
      try (ResultSet rs = md.getColumns(null, null, "cdc_date_columns", "d")) {
        assertTrue(rs.next());
        assertEquals(Types.DISTINCT, rs.getInt("DATA_TYPE"));
        assertEquals(Types.TIMESTAMP, rs.getInt("SOURCE_DATA_TYPE"));
        assertEquals(types.getPrecision(Oid.TIMESTAMP, -1), rs.getInt("COLUMN_SIZE"));
        assertEquals(types.getScale(Oid.TIMESTAMP, -1), rs.getInt("DECIMAL_DIGITS"));
      }
    }
  }

  @Test
  void reportsOracleDateRoutineArgumentsAndResults() throws Exception {
    try (Connection conn = connect("0"); Statement stmt = conn.createStatement()) {
      stmt.execute("CREATE FUNCTION pg_temp.cdc_date_fn(x sys.date, native_date pg_catalog.date)"
          + " RETURNS sys.date LANGUAGE SQL AS 'SELECT $1'");
      stmt.execute("CREATE PROCEDURE pg_temp.cdc_date_proc(IN ds sys.date[], INOUT x sys.date)"
          + " LANGUAGE plpgsql AS 'BEGIN END'");
      DatabaseMetaData md = conn.getMetaData();
      try (ResultSet rs = md.getFunctionColumns(null, null, "cdc_date_fn", "%")) {
        assertRoutineColumn(rs, "returnValue", Types.TIMESTAMP, "timestamp");
        assertRoutineColumn(rs, "x", Types.TIMESTAMP, "timestamp");
        assertRoutineColumn(rs, "native_date", Types.DATE, "date");
        assertFalse(rs.next());
      }
      try (ResultSet rs = md.getProcedureColumns(null, null, "cdc_date_proc", "%")) {
        assertRoutineColumn(rs, "ds", Types.ARRAY, "_timestamp");
        assertRoutineColumn(rs, "x", Types.TIMESTAMP, "timestamp");
        assertFalse(rs.next());
      }
    }
  }

  private static void assertRoutineColumn(ResultSet rs, String name, int type, String typeName)
      throws SQLException {
    assertTrue(rs.next());
    assertEquals(name, rs.getString("COLUMN_NAME"));
    assertEquals(type, rs.getInt("DATA_TYPE"));
    assertEquals(typeName, rs.getString("TYPE_NAME"));
  }

  @Test
  void globalIndexExposesOnlyTheUserKey() throws Exception {
    try (Connection conn = connect("0"); Statement stmt = conn.createStatement()) {
      stmt.execute("CREATE TEMP TABLE cdc_part (id integer, d integer) PARTITION BY RANGE (id)");
      stmt.execute("CREATE TEMP TABLE cdc_part_1 PARTITION OF cdc_part FOR VALUES FROM (0) TO (10)");
      stmt.execute("CREATE INDEX cdc_part_d_idx ON cdc_part(d) GLOBAL");
      try (ResultSet rs = conn.getMetaData().getIndexInfo(null, null, "cdc_part", false, false)) {
        List<String> keys = new ArrayList<>();
        while (rs.next()) {
          if ("cdc_part_d_idx".equals(rs.getString("INDEX_NAME"))) {
            keys.add(rs.getString("COLUMN_NAME"));
          }
        }
        assertEquals(Arrays.asList("d"), keys);
      }
    }
  }

  @Test
  void globalPrimaryKeyIsVisibleOnlyAsAnIndex() throws Exception {
    try (Connection conn = connect("0"); Statement stmt = conn.createStatement()) {
      stmt.execute("CREATE TEMP TABLE cdc_global_pk (id int NOT NULL, seq int NOT NULL, part int)"
          + " PARTITION BY RANGE (part)");
      stmt.execute("CREATE TEMP TABLE cdc_global_pk_1 PARTITION OF cdc_global_pk"
          + " FOR VALUES FROM (0) TO (10)");
      stmt.execute("CREATE UNIQUE INDEX cdc_global_pk_idx ON cdc_global_pk (id, seq) GLOBAL");
      stmt.execute("ALTER TABLE cdc_global_pk ADD PRIMARY KEY USING INDEX cdc_global_pk_idx");

      DatabaseMetaData md = conn.getMetaData();
      try (ResultSet rs = md.getPrimaryKeys(null, null, "cdc_global_pk")) {
        assertFalse(rs.next());
      }
      try (ResultSet rs = md.getBestRowIdentifier(
          null, null, "cdc_global_pk", DatabaseMetaData.bestRowSession, true)) {
        assertFalse(rs.next());
      }
      try (ResultSet rs = md.getIndexInfo(null, null, "cdc_global_pk", true, false)) {
        assertTrue(rs.next());
        assertEquals("id", rs.getString("COLUMN_NAME"));
        assertTrue(rs.next());
        assertEquals("seq", rs.getString("COLUMN_NAME"));
        assertFalse(rs.next());
      }

      stmt.executeUpdate("INSERT INTO cdc_global_pk VALUES (1, 1, 1)");
      try (Statement updatable = conn.createStatement(ResultSet.TYPE_SCROLL_INSENSITIVE, ResultSet.CONCUR_UPDATABLE);
           ResultSet rs = updatable.executeQuery("SELECT id, seq, part FROM cdc_global_pk")) {
        assertTrue(rs.next());
        SQLException ex = assertThrows(SQLException.class, () -> rs.updateInt("part", 2));
        assertEquals(PSQLState.INVALID_CURSOR_STATE.getState(), ex.getSQLState());
      }
    }
  }

  @Test
  void filtersRowIdColumnNamesInCatalogMetadata() throws Exception {
    try (Connection conn = connect("0"); Statement stmt = conn.createStatement()) {
      stmt.execute("CREATE TEMP TABLE cdc_rowid_columns (id integer, polar_rowid_label integer) WITH ROWID");
      try (ResultSet rs = stmt.executeQuery("SELECT attname FROM pg_catalog.pg_attribute"
          + " WHERE attrelid = 'cdc_rowid_columns'::regclass AND attnum > 0"
          + " AND attname IN ('polar_sys_rowid_attr', 'polarSeqRowid')")) {
        assertTrue(rs.next(), "Expected a physical rowid column in the catalog");
      }
      List<String> columns = new ArrayList<>();
      try (ResultSet rs = conn.getMetaData().getColumns(null, null, "cdc_rowid_columns", "%")) {
        while (rs.next()) {
          columns.add(rs.getString("COLUMN_NAME"));
        }
      }
      assertEquals(Arrays.asList("id", "polar_rowid_label"), columns);
    }
  }

  @Test
  void reportsApplicationColumnsAndIndexes() throws Exception {
    try (Connection conn = connect("0"); Statement stmt = conn.createStatement()) {
      stmt.execute("CREATE TEMP TABLE cdc_metadata (id integer PRIMARY KEY, d sys.date)");
      String index;
      try (ResultSet rs = stmt.executeQuery("SELECT 'pg_oid_' || 'cdc_metadata'::regclass::oid || '_index'")) {
        assertTrue(rs.next());
        index = rs.getString(1);
      }
      stmt.execute("CREATE INDEX " + index + " ON cdc_metadata(d)");
      DatabaseMetaData md = conn.getMetaData();
      List<String> columns = new ArrayList<>();
      try (ResultSet rs = md.getColumns(null, null, "cdc_metadata", "%")) {
        while (rs.next()) {
          columns.add(rs.getString("COLUMN_NAME"));
          if ("d".equals(rs.getString("COLUMN_NAME"))) {
            assertEquals(Types.TIMESTAMP, rs.getInt("DATA_TYPE"));
          }
        }
      }
      assertEquals(Arrays.asList("id", "d"), columns);
      try (ResultSet rs = md.getPrimaryKeys(null, null, "cdc_metadata")) {
        assertTrue(rs.next());
        assertEquals("id", rs.getString("COLUMN_NAME"));
        assertFalse(rs.next());
      }
      try (ResultSet rs = md.getIndexInfo(null, null, "cdc_metadata", false, false)) {
        assertTrue(rs.next());
        assertEquals("id", rs.getString("COLUMN_NAME"));
        assertFalse(rs.next());
      }
    }
  }
}
/* POLAR END */
