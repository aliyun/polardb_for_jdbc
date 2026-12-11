/* POLAR DIFF */
/*
 * See the LICENSE file in the project root for more information.
 */

package com.aliyun.polardb2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aliyun.polardb2.ds.PGSimpleDataSource;

import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.Properties;

class PolarDriverTest {
  @Test
  void jdbcServicesRegisterThePolarDriverForItsOwnProtocol() throws Exception {
    String url = "jdbc:polardb://host1:5433,host2:5434/test";
    java.sql.Driver driver = DriverManager.getDriver(url);
    assertEquals(Driver.class, driver.getClass());
    assertTrue(driver.acceptsURL(url));
    for (String other : new String[]{"jdbc:postgresql://localhost/db", "jdbc:polardb2://localhost/db"}) {
      assertFalse(driver.acceptsURL(other));
      assertNull(driver.connect(other, new Properties()));
    }
  }

  @Test
  void dataSourceGeneratesPolarUrls() {
    PGSimpleDataSource ds = new PGSimpleDataSource();
    ds.setURL("jdbc:polardb://localhost:5544/test");
    assertEquals("jdbc:polardb://localhost:5544/test", ds.getURL());
  }
}
/* POLAR END */
